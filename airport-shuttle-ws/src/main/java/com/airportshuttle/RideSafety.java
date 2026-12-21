package com.airportshuttle;

import static com.airportshuttle.Auth.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.security.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/safety")
public class RideSafety {
    private final JdbcTemplate db;
    private final TextMessageService messages;
    private final TripUpdates updates;
    private final String base;
    private final SecureRandom random=new SecureRandom();
    private static final String ACTIVE="('ACCEPTED','EN_ROUTE','ARRIVING','BOARDING','IN_TRANSIT')";
    private static final String GPS="d.active AND NOT d.blocked AND "+DriverPresence.ONLINE.replace("u.","d.")+
        " AND NOT EXISTS (SELECT 1 FROM trips x WHERE x.driver_id=d.id AND x.id<>t.id AND x.status IN ('EN_ROUTE','ARRIVING','BOARDING','IN_TRANSIT') AND NOT (x.shared_group_id <=> t.shared_group_id AND t.shared_group_id IS NOT NULL))";
    private static final String POSITION="IF("+GPS+",d.map_lat,NULL) lat,IF("+GPS+",d.map_lng,NULL) lng,IF("+GPS+",d.map_at,NULL) locatedAt";

    RideSafety(JdbcTemplate db,TextMessageService messages,TripUpdates updates,
               @Value("${app.public-url.passenger}") String url){
        this.db=db;this.messages=messages;this.updates=updates;
        base=url.replaceAll("/+$","")+(url.matches("https?://(localhost|127\\.0\\.0\\.1)(:\\d+)?/?")?"/passenger":"")+"/#track=";
    }

    public record Contact(@NotBlank @Size(max=80) String name,
                          @Pattern(regexp="\\+[1-9][0-9]{7,14}") @NotNull String phone,
                          @NotNull @Size(max=60) String relationship,boolean whatsapp){}
    public record Preferences(@NotNull @Size(max=5) List<@NotNull @Valid Contact> contacts,boolean autoShare){}
    public record Emergency(@NotNull UUID requestId){}
    public record Token(@NotNull @Pattern(regexp="[A-Za-z0-9_-]{43}") String token){}
    private record Ride(long id,long passenger,long driver,String vehicle,String plate,Double lat,Double lng,java.sql.Timestamp fix){}
    private record Link(long id,String url){}

    private User participant(HttpServletRequest request){
        User u=user(request);
        role(u,"PASSENGER","DRIVER");
        return u;
    }
    private List<Contact> contacts(long id){
        return db.query("SELECT name,phone,relationship,whatsapp FROM safety_contacts WHERE user_id=? ORDER BY name,phone",
            (r,n)->new Contact(r.getString(1),r.getString(2),r.getString(3),r.getBoolean(4)),id);
    }
    @GetMapping("/contacts")
    public Map<String,Object> preferences(HttpServletRequest request){
        var u=participant(request);
        return Map.of("contacts",contacts(u.id()),"autoShare",db.queryForObject("SELECT auto_share FROM users WHERE id=?",Boolean.class,u.id()),
                      "sms",messages.configured(),"whatsapp",messages.whatsappConfigured());
    }
    @PutMapping("/contacts")
    @Transactional
    public void save(HttpServletRequest request,@Valid @RequestBody Preferences input){
        var u=participant(request);
        if(input.contacts().stream().map(Contact::phone).distinct().count()!=input.contacts().size())
            throw error(400,"Use a different phone number for each contact.");
        if(input.autoShare() && (input.contacts().isEmpty() || !canSend(input.contacts())))
            throw error(400,"Automatic sharing needs a contact and a configured messaging channel.");
        db.update("UPDATE users SET auto_share=? WHERE id=?",input.autoShare(),u.id());
        if(!new HashSet<>(contacts(u.id())).equals(new HashSet<>(input.contacts())))
            db.update("UPDATE ride_links SET revoked_at=NOW() WHERE owner_id=? AND purpose IN ('AUTO','SOS') AND revoked_at IS NULL",u.id());
        if(!input.autoShare())
            db.update("UPDATE ride_links SET revoked_at=NOW() WHERE owner_id=? AND purpose='AUTO' AND revoked_at IS NULL",u.id());
        db.update("DELETE FROM safety_contacts WHERE user_id=?",u.id());
        for(Contact c:input.contacts())db.update("INSERT INTO safety_contacts(user_id,phone,name,relationship,whatsapp) VALUES(?,?,?,?,?)",
            u.id(),c.phone(),c.name().strip(),c.relationship().strip(),c.whatsapp());
    }

    private Ride ride(long id,User u){
        if(db.queryForList("SELECT id FROM trips WHERE id=? AND status IN "+ACTIVE+" AND "+
                ("DRIVER".equals(u.role())?"driver_id":"passenger_id")+"=? FOR UPDATE",id,u.id()).isEmpty())
            throw error(404,"This ride is no longer available.");
        return details(id);
    }
    private Ride details(long id){
        return db.queryForObject("SELECT t.passenger_id,t.driver_id,v.display_label,v.license_plate,"+POSITION+
            " FROM trips t JOIN users d ON d.id=t.driver_id LEFT JOIN vehicles v ON d.vehicle_id=v.id WHERE t.id=?",
            (r,n)->new Ride(id,r.getLong(1),r.getLong(2),r.getString(3),r.getString(4),(Double)r.getObject(5),
                (Double)r.getObject(6),r.getTimestamp(7)),id);
    }
    private static byte[] hash(String token){
        try{return MessageDigest.getInstance("SHA-256").digest(token.getBytes(java.nio.charset.StandardCharsets.US_ASCII));}
        catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    private Link create(Ride ride,long owner,String purpose){
        byte[] bytes=new byte[32];random.nextBytes(bytes);
        String token=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        db.update("""
            INSERT INTO ride_links(token_hash,trip_id,owner_id,driver_id,purpose,expires_at)
            SELECT ?,id,?,driver_id,?,GREATEST(pickup_at,NOW())+INTERVAL 24 HOUR FROM trips WHERE id=?
            """,hash(token),owner,purpose,ride.id());
        return new Link(db.queryForObject("SELECT LAST_INSERT_ID()",Long.class),base+token);
    }
    @PostMapping("/rides/{id}/link")
    @Transactional
    public Map<String,String> share(@PathVariable long id,HttpServletRequest request){
        User u=participant(request);
        var ride=ride(id,u);
        db.update("UPDATE ride_links SET revoked_at=NOW() WHERE trip_id=? AND owner_id=? AND purpose='MANUAL' AND revoked_at IS NULL",id,u.id());
        return Map.of("url",create(ride,u.id(),"MANUAL").url());
    }
    @DeleteMapping("/rides/{id}/link")
    @Transactional
    public void revoke(@PathVariable long id,HttpServletRequest request){
        var u=participant(request);
        ride(id,u);
        db.update("UPDATE ride_links SET revoked_at=NOW() WHERE trip_id=? AND owner_id=? AND revoked_at IS NULL",id,u.id());
    }

    @PostMapping("/track")
    public Map<String,Object> track(@Valid @RequestBody Token input){
        var rows=db.queryForList("""
            SELECT t.status,t.pickup_at pickupAt,p.name pickup,a.name destination,w.name stop,
                d.name driver,v.display_label vehicle,v.license_plate plate,
                IF(t.location_at>NOW()-INTERVAL 2 MINUTE,t.eta_minutes,NULL) eta,
            """+POSITION+"""
             FROM ride_links l JOIN trips t ON t.id=l.trip_id AND t.driver_id=l.driver_id
             JOIN users d ON d.id=t.driver_id JOIN locations p ON p.id=t.pickup_id
             JOIN locations a ON a.id=t.destination_id LEFT JOIN locations w ON w.id=t.via_id
             LEFT JOIN vehicles v ON v.id=d.vehicle_id
             WHERE l.token_hash=? AND l.revoked_at IS NULL AND l.expires_at>NOW() AND t.status IN
            """+ACTIVE,hash(input.token()));
        if(rows.isEmpty())throw error(404,"This ride link is no longer active.");
        return rows.get(0);
    }
    @PostMapping("/track/photo")
    public org.springframework.http.ResponseEntity<byte[]> photo(@Valid @RequestBody Token input){
        return db.query("""
            SELECT p.content_type,p.content FROM ride_links l JOIN trips t ON t.id=l.trip_id AND t.driver_id=l.driver_id
            JOIN profile_photos p ON p.user_id=l.driver_id
            WHERE l.token_hash=? AND l.revoked_at IS NULL AND l.expires_at>NOW() AND t.status IN
            """+ACTIVE,(r,n)->org.springframework.http.ResponseEntity.ok().contentType(
              org.springframework.http.MediaType.parseMediaType(r.getString(1))).body(r.getBytes(2)),hash(input.token()))
            .stream().findFirst().orElseGet(()->org.springframework.http.ResponseEntity.noContent().build());
    }

    void end(long id){
        db.update("UPDATE ride_links SET revoked_at=NOW() WHERE trip_id=? AND revoked_at IS NULL",id);
    }
    void accepted(long id){
        var ride=details(id);
        for(long owner:List.of(ride.passenger(),ride.driver())){
            var names=db.queryForList("SELECT name FROM users WHERE id=? AND auto_share FOR UPDATE",String.class,owner);
            if(!names.isEmpty())send(ride,owner,names.get(0),null);
        }
    }
    private boolean canSend(List<Contact> list){
        return messages.configured() || (messages.whatsappConfigured() && list.stream().anyMatch(Contact::whatsapp));
    }
    private void send(Ride ride,long owner,String name,Long incident){
        var list=contacts(owner);
        if(list.isEmpty()||!canSend(list))return;
        var link=create(ride,owner,incident==null?"AUTO":"SOS");
        String vehicle=Objects.toString(ride.vehicle(),"")+" "+Objects.toString(ride.plate(),"");
        String position=ride.fix()==null?"GPS unavailable":ride.lat()+", "+ride.lng()+" UTC "+ride.fix().toInstant();
        String title=incident==null?"Ride shared":"SOS - please contact me immediately";
        for(Contact c:list)messages.enqueueSafety(ride.id(),link.id(),incident,c.phone(),c.whatsapp(),
                title,name,vehicle,position,link.url());
    }

    @PostMapping("/rides/{id}/sos")
    @Transactional
    public Map<String,Object> alert(@PathVariable long id,@Valid @RequestBody Emergency input,HttpServletRequest request){
        User u=participant(request);
        var ride=ride(id,u);
        if(db.queryForList("SELECT id FROM safety_incidents WHERE trip_id=? AND reporter_id=? AND (resolved_at IS NULL OR request_id=?)",id,u.id(),input.requestId().toString()).isEmpty()){
            db.update("""
                INSERT INTO safety_incidents(trip_id,reporter_id,request_id,lat,lng,located_at,vehicle)
                VALUES(?,?,?,?,?,?,?)
                """,id,u.id(),input.requestId().toString(),ride.lat(),ride.lng(),ride.fix(),
                Objects.toString(ride.vehicle(),"")+" "+Objects.toString(ride.plate(),""));
            long incident=db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
            send(ride,u.id(),u.name(),incident);
            updates.changed(0,null);
        }
        return state(id,u.id());
    }
    @GetMapping("/rides/{id}")
    public Map<String,Object> status(@PathVariable long id,HttpServletRequest request){
        var u=participant(request);
        return state(id,u.id());
    }
    private Map<String,Object> state(long trip,long owner){
        var incidents=db.queryForList("SELECT id,acknowledged_at acknowledged FROM safety_incidents WHERE trip_id=? AND reporter_id=? AND resolved_at IS NULL",trip,owner);
        var answer=new LinkedHashMap<String,Object>();
        answer.put("sharing",db.queryForObject("SELECT EXISTS(SELECT 1 FROM ride_links WHERE trip_id=? AND owner_id=? AND revoked_at IS NULL AND expires_at>NOW())",Boolean.class,trip,owner));
        answer.put("contacts",contacts(owner).size());
        answer.put("sms",messages.configured());
        if(!incidents.isEmpty()){
            answer.put("incident",incidents.get(0));
            answer.put("messages",db.queryForList("SELECT channel,status,COUNT(*) total FROM sms_outbox WHERE incident_id=? GROUP BY channel,status",incidents.get(0).get("id")));
        }
        return answer;
    }
    @GetMapping("/incidents")
    public List<Map<String,Object>> incidents(HttpServletRequest request){
        role(user(request),"DISPATCHER");
        return db.queryForList("""
            SELECT i.id,i.trip_id tripId,i.created_at createdAt,i.vehicle,i.lat,i.lng,i.located_at locatedAt,
                i.acknowledged_at acknowledged,a.name responder,u.name reporter,u.role,u.phone,t.status,
                p.name pickup,dest.name destination,
                IF(t.status IN ('ACCEPTED','EN_ROUTE','ARRIVING','BOARDING','IN_TRANSIT') AND (u.id=t.driver_id OR u.id=t.passenger_id)
            """+" AND "+GPS+",d.map_lat,NULL) liveLat, IF(t.status IN "+ACTIVE+" AND (u.id=t.driver_id OR u.id=t.passenger_id) AND "+GPS+"""
            ,d.map_lng,NULL) liveLng
            FROM safety_incidents i JOIN users u ON u.id=i.reporter_id LEFT JOIN users a ON a.id=i.acknowledged_by
            JOIN trips t ON t.id=i.trip_id LEFT JOIN users d ON d.id=t.driver_id
            JOIN locations p ON p.id=t.pickup_id JOIN locations dest ON dest.id=t.destination_id
            WHERE i.resolved_at IS NULL ORDER BY i.acknowledged_at IS NULL DESC,i.id LIMIT 25
            """);
    }
    @PutMapping("/incidents/{id}/{action}")
    @Transactional
    public void handle(@PathVariable long id,@PathVariable String action,HttpServletRequest request){
        var u=user(request);role(u,"DISPATCHER");
        String update=switch(action){
            case "acknowledge" -> "acknowledged_at=NOW(),acknowledged_by=? WHERE acknowledged_at IS NULL";
            case "resolve" -> "resolved_at=NOW(),resolved_by=? WHERE acknowledged_at IS NOT NULL";
            default -> throw error(400,"Invalid incident action.");
        };
        if(db.update("UPDATE safety_incidents SET "+update+" AND id=? AND resolved_at IS NULL",u.id(),id)!=1)
            throw error(409,"This alert has changed. Refresh and try again.");
        updates.changed(0,null);
    }
}
