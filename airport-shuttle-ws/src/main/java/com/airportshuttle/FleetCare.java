package com.airportshuttle;

import static com.airportshuttle.Auth.*;
import java.time.LocalDate;
import java.util.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/fleet-care")
public class FleetCare {
    private final JdbcTemplate db;
    private final CompanyFinance finance;
    FleetCare(JdbcTemplate db, CompanyFinance finance){this.db=db;this.finance=finance;}
    enum Kind { OIL, REPAIR, INSPECTION, TIRES, OTHER }
    public record Service(@NotNull UUID requestId,@Positive long vehicleId,@NotNull Kind kind,
        @NotNull LocalDate date,@NotNull @Min(0) @Max(2000000) Integer km,LocalDate nextDate,
        @Positive @Max(2000000) Integer nextKm,@Min(0) @Max(999999999999L) long cost,
        @NotBlank @Size(max=260) String notes){}
    public record Expiry(LocalDate expires){}
    private static final String DOCUMENTS="""
        SELECT 'VEHICLE' kind,d.id,CONCAT_WS(' · ',v.display_label,v.license_plate) label,
            IF(d.is_insurance,'Insurance',d.description) title,d.expires_on expires,d.vehicle_id ownerId
        FROM vehicle_documents d JOIN vehicles v ON v.id=d.vehicle_id AND v.active=true
        WHERE NOT d.is_insurance OR NOT EXISTS(SELECT 1 FROM vehicle_documents n
            WHERE n.vehicle_id=d.vehicle_id AND n.is_insurance AND n.id>d.id)
        UNION ALL
        SELECT 'LICENSE',l.driver_id,u.name,'',l.expires_on,l.driver_id
        FROM driver_documents l JOIN users u ON u.id=l.driver_id AND u.active=true
        """;
    // Only the latest entry of each service type sets its next deadline.
    private static final String SERVICES="""
        SELECT s.id,s.service_type kind,CONCAT_WS(' · ',v.display_label,v.license_plate) label,
          s.performed_on performed,s.notes title,s.odometer km,s.cost_xof cost,s.next_date nextDate,s.next_km nextKm,
          v.mileage currentKm,
          NOT EXISTS(SELECT 1 FROM vehicle_service n WHERE n.vehicle_id=s.vehicle_id
             AND n.service_type=s.service_type AND (n.performed_on>s.performed_on
             OR (n.performed_on=s.performed_on AND n.id>s.id))) latest
        FROM vehicle_service s JOIN vehicles v ON v.id=s.vehicle_id AND v.active=true
        """;
    private static final String DUE="latest AND (nextDate<=CURRENT_DATE+INTERVAL 30 DAY OR nextKm<=currentKm+500)";

    @GetMapping("/summary")
    public Map<String,Object> summary(HttpServletRequest r){
        role(user(r),"DISPATCHER");
        var counts=db.queryForMap("SELECT COUNT(IF(expires<=CURRENT_DATE+INTERVAL 30 DAY,1,NULL)) documents,"
            +"COUNT(*)-COUNT(expires) missing FROM ("+DOCUMENTS+") docs");
        counts.put("service",db.queryForObject("SELECT COUNT(*) FROM ("+SERVICES+") s WHERE "+DUE,Long.class));
        return counts;
    }

    @GetMapping
    @Transactional(readOnly=true)
    public Map<String,Object> list(HttpServletRequest r,@RequestParam(defaultValue="false") boolean documents,
        @RequestParam(defaultValue="false") boolean due,@RequestParam(defaultValue="") String search,
        @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="5") int size){
        role(user(r),"DISPATCHER");
        if(page<0||!Set.of(5,10,20).contains(size)||search.length()>160)throw error(400,"Invalid search.");
        String filter=" FROM ("+(documents?DOCUMENTS:SERVICES)+") items WHERE LOCATE(LOWER(?),LOWER(CONCAT_WS(' ',label,title,kind)))>0";
        if(due)filter+=" AND ("+(documents?"expires<=CURRENT_DATE+INTERVAL 30 DAY":DUE)+")";
        String term=search.strip();
        long total=db.queryForObject("SELECT COUNT(*)"+filter,Long.class,term);
        String order=documents?"expires IS NULL,expires,kind,id":"performed DESC,id DESC";
        return Map.of("total",total,"items",db.queryForList("SELECT *"+filter+" ORDER BY "+order+" LIMIT ? OFFSET ?",term,size,(long)page*size));
    }

    @PutMapping("/documents/{kind}/{id}")
    public void expiry(HttpServletRequest r,@PathVariable String kind,@PathVariable long id,@RequestBody Expiry input){
        role(user(r),"DISPATCHER");
        if(input.expires()==null && ("LICENSE".equals(kind) || ("VEHICLE".equals(kind) &&
            Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM vehicle_documents WHERE id=? AND is_insurance)",Boolean.class,id)))))
            throw error(400,"License and insurance expiration dates cannot be cleared.");
        String table=switch(kind){
            case "LICENSE" -> "driver_documents SET expires_on=? WHERE driver_id=?";
            case "VEHICLE" -> "vehicle_documents SET expires_on=? WHERE id=?";
            default -> throw error(400,"Unknown document type.");
        };
        if(db.update("UPDATE "+table,input.expires(),id)!=1)throw error(404,"Document not found.");
    }

    @PostMapping("/services")
    @Transactional
    public void service(HttpServletRequest r,@Valid @RequestBody Service s){
        User actor=user(r);
        role(actor,"DISPATCHER");
        if(s.date().isAfter(LocalDate.now(ReportDates.ZONE)) ||
           (s.nextDate()!=null&&!s.nextDate().isAfter(s.date())) ||
           (s.nextKm()!=null&&s.nextKm()<=s.km()))
            throw error(400,"Check the service date and next service targets.");
        if(db.queryForList("SELECT id FROM vehicles WHERE id=? AND active=true FOR UPDATE",s.vehicleId()).isEmpty())
            throw error(404,"Vehicle not found.");
        var key=s.requestId().toString();
        r.setAttribute("audit.target","vehicle "+s.vehicleId()+" "+s.kind());
        if(!db.queryForList("SELECT id FROM vehicle_service WHERE recorded_by=? AND request_id=? FOR UPDATE",actor.id(),key).isEmpty()){
            if(db.queryForObject("""
                SELECT COUNT(*) FROM vehicle_service WHERE recorded_by=? AND request_id=? AND vehicle_id=?
                  AND service_type=? AND performed_on=? AND odometer=? AND next_date <=> ? AND next_km <=> ?
                  AND cost_xof=? AND notes=?
                """,Integer.class,actor.id(),key,s.vehicleId(),s.kind().name(),s.date(),s.km(),s.nextDate(),s.nextKm(),s.cost(),s.notes().strip())==1)return;
            throw error(409,"This request recorded different service details.");
        }
        db.update("""
            INSERT INTO vehicle_service(vehicle_id,recorded_by,request_id,service_type,performed_on,
               odometer,next_date,next_km,cost_xof,notes) VALUES(?,?,?,?,?,?,?,?,?,?)
            """,s.vehicleId(),actor.id(),key,s.kind().name(),s.date(),s.km(),s.nextDate(),s.nextKm(),s.cost(),s.notes().strip());
        db.update("UPDATE vehicles SET mileage=GREATEST(COALESCE(mileage,0),?) WHERE id=?",s.km(),s.vehicleId());
        if(s.cost()>0){
            var category=s.kind()==Kind.REPAIR?CompanyFinance.Category.REPAIR:CompanyFinance.Category.SERVICE;
            finance.record(new CompanyFinance.Expense(s.date(),category,s.vehicleId(),s.cost(),s.kind()+" · "+s.notes().strip(),s.requestId()),r);
            r.setAttribute("audit.target","vehicle "+s.vehicleId()+" "+s.kind()+" "+key);
        }
    }
}
