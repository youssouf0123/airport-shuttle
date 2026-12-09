package com.airportshuttle;

import static com.airportshuttle.Auth.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class TripReports {
	private final TripService trips;
	private final JdbcTemplate db;
	public TripReports(TripService trips,JdbcTemplate db){this.trips=trips;this.db=db;}

	public record Problem(@NotBlank @Pattern(regexp="LOST_ITEM|FARE|PICKUP|OTHER") String category,
		@NotBlank @Size(max=1000) String description,@NotNull UUID requestKey){}
	public record Update(@Positive Long assigneeId,@Size(max=500) String resolution,@Min(0) int version){}
	private static final String ROWS = "SELECT r.id,r.trip_id AS tripId,r.category,r.description,r.version,"
		+"r.assignee_id AS assigneeId,r.created_at AS createdAt,r.resolved_at AS resolvedAt,r.resolution,"
		+"u.name AS reporter,u.role AS reporterRole,a.name AS assignee FROM trip_reports r "
		+"JOIN users u ON u.id=r.reporter_id LEFT JOIN users a ON a.id=r.assignee_id ";

	@PostMapping("/trips/{id}/reports")
	@Transactional
	public Map<String,Object> submit(@PathVariable long id,@Valid @RequestBody Problem problem,HttpServletRequest request){
		User actor=user(request);
		role(actor,"PASSENGER","DRIVER");
		var trip=trips.get(id,actor);
		if ("PASSENGER".equals(actor.role()) && !Set.of("IN_TRANSIT","COMPLETED").contains(trip.status()))
			throw error(409,"You can report a problem once your driver starts the trip with you onboard.");
		db.update("INSERT INTO trip_reports(trip_id,reporter_id,request_key,category,description) VALUES(?,?,?,?,?) ON DUPLICATE KEY UPDATE id=id",
			id,actor.id(),problem.requestKey().toString(),problem.category(),problem.description().trim());
		var report=db.queryForMap("SELECT id,trip_id,category,description FROM trip_reports WHERE reporter_id=? AND request_key=?",actor.id(),problem.requestKey().toString());
		if(((Number)report.get("trip_id")).longValue()!=id || !problem.category().equals(report.get("category")) || !problem.description().trim().equals(report.get("description")))
			throw error(409,"This report reference was already used.");
		return Map.of("id",report.get("id"));
	}
	@GetMapping("/trips/{id}/reports")
	public List<Map<String,Object>> own(@PathVariable long id,HttpServletRequest request){
		User actor=user(request);
		role(actor,"PASSENGER","DRIVER");
		trips.get(id,actor);
		return db.queryForList(ROWS+"WHERE r.trip_id=? AND r.reporter_id=? ORDER BY r.id DESC LIMIT 20",id,actor.id());
	}
	@GetMapping("/reports/dispatchers")
	public List<Map<String,Object>> dispatchers(HttpServletRequest request){
		role(user(request),"DISPATCHER");
		return db.queryForList("SELECT id,name FROM users WHERE role='DISPATCHER' AND active=true ORDER BY name,id");
	}
	@GetMapping("/reports")
	public Map<String,Object> inbox(@RequestParam(defaultValue="false") boolean resolved,@RequestParam(defaultValue="0") int page,HttpServletRequest request){
		role(user(request),"DISPATCHER");
		if(page<0)throw error(400,"Invalid page.");
		var rows=db.queryForList(ROWS+"WHERE r.resolved_at IS "+(resolved?"NOT NULL":"NULL")+" ORDER BY r.id DESC LIMIT 11 OFFSET ?",10L*page);
		return Map.of("content",rows.subList(0,Math.min(10,rows.size())),"hasNext",rows.size()>10);
	}
	@PutMapping("/reports/{id}")
	public void update(@PathVariable long id,@Valid @RequestBody Update change,HttpServletRequest request){
		role(user(request),"DISPATCHER");
		if(change.assigneeId()!=null && db.queryForObject("SELECT COUNT(*) FROM users WHERE id=? AND active=true AND role='DISPATCHER'",Integer.class,change.assigneeId())!=1)
			throw error(400,"Choose an active dispatcher.");
		String resolution=change.resolution()==null?null:change.resolution().trim();
		if(resolution!=null && resolution.isEmpty())throw error(400,"Describe the resolution.");
		int updated=db.update("UPDATE trip_reports SET assignee_id=?,resolution=?,resolved_at=IF(? IS NULL,NULL,CURRENT_TIMESTAMP),version=version+1 WHERE id=? AND version=? AND resolved_at IS NULL",
			change.assigneeId(),resolution,resolution,id,change.version());
		if(updated==0)throw error(409,"This report changed. Refresh the inbox.");
	}
}
