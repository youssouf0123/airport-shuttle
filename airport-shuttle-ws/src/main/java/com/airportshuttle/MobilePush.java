package com.airportshuttle;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.auth.oauth2.GoogleCredentials;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static com.airportshuttle.Auth.*;

@RestController
@RequestMapping("/api/push/mobile")
public class MobilePush {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final GoogleCredentials sender;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private static final org.slf4j.Logger log=org.slf4j.LoggerFactory.getLogger(MobilePush.class);

    MobilePush(JdbcTemplate db,ObjectMapper json,@Value("${SHUTTLE_FCM_KEY:}") String path) throws Exception {
        this.db=db;
        this.json=json;
        if(path.isBlank())sender=null;
        else try(var in=Files.newInputStream(Path.of(path))){
            sender=com.google.auth.oauth2.ServiceAccountCredentials.fromStream(in)
                .createScoped("https://www.googleapis.com/auth/firebase.messaging");
        }
    }
    record Device(@NotBlank @Size(max=2048) @Pattern(regexp="[A-Za-z0-9_:.\\-]+") String token,
                  @NotNull @Pattern(regexp="en|fr") String language){}
    static String sessionKey(JdbcTemplate db,HttpServletRequest req){
        return db.queryForObject("SELECT PRIMARY_ID FROM SPRING_SESSION WHERE SESSION_ID=?",String.class,req.getSession(false).getId());
    }

    @Scheduled(fixedDelay=3600000,initialDelay=60000)
    public void prune(){
        for(String table:List.of("mobile_devices","mobile_location_grants"))
            db.update("DELETE d FROM "+table+" d LEFT JOIN SPRING_SESSION s ON d.session_pk=s.PRIMARY_ID WHERE s.PRIMARY_ID IS NULL OR s.EXPIRY_TIME<UNIX_TIMESTAMP(NOW())*1000 OR SHA2(s.SESSION_ID,256)<>d.session_hash");
        db.update("DELETE FROM mobile_deliveries WHERE retry_at<NOW()-INTERVAL 1 DAY");
    }
    @PostMapping
    @Transactional
    public Map<String,Boolean> register(HttpServletRequest req,@Valid @RequestBody Device device){
        User u=user(req);
        if(!Set.of("PASSENGER","DRIVER").contains(u.role()))throw error(403,"Mobile accounts only.");
        String session=req.getSession(false).getId();
        db.update("DELETE FROM mobile_devices WHERE user_id=? AND session_hash=SHA2(?,256) AND token<>?",
            u.id(),session,device.token());
        db.update("""
            INSERT INTO mobile_devices(user_id,session_hash,session_pk,token,language)
            VALUES(?,SHA2(?,256),?,?,?)
            ON DUPLICATE KEY UPDATE user_id=VALUES(user_id),session_pk=VALUES(session_pk),
                session_hash=VALUES(session_hash),language=VALUES(language)
            """,u.id(),session,sessionKey(db,req),device.token(),device.language());
        return Map.of("configured",sender!=null);
    }
    @DeleteMapping
    public void remove(HttpServletRequest req){
        db.update("DELETE FROM mobile_devices WHERE user_id=? AND session_hash=SHA2(?,256)",
            user(req).id(),req.getSession(false).getId());
    }
    // Re-evaluate eligibility on every retry. An accepted or reassigned offer must not ring again.
    private static final String TARGETS="""
        SELECT d.id,d.token,d.language,u.role,e.event_key,e.ttl
        FROM mobile_devices d JOIN users u ON u.id=d.user_id AND u.active AND NOT u.blocked
        JOIN SPRING_SESSION s ON s.PRIMARY_ID=d.session_pk AND SHA2(s.SESSION_ID,256)=d.session_hash
           AND s.EXPIRY_TIME>UNIX_TIMESTAMP(NOW(3))*1000
        JOIN (
          SELECT driver_id recipient,CONCAT('offer-',id,'-',UNIX_TIMESTAMP(offer_until)) event_key,
             LEAST(60,TIMESTAMPDIFF(SECOND,NOW(),offer_until)) ttl,'DRIVER' role_name,updated_at created
          FROM trips WHERE status='ASSIGNED' AND offer_until>NOW()+INTERVAL 1 SECOND
          UNION ALL
          SELECT user_id,CONCAT('notice-',id),120,'PASSENGER',created_at FROM notifications
          WHERE created_at>NOW()-INTERVAL 2 MINUTE AND read_at IS NULL
        ) e ON e.recipient=d.user_id AND e.role_name=u.role AND e.created>=TIMESTAMP(d.registered_at)-INTERVAL 1 SECOND
        LEFT JOIN mobile_deliveries m ON m.device_id=d.id AND m.event_key=e.event_key
        WHERE m.device_id IS NULL OR (m.sent=FALSE AND m.attempts<3 AND m.retry_at<=NOW())
        ORDER BY e.ttl,d.id LIMIT 50
        """;
    List<Map<String,Object>> pending(){return db.queryForList(TARGETS);}

    @Scheduled(fixedDelay=3000)
    public void deliver(){
        if(sender==null||db.queryForList("SELECT 1 FROM mobile_devices LIMIT 1").isEmpty())return;
        for(var row:pending()){
            long id=((Number)row.get("id")).longValue();
            String event=row.get("event_key").toString();
            db.update("INSERT IGNORE INTO mobile_deliveries(device_id,event_key) SELECT id,? FROM mobile_devices WHERE id=?",event,id);
            if(db.update("""
                UPDATE mobile_deliveries SET attempts=attempts+1,retry_at=NOW()+INTERVAL 12 SECOND
                WHERE device_id=? AND event_key=? AND sent=FALSE AND attempts<3 AND retry_at<=NOW()
                """,id,event)==0)continue;
            try{
                var result=send(row);
                if(result.statusCode()==200)db.update("UPDATE mobile_deliveries SET sent=TRUE WHERE device_id=? AND event_key=?",id,event);
                else if(result.statusCode()==404&&result.body().contains("UNREGISTERED"))
                    db.update("DELETE FROM mobile_devices WHERE id=? AND token=?",id,row.get("token"));
                else log.warn("FCM request returned HTTP {}",result.statusCode());
            }catch(InterruptedException e){Thread.currentThread().interrupt();return;}
            catch(Exception e){log.warn("FCM delivery unavailable: {}",e.getClass().getSimpleName());}
        }
    }
    private HttpResponse<String> send(Map<String,Object> row)throws Exception{
        boolean driver="DRIVER".equals(row.get("role")),fr="fr".equals(row.get("language"));
        String project=driver?"airport-shuttle-driver-ui":"airport-shuttle-passenger-ui";
        String body=driver?(fr?"Nouvelle course. Ouvrez l’application pour répondre.":"New ride offer. Open the app to respond."):
            (fr?"Votre course a été mise à jour.":"Your ride has been updated.");
        int ttl=((Number)row.get("ttl")).intValue();
        var msg=Map.of("token",row.get("token"),"notification",Map.of("title","Airport Shuttle","body",body),
            "android",Map.of("priority","HIGH","ttl",ttl+"s","notification",Map.of("channel_id","rides","sound","default","tag",row.get("event_key"))),
            "apns",Map.of("headers",Map.of("apns-expiration",Long.toString(System.currentTimeMillis()/1000+ttl)),
                "payload",Map.of("aps",Map.of("sound","default"))));
        sender.refreshIfExpired();
        var request=HttpRequest.newBuilder(URI.create("https://fcm.googleapis.com/v1/projects/"+project+"/messages:send"))
            .timeout(Duration.ofSeconds(6)).header("Authorization","Bearer "+sender.getAccessToken().getTokenValue())
            .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("message",msg)))).build();
        return http.send(request,HttpResponse.BodyHandlers.ofString());
    }
}
