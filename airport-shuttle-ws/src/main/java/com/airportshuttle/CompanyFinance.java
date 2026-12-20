package com.airportshuttle;

import static com.airportshuttle.Auth.*;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.util.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/finance")
public class CompanyFinance {
    private final NamedParameterJdbcTemplate db;

    public CompanyFinance(NamedParameterJdbcTemplate db) {
        this.db = db;
    }

    public enum Category { STAFF, INSURANCE, REPAIR, SERVICE, FUEL, OTHER }
    public record Expense(@NotNull LocalDate date, @NotNull Category category, @Positive Long vehicleId,
                          @Positive @Max(999999999999L) long amount, @NotBlank @Size(max=300) String description,
                          @NotNull UUID requestId) {}

    @PostMapping("/expenses")
    @Transactional
    public Map<String, Boolean> record(@Valid @RequestBody Expense expense, HttpServletRequest request) {
        User actor = user(request);
        role(actor, "DISPATCHER");
        if (expense.date().isAfter(LocalDate.now(ReportDates.ZONE)))
            throw error(400, "Choose today or an earlier expense date.");
        if (expense.category() == Category.STAFF)
            throw error(400, "Record staff pay in Earnings.");
        if (expense.category() != Category.OTHER && expense.vehicleId() == null)
            throw error(400, "Select a vehicle for this expense.");
        Map<String,Object> params = new HashMap<>();
        params.put("actor", actor.id());
        params.put("key", expense.requestId().toString());
        params.put("vehicle", expense.vehicleId());
        params.put("date", expense.date());
        params.put("category", expense.category().name());
        params.put("amount", expense.amount());
        params.put("description", expense.description().trim());
        if (expense.vehicleId() != null && db.queryForObject(
                "SELECT COUNT(*) FROM vehicles WHERE id=:vehicle", params, Long.class) == 0)
            throw error(400, "Unknown vehicle.");
        db.update("""
            INSERT INTO company_expenses(recorded_by,request_id,vehicle_id,spent_on,category,amount_xof,description)
            VALUES(:actor,:key,:vehicle,:date,:category,:amount,:description)
            ON DUPLICATE KEY UPDATE id=id
            """, params);
        if (db.queryForObject("""
            SELECT COUNT(*) FROM company_expenses WHERE recorded_by=:actor AND request_id=:key
            AND vehicle_id <=> :vehicle AND spent_on=:date AND category=:category
            AND amount_xof=:amount AND description=:description
            """, params, Long.class) == 0)
            throw error(409, "This request already recorded a different expense.");
        request.setAttribute("audit.target","expense "+expense.requestId());
        return Map.of("ok", true);
    }

    @GetMapping
    @Transactional(readOnly=true)
    public Map<String,Object> report(@RequestParam LocalDate from, @RequestParam LocalDate to,
            @RequestParam(required=false) Long vehicleId, @RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="5") int size, HttpServletRequest request) {
        role(user(request), "DISPATCHER");
        if (from.isAfter(to) || from.getYear()<1000 || to.getYear()>9998)
            throw error(400, "Invalid date range.");
        Map<String,Object> params = new HashMap<>();
        params.put("from", from);
        params.put("to", to);
        params.put("start", ReportDates.start(from));
        params.put("end", ReportDates.after(to));
        var result = new HashMap<>(db.queryForMap("""
            SELECT COUNT(*) AS rides, COALESCE(SUM(t.fare_xof),0) AS fares
            FROM trips t WHERE t.status='COMPLETED' AND t.completed_at>=:start AND t.completed_at<:end
            """, params));
        result.putAll(db.queryForMap("""
            SELECT COALESCE(SUM(IF(kind='PAYMENT',amount_xof,0)),0) AS payments,
                   COALESCE(SUM(IF(kind='REFUND',amount_xof,0)),0) AS refunds
            FROM trip_transactions WHERE status='CONFIRMED' AND confirmed_at>=:start AND confirmed_at<:end
            """, params));
        result.putAll(db.queryForMap("""
            SELECT COALESCE(SUM(driver_amount_xof),0) AS payouts,
                   COUNT(IF(currency='USD',1,NULL)) AS usdCount,
                   COUNT(*)-COUNT(driver_amount_xof) AS incomplete
            FROM driver_payouts WHERE driver_id IS NOT NULL AND paid_at>=:start AND paid_at<:end
            """, params));
        result.putAll(db.queryForMap("""
            SELECT COALESCE(SUM(IF(category='STAFF',amount_xof,0)),0)
                   + (SELECT COALESCE(SUM(staff_amount_xof),0) FROM driver_payouts
                      WHERE staff_id IS NOT NULL AND paid_at>=:start AND paid_at<:end) AS staff,
                   COALESCE(SUM(IF(vehicle_id IS NOT NULL,amount_xof,0)),0) AS fleet,
                   COALESCE(SUM(IF(category='OTHER' AND vehicle_id IS NULL,amount_xof,0)),0) AS overhead
            FROM company_expenses WHERE spent_on BETWEEN :from AND :to
            """, params));
        // Match receipts to the completion cohort even when the money moved on another day.
        result.putAll(db.queryForMap("""
            SELECT COALESCE(SUM(GREATEST(balance,0)),0) AS outstanding,
                   COALESCE(SUM(GREATEST(-balance,0)),0) AS excess,
                   COUNT(IF(balance<>0,1,NULL)) AS unmatched
            FROM (SELECT t.id,t.fare_xof-COALESCE(SUM(IF(x.kind='PAYMENT',x.amount_xof,-x.amount_xof)),0) balance
                  FROM trips t LEFT JOIN trip_transactions x ON t.id=x.trip_id AND x.status='CONFIRMED'
                  WHERE t.status='COMPLETED' AND t.completed_at>=:start AND t.completed_at<:end
                  GROUP BY t.id,t.fare_xof) cohort
            """,params));
        result.putAll(db.queryForMap("""
            SELECT COUNT(*) AS allocationErrors FROM driver_payouts p
            WHERE p.driver_id IS NOT NULL AND p.paid_at>=:start AND p.paid_at<:end
              AND p.amount_units<>(SELECT COALESCE(SUM(i.earned_units),0) FROM driver_payout_items i WHERE i.payout_id=p.id)
            """,params));
        result.putAll(db.queryForMap("""
            SELECT COUNT(*) AS pendingTransactions FROM trip_transactions
            WHERE status='PENDING' AND created_at>=:start AND created_at<:end
            """,params));
        String filter = " FROM company_expenses e WHERE e.spent_on BETWEEN :from AND :to";
        if (vehicleId != null) {
            filter += " AND e.vehicle_id=:vehicle";
            params.put("vehicle", vehicleId);
        }
        result.putAll(db.queryForMap("SELECT COUNT(*) AS total, COALESCE(SUM(e.amount_xof),0) AS subtotal" + filter, params));
        int limit = Set.of(5,10,20).contains(size) ? size : 5;
        params.put("limit", limit);
        params.put("offset", (long)Math.max(page,0)*limit);
        result.put("expenses", db.queryForList("""
            SELECT e.id,e.spent_on AS spentOn,e.category,e.vehicle_id AS vehicleId,e.amount_xof AS amount,e.description
            """ + filter + " ORDER BY e.spent_on DESC,e.id DESC LIMIT :limit OFFSET :offset", params));
        result.put("vehicles", db.queryForList("""
            SELECT id, CONCAT_WS(' ',make,model,license_plate,CONCAT('#',id)) AS label FROM vehicles ORDER BY label
            """, params));
        return result;
    }
}
