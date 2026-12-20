package com.airportshuttle;

import static com.airportshuttle.Auth.*;
import jakarta.servlet.http.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.HandlerMapping;

@RestController
@RequestMapping("/api/control")
public class DispatchControl {
    private final JdbcTemplate db;
    DispatchControl(JdbcTemplate db) { this.db=db; }
    enum Level { DISPATCHER, MANAGER, ADMINISTRATOR }
    record Change(Level access, Level previous) {}

    static void check(HttpServletRequest request, JdbcTemplate db, User actor) {
        String route=String.valueOf(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
        boolean write=Set.of("POST","PUT","DELETE","PATCH").contains(request.getMethod());
        if(write && !route.endsWith("/location") && !route.endsWith("/preview") &&
                route.matches("/api/(drivers|vehicles|fleet-care|staff|finance|earnings|control|trips|shared-rides|reports)(/.*)?"))
            request.setAttribute("audit.actor",actor);
        if(!actor.role().equals("DISPATCHER")) return;
        if(!write && (route.startsWith("/api/trips/") || route.equals("/api/notifications") || route.equals("/api/trip-updates"))) return;
        boolean admin=route.startsWith("/api/control/");
        boolean managed=admin || route.matches("/api/(finance|staff|earnings|operations|fleet-care)(/.*)?")
            || route.startsWith("/api/{directory:") || route.endsWith("/transactions") && write
            || route.matches("/api/(drivers|vehicles)/.*") || route.equals("/api/vehicles")
            || route.equals("/api/drivers") && (write || !"true".equals(request.getParameter("summary")));
        if(!managed) return;
        var access=db.queryForList("SELECT dispatch_access FROM users WHERE id=? AND role='DISPATCHER' AND active=true",String.class,actor.id());
        if(access.isEmpty() || (admin ? !"ADMINISTRATOR".equals(access.get(0)) : "DISPATCHER".equals(access.get(0))))
            throw error(403,"This action requires additional permissions.");
    }

    static void audit(HttpServletRequest request,HttpServletResponse response,JdbcTemplate db) {
        if(!(request.getAttribute("audit.actor") instanceof User actor)) return;
        Object pattern=request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        Object ids=request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        String target=String.valueOf(request.getAttribute("audit.target")!=null?request.getAttribute("audit.target"):ids);
        try {
            db.update("INSERT INTO operation_audit(actor_id,actor_role,action,target,result) VALUES(?,?,?,?,?)",
                actor.id(),actor.role(),request.getMethod()+" "+pattern,target.substring(0,Math.min(140,target.length())),response.getStatus());
        } catch (org.springframework.dao.DataAccessException ex) {
            org.slf4j.LoggerFactory.getLogger(DispatchControl.class).error("SHUTTLE_ALERT Audit write failed for {} by account {}",pattern,actor.id());
        }
    }

    @GetMapping("/accounts")
    public List<Map<String,Object>> accounts(HttpServletRequest r,@RequestParam(defaultValue="0") int page) {
        role(user(r),"DISPATCHER");
        return db.queryForList("SELECT id,name,email,dispatch_access AS access FROM users WHERE active=true AND role='DISPATCHER' ORDER BY id LIMIT 11 OFFSET ?", Math.max(0L,page)*10);
    }

    @PutMapping("/accounts/{id}")
    @Transactional
    public void change(HttpServletRequest r,@PathVariable long id,@RequestBody Change input) {
        User actor=user(r);
        role(actor,"DISPATCHER");
        if(actor.id()==id || input.access()==null || input.previous()==null)
            throw error(400,"Choose another account and a valid permission level.");
        var admins=db.queryForList("SELECT id FROM users WHERE role='DISPATCHER' AND active=true AND dispatch_access='ADMINISTRATOR' ORDER BY id FOR UPDATE", Long.class);
        if(!admins.contains(actor.id())) throw error(403,"Administrator required.");
        if(db.update("UPDATE users SET dispatch_access=? WHERE id=? AND active=true AND role='DISPATCHER' AND dispatch_access=?",
            input.access().name(),id,input.previous().name())!=1) throw error(409,"Refresh this account before changing access.");
        r.setAttribute("audit.target",id+" "+input.previous()+" → "+input.access());
    }

    @GetMapping("/audit")
    public List<Map<String,Object>> auditLog(HttpServletRequest r,@RequestParam(defaultValue="0") long before) {
        role(user(r),"DISPATCHER");
        return db.queryForList("""
            SELECT a.id,a.occurred_at AS occurredAt,a.actor_id AS actorId,a.actor_role AS actorRole,
                   u.name,a.action,a.target,a.result FROM operation_audit a LEFT JOIN users u ON u.id=a.actor_id
            WHERE a.id<? ORDER BY a.id DESC LIMIT 21
            """,before>0?before:Long.MAX_VALUE);
    }
}
