package com.airportshuttle;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import static com.airportshuttle.Auth.error;

/** Eligibility is evaluated at request time, independently of account suspension. */
final class FleetValidity {
    static final String LICENSE="(SELECT l.expires_on FROM driver_documents l WHERE l.driver_id=u.id)";
    static String insurance(String vehicle) {
        return "(SELECT i.expires_on FROM vehicle_documents i WHERE i.vehicle_id="+vehicle+
            " AND i.is_insurance=1 ORDER BY i.id DESC LIMIT 1)";
    }
    static final String POLICY=insurance("u.vehicle_id");
    static String validThrough(String day) {
        return "COALESCE("+LICENSE+">="+day+",1) AND COALESCE("+POLICY+">="+day+",1)";
    }
    static final String CURRENT=validThrough("UTC_DATE()");
    static final String ON_ROUTE="EXISTS(SELECT 1 FROM trips tr WHERE tr.driver_id=u.id AND tr.status IN ('EN_ROUTE','ARRIVING','BOARDING','IN_TRANSIT'))";

    static void require(JdbcTemplate db,long driver,Instant pickup) {
        LocalDate day=pickup.atZone(ReportDates.ZONE).toLocalDate();
        LocalDate today=LocalDate.now(ReportDates.ZONE);
        if(day.isBefore(today))day=today;
        var flags=db.queryForObject("SELECT "+LICENSE+"<?,"+POLICY+"<? FROM users u WHERE u.id=?",
            (rs,n)->new boolean[]{rs.getBoolean(1),rs.getBoolean(2)},day,day,driver);
        if(flags[0])
            throw error(409,"Driver license expired or not valid through pickup. Renew it before dispatch.");
        if(flags[1])
            throw error(409,"Vehicle insurance expired or not valid through pickup. Renew it or assign another vehicle.");
    }

    static List<Map<String,Object>> alerts(JdbcTemplate db){
        return db.queryForList("""
            SELECT * FROM (
              SELECT 'LICENSE' kind,u.name label,l.expires_on expires
              FROM driver_documents l JOIN users u ON u.id=l.driver_id AND u.active
              UNION ALL
              SELECT 'INSURANCE',CONCAT_WS(' · ',v.display_label,NULLIF(v.license_plate,''),u.name),d.expires_on
              FROM vehicle_documents d JOIN vehicles v ON v.id=d.vehicle_id AND v.active
              LEFT JOIN users u ON u.vehicle_id=v.id AND u.active AND u.role='DRIVER'
              WHERE d.is_insurance AND NOT EXISTS (SELECT 1 FROM vehicle_documents n
                   WHERE n.vehicle_id=d.vehicle_id AND n.is_insurance AND n.id>d.id)
            ) docs WHERE expires<=UTC_DATE()+INTERVAL 30 DAY ORDER BY expires,label LIMIT 5
            """);
    }
}
