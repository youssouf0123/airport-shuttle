package com.airportshuttle;

import static com.airportshuttle.Auth.*;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class FleetDirectory {
    private final JdbcTemplate db;

    public FleetDirectory(JdbcTemplate db) {
        this.db = db;
    }

    record Query(String fields, String source, String ordering, String searchable) {
        String all() { return fields + source + ordering; }
    }

    static final Query DRIVERS = new Query(
        "SELECT u.id,u.name,u.email,u.phone,u.address,u.role,v.display_label AS vehicle,u.active,u.seats,u.luggage_capacity AS luggageCapacity,u.vehicle_id AS vehicleId,v.display_label AS vehicleLabel,(SELECT AVG(score) FROM trip_ratings WHERE driver_id=u.id) AS averageRating,(SELECT COUNT(*) FROM trip_ratings WHERE driver_id=u.id) AS ratingCount,EXISTS(SELECT 1 FROM driver_documents dd WHERE dd.driver_id=u.id) AS hasLicenseDocument,(SELECT file_name FROM driver_documents dd WHERE dd.driver_id=u.id) AS licenseFileName,(SELECT content_type FROM driver_documents dd WHERE dd.driver_id=u.id) AS licenseContentType,"+FleetValidity.LICENSE+" AS licenseExpires",
        " FROM users u LEFT JOIN vehicles v ON v.id=u.vehicle_id AND v.active=true WHERE u.role='DRIVER' AND (u.active=true OR u.blocked=true)",
        " ORDER BY u.name,u.id",
        "u.name,u.phone,u.email,v.vehicle_year,v.make,v.model,v.color");

    static final Query VEHICLES = new Query(
        "SELECT v.id,v.vehicle_year AS year,v.make,v.model,v.color,v.doors,v.seatbelts,v.wheelchair_ramp AS wheelchairRamp,v.license_plate AS licensePlate,v.vin,v.engine_type AS engineType,v.mileage,v.active,u.id AS driverId,u.name AS driverName,u.phone AS driverPhone,"+FleetValidity.insurance("v.id")+" AS insuranceExpires",
        " FROM vehicles v LEFT JOIN users u ON u.vehicle_id=v.id AND u.role='DRIVER' AND u.active=true WHERE v.active=true",
        " ORDER BY v.vehicle_year DESC,v.make,v.model,v.id,u.id",
        "v.vehicle_year,v.make,v.model,v.license_plate,v.vin,v.color,u.name");

    private static final Query ASSIGNMENTS = new Query(
        VEHICLES.fields(), VEHICLES.source() + " AND u.id IS NOT NULL",
        " ORDER BY u.name,u.id,v.id", "u.name,u.phone,u.email,v.vehicle_year,v.make,v.model,v.license_plate,v.vin,v.color");

    private static final Query ACTIVE_DRIVERS = new Query(
        "SELECT u.id,u.name,v.display_label AS vehicleLabel",
        " FROM users u LEFT JOIN vehicles v ON v.id=u.vehicle_id AND v.active=true WHERE u.role='DRIVER' AND u.active=true",
        DRIVERS.ordering(), DRIVERS.searchable());

    private static final Query ACTIVE_STAFF = new Query(
        "SELECT id, CONCAT_WS(' ',first_name,last_name) AS name, position_code AS position, custom_title AS title",
        " FROM staff_members WHERE active=true", " ORDER BY last_name,first_name,id",
        "first_name,last_name,phone,email");

    public record Page(List<Map<String,Object>> rows, long total, long count, int page) {}

    @GetMapping("/{directory:drivers|vehicles|assignments|active-drivers|active-staff}/page")
    @Transactional(readOnly=true)
    public Page page(@PathVariable String directory, @RequestParam(defaultValue="") String search, @RequestParam(defaultValue="0") int page,
                     @RequestParam(defaultValue="5") int size, HttpServletRequest request) {
        role(user(request), "DISPATCHER");
        if (page < 0 || !Set.of(5,10,20).contains(size) || search.length()>190)
            throw error(400, "Invalid directory search or page.");
        Query q = switch (directory) {
            case "drivers" -> DRIVERS;
            case "vehicles" -> VEHICLES;
            case "assignments" -> ASSIGNMENTS;
            case "active-drivers" -> ACTIVE_DRIVERS;
            case "active-staff" -> ACTIVE_STAFF;
            default -> throw error(404, "Unknown directory.");
        };
        String term = search.replaceAll("[\\s()+.·-]", "");
        String source = q.source();
        long count = db.queryForObject("SELECT COUNT(*)" + source, Long.class);
        long total = count;
        var args = new java.util.ArrayList<Object>();
        if (!term.isEmpty()) {
            source += " AND LOCATE(LOWER(?),LOWER(REGEXP_REPLACE(CONCAT_WS(''," + q.searchable()
                    + "), '[[:space:]()+.·-]', '')))>0";
            args.add(term);
            total = db.queryForObject("SELECT COUNT(*)" + source, Long.class, term);
        }
        int current = (int)Math.min(page, Math.max(0,total-1)/size);
        args.add(size);
        args.add((long)current*size);
        var rows = db.queryForList(q.fields() + source + q.ordering() + " LIMIT ? OFFSET ?", args.toArray());
        return new Page(rows,total,count,current);
    }
}
