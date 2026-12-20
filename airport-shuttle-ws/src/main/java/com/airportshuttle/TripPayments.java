package com.airportshuttle;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static com.airportshuttle.Auth.*;

@RestController
@RequestMapping("/api/trips/{tripId}/transactions")
public class TripPayments {
	private final JdbcTemplate db;
	private final TripService trips;
	public TripPayments(JdbcTemplate db, TripService trips) {this.db=db;this.trips=trips;}

	public record Entry(@NotNull @Pattern(regexp="PAYMENT|REFUND") String kind,
		@NotNull @Pattern(regexp="ORANGE_MONEY|WAVE|MOOV_MONEY|CASH") String provider,
		@NotBlank @Size(max=100) String reference,@Positive long amountXof,
		@NotNull @Pattern(regexp="PENDING|CONFIRMED|FAILED") String status, @Positive Long paymentId, UUID refundKey) {}

	@GetMapping
	public List<Map<String,Object>> records(@PathVariable long tripId,HttpServletRequest request) {
		User actor=user(request);
		role(actor,"DISPATCHER","PASSENGER");
		trips.get(tripId,actor);
		return db.queryForList("SELECT t.id,t.kind,t.provider,COALESCE(p.reference,t.reference) AS reference,t.payment_id AS paymentId,"
			+"CASE WHEN p.id IS NOT NULL AND t.reference<>p.reference THEN SUBSTRING(t.reference,11) END AS refundKey,"
			+"t.amount_xof AS amountXof,t.status,t.created_at AS createdAt FROM trip_transactions t LEFT JOIN trip_transactions p ON p.id=t.payment_id WHERE t.trip_id=? ORDER BY t.id DESC",tripId);
	}

	@PostMapping
	@Transactional
	public void record(@PathVariable long tripId,@Valid @RequestBody Entry entry,HttpServletRequest request) {
		User dispatcher=user(request);
		role(dispatcher,"DISPATCHER");
		if(db.queryForList("SELECT id FROM trips WHERE id=? FOR UPDATE",tripId).isEmpty()) throw error(404,"Trip not found.");
		request.setAttribute("audit.target","trip "+tripId+" "+entry.kind()+" "+entry.status()+" "+entry.amountXof()+" CFA");
        String reference=entry.reference().trim();
		Long paymentId=entry.paymentId();
		boolean refund="REFUND".equals(entry.kind());
		if(!refund && (paymentId!=null || entry.refundKey()!=null))throw error(400,"Only refunds can link to a payment.");
		if(paymentId!=null){
			var payments=db.queryForList("SELECT reference FROM trip_transactions WHERE id=? AND trip_id=? AND provider=? AND kind='PAYMENT' AND status='CONFIRMED'",paymentId,tripId,entry.provider());
			if(payments.isEmpty() || !reference.equals(payments.get(0).get("reference")))
				throw error(409,"Choose a confirmed payment receipt for this ride.");
		}
		if(entry.refundKey()!=null){
			if(paymentId==null)throw error(400,"Choose the original payment.");
			reference="AS-REFUND-"+entry.refundKey();
		}
		var prior=db.queryForList("SELECT id,trip_id,amount_xof,status,payment_id FROM trip_transactions WHERE provider=? AND reference=? AND kind=? FOR UPDATE",entry.provider(),reference,entry.kind());
		if(!prior.isEmpty()){
			var row=prior.get(0);
			if(((Number)row.get("trip_id")).longValue()!=tripId || ((Number)row.get("amount_xof")).longValue()!=entry.amountXof())
				throw error(409,"This reference already belongs to a different transaction.");
			if(paymentId!=null && !paymentId.equals(row.get("payment_id")))throw error(409,"This refund belongs to another payment.");
			if(entry.status().equals(row.get("status")))return;
			if(!"PENDING".equals(row.get("status")))throw error(409,"This transaction has already been reconciled.");
			alertFailure(entry);
			db.update("UPDATE trip_transactions SET status=?,confirmed_at=IF(?='CONFIRMED',CURRENT_TIMESTAMP,NULL) WHERE id=?",entry.status(),entry.status(),row.get("id"));
			return;
		}
		if(refund && paymentId==null){
			var matches=db.queryForList("SELECT id FROM trip_transactions WHERE trip_id=? AND kind='PAYMENT' AND status='CONFIRMED' AND provider=? AND reference=?",Long.class,tripId,entry.provider(),reference);
			if(matches.isEmpty())throw error(409,"Select a confirmed payment receipt before recording a refund.");
			paymentId=matches.get(0);
		}
		if("REFUND".equals(entry.kind()) && !"FAILED".equals(entry.status())){
			long receiptAvailable=db.queryForObject("SELECT p.amount_xof-COALESCE((SELECT SUM(r.amount_xof) FROM trip_transactions r WHERE r.payment_id=p.id AND r.status IN ('PENDING','CONFIRMED')),0) FROM trip_transactions p WHERE p.id=?",Long.class,paymentId);
			if(entry.amountXof()>receiptAvailable)throw error(409,"Refund exceeds the available amount on this receipt.");
			long available=db.queryForObject("SELECT COALESCE(SUM(CASE WHEN kind='PAYMENT' AND status='CONFIRMED' THEN amount_xof WHEN kind='REFUND' AND status IN ('CONFIRMED','PENDING') THEN -amount_xof ELSE 0 END),0) FROM trip_transactions WHERE trip_id=? AND provider=?",Long.class,tripId,entry.provider());
			if(entry.amountXof()>available)throw error(409,"Refund exceeds the confirmed payment available for this provider.");
		}
		alertFailure(entry);
		db.update("INSERT INTO trip_transactions(trip_id,recorded_by,kind,provider,reference,amount_xof,status,payment_id,confirmed_at) VALUES(?,?,?,?,?,?,?,?,IF(?='CONFIRMED',CURRENT_TIMESTAMP,NULL))",
			tripId,dispatcher.id(),entry.kind(),entry.provider(),reference,entry.amountXof(),entry.status(),paymentId,entry.status());
	}

    private void alertFailure(Entry entry){
        if("FAILED".equals(entry.status()))
            org.slf4j.LoggerFactory.getLogger(TripPayments.class).warn("SHUTTLE_ALERT payment failure recorded for {}",entry.kind());
    }
}
