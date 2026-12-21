package com.airportshuttle;

import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;

@Service
class AutoDispatch {
    private final JdbcTemplate db;
    private final TripService trips;
    private final TransactionTemplate write;
    private long cursor,expiredCursor;
    private static final int BATCH = 20;
    private static final String READY = """
        t.status='REQUESTED' AND t.driver_id IS NULL AND t.shared_group_id IS NULL
        AND (t.offer_failures>0 OR t.created_at<=NOW()-INTERVAL 5 MINUTE
          OR (SELECT setting_value FROM app_settings WHERE setting_key='auto_dispatch')='1'
          OR EXISTS(SELECT 1 FROM trip_events e JOIN users d ON d.id=e.actor_id
                     WHERE e.trip_id=t.id AND e.status='REQUESTED' AND d.role='DRIVER'))
        """;

    AutoDispatch(JdbcTemplate db, TripService trips, PlatformTransactionManager manager) {
        this.db=db;
        this.trips=trips;
        write=new TransactionTemplate(manager);
        write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    // Rotate through pending rides so a ride with no eligible vehicle cannot block later rides.
    @Scheduled(fixedDelay=3000, initialDelay=3000)
    void sweep() {
        List<Long> ids=db.queryForList("SELECT t.id FROM trips t WHERE t.id>? AND "+READY+
                " ORDER BY t.id LIMIT ?",Long.class,cursor,BATCH);
        for(long id:ids) {
            try {
                write.executeWithoutResult(tx -> attempt(id));
            } catch(RuntimeException e) {
                LoggerFactory.getLogger(AutoDispatch.class).warn("Automatic assignment failed for trip {}, will retry",id,e);
            }
        }
        cursor=ids.size()==BATCH?ids.get(ids.size()-1):0;
    }

    private void attempt(long id) {
        if(db.queryForList("SELECT t.id FROM trips t WHERE t.id=? AND "+READY+
                " FOR UPDATE SKIP LOCKED",id).isEmpty()) return;
        dispatch(new Batch(List.of(id),id,0,null,false,0,0));
    }

    private static final String EXPIRED="status='ASSIGNED' AND offer_until<=NOW(3)";
    private record Offer(long id,long driver,long passenger,Long group,boolean counted){}
    private record Batch(List<Long> ids,long first,long current,Long group,boolean separate,int seats,int bags){}
    private record Candidate(long id,boolean tried){}

    @Scheduled(fixedDelay=1000, initialDelay=1000)
    void rotate(){
        var ids=db.queryForList("SELECT id FROM trips WHERE "+EXPIRED+" AND id>? ORDER BY id LIMIT ?",
                Long.class,expiredCursor,BATCH);
        for(long id:ids){
            try{write.executeWithoutResult(tx -> expire(id));}
            catch(RuntimeException e){
                LoggerFactory.getLogger(AutoDispatch.class).warn("Offer rotation failed for trip {}, will retry",id,e);
            }
        }
        expiredCursor=ids.size()==BATCH?ids.get(ids.size()-1):0;
    }

    // Resolve a late response even between scheduler ticks. The subsequent status write
    // still validates ownership and version under the trip lock.
    void beforeAccept(long id,long driver){
        if(!db.queryForList("SELECT id FROM trips WHERE id=? AND driver_id=? AND "+EXPIRED,id,driver).isEmpty())
            write.executeWithoutResult(tx -> expire(id));
    }

    private List<Offer> lockOffers(String filter,long value){
        return db.query("SELECT id,driver_id,passenger_id,shared_group_id,offer_expired FROM trips WHERE "+
            filter+" AND "+EXPIRED+" ORDER BY id FOR UPDATE SKIP LOCKED",
            (r,n)->new Offer(r.getLong(1),r.getLong(2),r.getLong(3),(Long)r.getObject(4),r.getBoolean(5)),value);
    }

    private void expire(long id){
        var offers=lockOffers("id=?",id);
        if(offers.isEmpty())return;
        Offer first=offers.get(0);
        Long group=first.group();
        boolean separate=false;
        long pickup=id;
        int seats=0,bags=0;
        if(group!=null){
            if(db.queryForList("SELECT id FROM shared_ride_groups WHERE id=? FOR UPDATE SKIP LOCKED",group).isEmpty())return;
            int members=db.queryForObject("SELECT COUNT(*) FROM trips WHERE shared_group_id=? AND status NOT IN ('CANCELLED','COMPLETED')",Integer.class,group);
            int pending=db.queryForObject("SELECT COUNT(*) FROM trips WHERE shared_group_id=? AND status='ASSIGNED'",Integer.class,group);
            if(members==pending){
                offers=lockOffers("shared_group_id=?",group);
                if(offers.size()!=members)return; // locked elsewhere or still within the minute
                // Retain the exact itinerary and its peak load when changing vehicles.
                var stops=db.queryForList("""
                    SELECT t.id,t.passengers,t.bags,s.stop_type FROM shared_ride_stops s
                    JOIN trips t ON t.id=s.trip_id WHERE s.group_id=? AND t.status='ASSIGNED'
                    AND s.stop_type IN ('PICKUP','DROPOFF') ORDER BY s.sequence_no
                    """,group);
                int onboard=0,luggage=0;
                for(var stop:stops){
                    int sign="PICKUP".equals(stop.get("stop_type"))?1:-1;
                    onboard+=sign*((Number)stop.get("passengers")).intValue();
                    luggage+=sign*((Number)stop.get("bags")).intValue();
                    seats=Math.max(seats,onboard);
                    bags=Math.max(bags,luggage);
                }
                if(!stops.isEmpty())pickup=((Number)stops.get(0).get("id")).longValue();
            }else{
                // Never transfer an already accepted passenger.
                separate=true;
            }
        }
        for(var offer:offers)if(!offer.counted()){
            trips.recordOfferFailure(offer.id(),offer.driver(),true);
            trips.offerChanged(offer.passenger(),offer.driver());
        }
        dispatch(new Batch(offers.stream().map(Offer::id).toList(),pickup,first.driver(),group,separate,seats,bags));
    }

    private void dispatch(Batch batch){
        var candidates=nearest(batch);
        if(candidates.isEmpty()){
            if(batch.current()!=0)batch.ids().forEach(trips::returnUnanswered);
            return;
        }
        var choice=candidates.get(0);
        long driver=choice.id();
        if(driver==batch.current())return; // sole eligible driver keeps the same offer
        if(db.queryForList("SELECT id FROM users WHERE id=? FOR UPDATE SKIP LOCKED",driver).isEmpty())return;
        if(!candidates.equals(nearest(batch)))return;
        if(batch.group()!=null&&!batch.separate())
            db.update("UPDATE shared_ride_groups SET driver_id=? WHERE id=?",driver,batch.group());
        for(long id:batch.ids()){
            if(choice.tried())db.update("DELETE FROM offer_rotation WHERE trip_id=? AND driver_id<>?",id,batch.current());
            trips.assignAutomatically(id,driver,batch.separate());
        }
    }

    // Prefer untried drivers, then start another round by GPS distance. Never
    // reoffer a declined ride. Only keep the current driver as a last resort.
    private List<Candidate> nearest(Batch b){
        String marks=String.join(",",Collections.nCopies(b.ids().size(),"?"));
        String sql="""
            SELECT u.id,EXISTS(SELECT 1 FROM offer_rotation r WHERE r.trip_id IN (%s) AND r.driver_id=u.id) tried
            FROM trips t JOIN locations p ON p.id=t.pickup_id
            JOIN users u ON u.role='DRIVER' AND u.active AND NOT u.blocked
            JOIN vehicles v ON v.id=u.vehicle_id AND v.active AND v.seatbelts>=GREATEST(t.passengers,?)
            WHERE t.id=? AND u.luggage_capacity>=? AND u.map_lat IS NOT NULL AND u.map_lng IS NOT NULL
            AND %s AND %s
            AND NOT EXISTS (SELECT 1 FROM trip_events e WHERE e.trip_id IN (%s)
                            AND e.status='REQUESTED' AND e.actor_id=u.id)
            AND NOT EXISTS (SELECT 1 FROM trips other WHERE other.driver_id=u.id
                AND other.id NOT IN (%s)
                AND (other.shared_group_id IS NULL OR other.shared_group_id<>?)
                AND other.status NOT IN ('COMPLETED','CANCELLED')
                AND (other.status IN ('EN_ROUTE','ARRIVING','BOARDING','IN_TRANSIT')
                  OR (other.pickup_at>(SELECT MIN(pickup_at) FROM trips WHERE id IN (%s))-INTERVAL 90 MINUTE
                  AND other.pickup_at<(SELECT MAX(pickup_at) FROM trips WHERE id IN (%s))+INTERVAL 90 MINUTE)))
            ORDER BY (u.id=?),tried,POW(SIN(RADIANS(u.map_lat-p.lat)/2),2)
                + COS(RADIANS(p.lat))*COS(RADIANS(u.map_lat))*POW(SIN(RADIANS(u.map_lng-p.lng)/2),2),
                u.id LIMIT 1
            """;
        String day="GREATEST(UTC_DATE(),DATE((SELECT MAX(pickup_at) FROM trips WHERE id IN ("+marks+"))))";
        var args=new ArrayList<Object>(b.ids());
        Collections.addAll(args,b.seats(),b.first(),b.bags());
        for(int i=0;i<4;i++)args.addAll(b.ids()); // license, policy, declines, self
        args.add(b.group()==null?0L:b.group());
        args.addAll(b.ids());
        args.addAll(b.ids());
        args.add(b.current());
        return db.query(sql.formatted(marks,DriverPresence.ONLINE,FleetValidity.validThrough(day),marks,marks,marks,marks),
                (r,n)->new Candidate(r.getLong(1),r.getBoolean(2)),args.toArray());
    }
}
