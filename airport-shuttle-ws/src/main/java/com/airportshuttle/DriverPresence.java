package com.airportshuttle;

import static com.airportshuttle.Auth.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class DriverPresence {
    private final JdbcTemplate db;
    private final TripUpdates updates;
    DriverPresence(JdbcTemplate db,TripUpdates updates){this.db=db;this.updates=updates;}

    static final String ONLINE="u.location_enabled AND u.duty='ONLINE' AND u.duty_seen>NOW()-INTERVAL 5 MINUTE AND u.map_at>NOW()-INTERVAL 2 MINUTE";
    static final String CLEAR="map_lat=NULL,map_lng=NULL,map_at=NULL";
    enum Duty {ONLINE,BREAK,OFFLINE}
    static final String ACTIVE="('ACCEPTED','EN_ROUTE','ARRIVING','BOARDING','IN_TRANSIT')";
    record Preference(@NotNull Boolean enabled){}
    record Change(@NotNull Duty status,@Valid Fix position){}
    record Fix(@NotNull @DecimalMin("-90") @DecimalMax("90") Double lat,
               @NotNull @DecimalMin("-180") @DecimalMax("180") Double lng){}

    private long driver(HttpServletRequest r){
        User actor=user(r);
        role(actor,"DRIVER");
        return actor.id();
    }
    private Map<String,Object> read(long id){
        return db.queryForMap("""
            SELECT IF(duty_seen>NOW()-INTERVAL 5 MINUTE,duty,'OFFLINE') AS status,
                   location_enabled AS enabled,%s AS licenseExpires,%s AS insuranceExpires,
                   UTC_DATE() AS today,%s AS onRoute
            FROM users u WHERE u.id=?
            """.formatted(FleetValidity.LICENSE,FleetValidity.POLICY,FleetValidity.ON_ROUTE),id);
    }
    @GetMapping("/availability")
    public Map<String,Object> current(HttpServletRequest r){return read(driver(r));}

    private void lock(long id){
        if(db.queryForList("SELECT id FROM users WHERE id=? AND active AND NOT blocked FOR UPDATE",id).isEmpty())
            throw error(403,"Driver unavailable.");
    }
    private void requireIdle(long id){
        if(!db.queryForList("SELECT id FROM trips WHERE driver_id=? AND status IN "+ACTIVE+" LIMIT 1",id).isEmpty())
            throw error(409,"Finish or release your accepted rides first.");
    }

    @PutMapping("/availability/preference")
    @Transactional
    public Map<String,Object> preference(HttpServletRequest r,@Valid @RequestBody Preference preference){
        long id=driver(r);
        lock(id);
        if(!preference.enabled()){
            requireIdle(id);
            if("ONLINE".equals(read(id).get("status")))throw error(409,"Go offline before disabling location sharing.");
        }
        db.update("UPDATE users SET location_enabled=? WHERE id=?",preference.enabled(),id);
        return read(id);
    }

    @PutMapping("/availability")
    @Transactional
    public Map<String,Object> change(HttpServletRequest r,@Valid @RequestBody Change input){
        long id=driver(r);
        lock(id);
        db.update("DELETE FROM mobile_location_grants WHERE driver_id=?",id);
        if(input.status()==Duty.ONLINE){
            if(!db.queryForObject("SELECT "+FleetValidity.ON_ROUTE+" FROM users u WHERE u.id=?",Boolean.class,id))
                FleetValidity.require(db,id,java.time.Instant.now());
            Fix fix=input.position();
            if(fix==null||!Double.isFinite(fix.lat())||!Double.isFinite(fix.lng()))
                throw error(400,"A current GPS position is required.");
            if(db.update("UPDATE users SET duty='ONLINE',duty_seen=NOW(),map_lat=?,map_lng=?,map_at=NOW() WHERE id=? AND location_enabled",
                     fix.lat(),fix.lng(),id)==0)throw error(409,"Turn on location sharing in Settings.");
            notifyRiders(id);
        }else{
            requireIdle(id);
            db.update("UPDATE users SET duty=?,duty_seen=NOW(),"+CLEAR+" WHERE id=?",input.status().name(),id);
        }
        updates.dutyChanged();
        return read(id);
    }

    private void notifyRiders(long id){
        for(Long passenger:db.queryForList("SELECT DISTINCT passenger_id FROM trips WHERE driver_id=? AND status IN "+ACTIVE,Long.class,id))
            updates.changed(passenger,null);
    }

    @PutMapping("/availability/heartbeat")
    public Map<String,Object> renew(HttpServletRequest r){
        long id=driver(r);
        db.update("UPDATE users SET duty_seen=NOW() WHERE id=? AND duty<>'OFFLINE' AND duty_seen>NOW()-INTERVAL 5 MINUTE",id);
        return read(id);
    }

    @PutMapping("/availability/location")
    @Transactional
    public void share(HttpServletRequest r,@Valid @RequestBody Fix fix){
        long id=driver(r);
        if(!Double.isFinite(fix.lat()) || !Double.isFinite(fix.lng()))
            throw error(400,"Invalid coordinates.");
        if(db.update("UPDATE users u SET map_lat=?,map_lng=?,map_at=NOW() WHERE id=? AND active AND NOT blocked AND location_enabled AND duty='ONLINE' AND duty_seen>NOW()-INTERVAL 5 MINUTE",
                     fix.lat(),fix.lng(),id)==0)throw error(409,"Go online to share your position.");
        notifyRiders(id);
    }

    // The OS service receives a write-only grant, never a browser session cookie.
    @PostMapping("/availability/native-grant")
    @Transactional
    public Map<String,String> grant(HttpServletRequest request){
        long id=driver(request);
        lock(id);
        if(!"ONLINE".equals(read(id).get("status")))throw error(409,"Go online first.");
        byte[] random=new byte[32];
        new java.security.SecureRandom().nextBytes(random);
        String token=Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        db.update("""
            INSERT INTO mobile_location_grants(driver_id,token_hash,session_hash,session_pk) VALUES(?,SHA2(?,256),SHA2(?,256),?)
            ON DUPLICATE KEY UPDATE token_hash=VALUES(token_hash),session_hash=VALUES(session_hash),session_pk=VALUES(session_pk),last_fix=0
            """,id,token,request.getSession(false).getId(),MobilePush.sessionKey(db,request));
        return Map.of("token",token);
    }

    public record NativeFix(@NotNull @DecimalMin("-90") @DecimalMax("90") Double latitude,
        @NotNull @DecimalMin("-180") @DecimalMax("180") Double longitude,@NotNull Long time){}

    @PostMapping("/availability/native-fix")
    @Transactional
    public void nativeFix(@RequestHeader("X-Shuttle-Location") String token,@Valid @RequestBody NativeFix point){
        long now=System.currentTimeMillis();
        if(point.time()<now-90000||point.time()>now+30000||!Double.isFinite(point.latitude())||!Double.isFinite(point.longitude()))
            throw error(400,"Current GPS coordinates required.");
        List<Long> ids=db.queryForList("""
            SELECT g.driver_id FROM mobile_location_grants g JOIN SPRING_SESSION s
              ON s.PRIMARY_ID=g.session_pk AND SHA2(s.SESSION_ID,256)=g.session_hash
            WHERE g.token_hash=SHA2(?,256) AND s.EXPIRY_TIME>?
            """,Long.class,token,now);
        if(ids.isEmpty())throw error(401,"Location permission expired.");
        long id=ids.get(0);
        lock(id);
        if(db.update("UPDATE mobile_location_grants SET last_fix=? WHERE driver_id=? AND token_hash=SHA2(?,256) AND last_fix<?",
                point.time(),id,token,point.time())==0)return;
        if(db.update("""
            UPDATE users SET map_lat=?,map_lng=?,map_at=FROM_UNIXTIME(?/1000),duty_seen=NOW()
            WHERE id=? AND role='DRIVER' AND active AND NOT blocked AND location_enabled AND duty='ONLINE'
              AND duty_seen>NOW()-INTERVAL 5 MINUTE AND (map_at IS NULL OR map_at<=FROM_UNIXTIME(?/1000))
            """,point.latitude(),point.longitude(),point.time(),id,point.time())>0)notifyRiders(id);
    }

    @DeleteMapping("/availability/location")
    @Transactional
    public void stop(HttpServletRequest r){
        long id=driver(r);
        db.update("UPDATE users SET duty='OFFLINE',"+CLEAR+" WHERE id=? AND duty='ONLINE'",id);
        notifyRiders(id);
        updates.dutyChanged();
    }

    @Scheduled(fixedDelay=60000)
    public void expire(){
        if(db.update("UPDATE users u SET duty='OFFLINE',"+CLEAR+" WHERE u.role='DRIVER' AND duty='ONLINE' AND NOT ("+
                FleetValidity.CURRENT+") AND NOT "+FleetValidity.ON_ROUTE)>0) updates.dutyChanged();
        if(db.update("UPDATE users SET duty='OFFLINE',"+CLEAR+" WHERE duty<>'OFFLINE' AND duty_seen<=NOW()-INTERVAL 5 MINUTE")>0)
            updates.dutyChanged();
        db.update("UPDATE users SET "+CLEAR+" WHERE map_at<=NOW()-INTERVAL 2 MINUTE");
    }

    @GetMapping("/live-map")
    @Transactional(readOnly=true)
    public Map<String,Object> live(HttpServletRequest r){
        role(user(r),"DISPATCHER");
        var drivers=db.queryForList("""
            SELECT u.id,u.name,v.display_label vehicle,
                IF(u.duty_seen>NOW()-INTERVAL 5 MINUTE AND (u.duty<>'ONLINE' OR (u.location_enabled AND u.map_at>NOW()-INTERVAL 2 MINUTE)),u.duty,'OFFLINE') AS status,
                IF(u.location_enabled AND u.duty='ONLINE' AND u.map_at>NOW()-INTERVAL 2 MINUTE,u.map_lat,NULL) lat,
                IF(u.location_enabled AND u.duty='ONLINE' AND u.map_at>NOW()-INTERVAL 2 MINUTE,u.map_lng,NULL) lng
            FROM users u LEFT JOIN vehicles v ON u.vehicle_id=v.id AND v.active=true
            WHERE u.role='DRIVER' AND u.active=true AND u.blocked=false ORDER BY u.name,u.id
            """);
        var trips=db.queryForList("""
            SELECT t.id,t.driver_id driverId,t.status,p.name pickup,p.lat pickupLat,p.lng pickupLng,
                d.name destination,d.lat destinationLat,d.lng destinationLng,
                NULL AS lat,NULL AS lng
            FROM trips t JOIN locations p ON p.id=t.pickup_id JOIN locations d ON d.id=t.destination_id
            WHERE t.status NOT IN ('COMPLETED','CANCELLED')
            ORDER BY t.location_at DESC,t.id
            """);
        return Map.of("drivers",drivers,"trips",trips);
    }
}
