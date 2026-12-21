package com.airportshuttle;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import static com.airportshuttle.Auth.*;

@RestController
@RequestMapping("/api/payment")
class RideCheckout {
    record Order(@NotNull @Valid Api.SeriesBooking series,@Positive long amountXof){}
    record Snapshot(Api.SeriesBooking series,List<FareService.Quote> quotes){}
    record View(String id,String state,String url,Long tripId){}
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final TripService trips;
    private final ObjectMapper json;
    private final HostedPayments gateway;
    private static final org.slf4j.Logger log=org.slf4j.LoggerFactory.getLogger(RideCheckout.class);
    RideCheckout(JdbcTemplate db,TransactionTemplate tx,TripService trips,ObjectMapper json,HostedPayments gateway){
        this.db=db;this.tx=tx;this.trips=trips;this.json=json;this.gateway=gateway;
    }
    private User passenger(HttpServletRequest r){User u=user(r);role(u,"PASSENGER");return u;}
    @GetMapping("/methods")
    public List<String> methods(HttpServletRequest r){passenger(r);return gateway.methods();}

    private Snapshot decode(Map<String,Object> row){
        try{return json.readValue(row.get("snapshot").toString(),Snapshot.class);}
        catch(java.io.IOException e){throw error(500,"Checkout data unavailable.");}
    }
    private View view(Map<String,Object> row){
        return new View((String)row.get("id"),(String)row.get("state"),
            "PENDING".equals(row.get("state"))?(String)row.get("redirect_url"):null,(Long)row.get("first_trip"));
    }
    private Map<String,Object> find(String id,long owner){
        var rows=db.queryForList("SELECT * FROM ride_checkouts WHERE id=? AND passenger_id=?",id,owner);
        if(rows.isEmpty())throw error(404,"Checkout not found.");
        return rows.get(0);
    }
    @PostMapping("/checkouts")
    public View create(@Valid @RequestBody Order order,HttpServletRequest r)throws java.io.IOException{
        User u=passenger(r);
        var series=order.series();
        var rides=series.bookings();
        trips.validateSeries(rides,series.kind(),series.frequency());
        String method=rides.get(0).paymentMethod();
        if(!gateway.methods().contains(method)||rides.stream().anyMatch(b->!method.equals(b.paymentMethod())))
            throw error(409,"This payment method is unavailable.");
        if(rides.stream().map(TripService.Booking::requestKey).distinct().count()!=rides.size())
            throw error(400,"Each booking needs its own key.");
        String key=rides.get(0).requestKey();
        var prior=db.queryForList("SELECT * FROM ride_checkouts WHERE passenger_id=? AND request_key=?",u.id(),key);
        if(!prior.isEmpty()){
            if(!decode(prior.get(0)).series().equals(series))throw error(409,"Booking details changed.");
            return view(prior.get(0));
        }
        Instant now=Instant.now();
        if(rides.stream().filter(b->!b.pickupNow()).anyMatch(b->b.pickupAt().isBefore(now.plusSeconds(300))||b.pickupAt().isAfter(now.plusSeconds(180*86400L))))
            throw error(400,"Allow at least five minutes for payment before pickup.");
        var quotes=trips.quotes(rides);
        long total=quotes.stream().mapToLong(FareService.Quote::xofAmount).sum();
        if(total!=order.amountXof())throw error(409,"Fare changed. Refresh the quote before paying.");
        String id=UUID.randomUUID().toString();
        String snapshot=json.writeValueAsString(new Snapshot(series,quotes));
        tx.executeWithoutResult(s->{
            db.queryForList("SELECT id FROM users WHERE id=? FOR UPDATE",u.id());
            for(var ride:rides)if(!db.queryForList("SELECT id FROM trips WHERE passenger_id=? AND request_key=?",u.id(),ride.requestKey()).isEmpty())
                throw error(409,"Ride already booked.");
            if(!db.queryForList("SELECT id FROM ride_checkouts WHERE passenger_id=? AND state IN ('CREATING','PENDING') AND created_at>NOW()-INTERVAL 15 MINUTE",u.id()).isEmpty())
                throw error(409,"Finish the previous checkout before starting another.");
            db.update("INSERT INTO ride_checkouts(id,passenger_id,request_key,provider,amount_xof,snapshot,state) VALUES(?,?,?,?,?,?,'CREATING')",
                id,u.id(),key,method,total,snapshot);
        });
        HostedPayments.Session session;
        try{session=gateway.create(method,id,total);}
        catch(RuntimeException ex){db.update("UPDATE ride_checkouts SET state='FAILED' WHERE id=?",id);throw ex;}
        db.update("UPDATE ride_checkouts SET provider_token=?,redirect_url=?,state='PENDING' WHERE id=?",session.token(),session.url(),id);
        return new View(id,"PENDING",session.url(),null);
    }

    @PostMapping("/checkouts/{id}/verify")
    public View verify(@PathVariable UUID id,HttpServletRequest r){
        var u=passenger(r);
        check(find(id.toString(),u.id()));
        return view(find(id.toString(),u.id()));
    }

    // Server-side reconciliation also covers passengers who close the provider's page.
    @Scheduled(fixedDelay=30000,initialDelay=30000)
    public void reconcile(){
        if(gateway.methods().isEmpty())return;
        for(var row:db.queryForList("SELECT * FROM ride_checkouts WHERE state='PENDING' AND created_at>NOW()-INTERVAL 24 HOUR ORDER BY checked_at LIMIT 10")){
            try{check(row);}catch(RuntimeException e){log.warn("SHUTTLE_ALERT checkout verification delayed {}",row.get("id"));}
        }
        db.update("UPDATE ride_checkouts SET state='REVIEW' WHERE (state='PENDING' AND created_at<=NOW()-INTERVAL 24 HOUR) OR (state='CREATING' AND created_at<NOW()-INTERVAL 5 MINUTE)");
    }
    private void check(Map<String,Object> row){
        String id=(String)row.get("id");
        if(!"PENDING".equals(row.get("state"))||db.update("UPDATE ride_checkouts SET checked_at=NOW() WHERE id=? AND state='PENDING' AND (checked_at IS NULL OR checked_at<NOW()-INTERVAL 8 SECOND)",id)==0)return;
        long owner=(Long)row.get("passenger_id");
        var result=gateway.verify((String)row.get("provider"),id,(String)row.get("provider_token"),(Long)row.get("amount_xof"));
        if(result==null||result==HostedPayments.Result.PENDING)return;
        tx.executeWithoutResult(s->{
            if(db.queryForList("SELECT id FROM ride_checkouts WHERE id=? AND state='PENDING' FOR UPDATE",id).isEmpty())return;
            if(result==HostedPayments.Result.FAILED){
                db.update("UPDATE ride_checkouts SET state='FAILED' WHERE id=?",id);
                return;
            }
            var saved=decode(row);
            var series=saved.series();
            var people=db.query("SELECT id,name,email,phone FROM users WHERE id=? AND active AND NOT blocked AND role='PASSENGER' FOR UPDATE",
                (rs,n)->new User(owner,rs.getString(2),rs.getString(3),rs.getString(4),"PASSENGER","",0,0,null),owner);
            if(result!=HostedPayments.Result.PAID||people.isEmpty()||
                series.bookings().stream().anyMatch(b->(!b.pickupNow() && b.pickupAt().isBefore(Instant.now().plusSeconds(62)))||
                    !db.queryForList("SELECT id FROM trips WHERE passenger_id=? AND request_key=?",owner,b.requestKey()).isEmpty())){
                db.update("UPDATE ride_checkouts SET state='REVIEW' WHERE id=?",id);
                log.warn("SHUTTLE_ALERT checkout needs reconciliation {}",id);
                return;
            }
            var confirmed=trips.reserve(people.get(0),series.bookings(),series.kind(),series.frequency(),saved.quotes(),"AS-PAY-"+id);
            db.update("UPDATE ride_checkouts SET state='PAID',first_trip=?,redirect_url=NULL WHERE id=?",confirmed.get(0).id(),id);
        });
    }
}
