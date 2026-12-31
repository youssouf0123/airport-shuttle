package com.airportshuttle;

import static com.airportshuttle.Auth.*;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Locale;
import java.util.Objects;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/staff")
public class StaffDirectory {
    private final JdbcTemplate db;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public StaffDirectory(JdbcTemplate db) {
        this.db = db;
    }

    // Job titles are independent of authentication roles.
    public enum Position { DISPATCHER, MANAGER, DEVELOPER, OTHER }
    public record Member(@NotBlank @Size(max=50) String firstName,
                         @NotBlank @Size(max=50) String lastName,
                         @NotNull Position position, @Size(max=80) String title,
                         @Size(max=30) String phone, @Email @Size(max=190) String email,
                         @NotNull Boolean active, @Size(max=72) String password) {}
    public record Directory(List<Map<String,Object>> members, long total, int page) {}

    @GetMapping
    @Transactional(readOnly=true)
    public Directory list(@RequestParam(defaultValue="") String search,
                          @RequestParam(defaultValue="0") int page,
                          @RequestParam(defaultValue="5") int size, HttpServletRequest request) {
        role(user(request), "DISPATCHER");
        if (search.length()>190 || page<0 || !Set.of(5,10,20).contains(size))
            throw error(400, "Invalid staff search or page.");
        String filter = """
             FROM staff_members
             WHERE deleted=false AND LOCATE(LOWER(?),LOWER(CONCAT_WS(' ',first_name,last_name,phone,email,position_code,custom_title)))>0
            """;
        String query = search.strip();
        long total = db.queryForObject("SELECT COUNT(*)" + filter, Long.class, query);
        int current = (int)Math.min(page, Math.max(0,total-1)/size);
        var rows = db.queryForList("""
            SELECT id,first_name AS firstName,last_name AS lastName,position_code AS position,
                   custom_title AS title,phone,email,active,dispatcher_user_id IS NOT NULL AS hasLogin
            """ + filter + " ORDER BY active DESC,last_name,first_name,id LIMIT ? OFFSET ?",
            query, size, (long)current*size);
        return new Directory(rows,total,current);
    }

    private static String optional(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }

    @PostMapping
    @Transactional
    public void create(@Valid @RequestBody Member member, HttpServletRequest request) {
        save(null, member, request);
    }

    @PutMapping("/{id}")
    @Transactional
    public void edit(@PathVariable long id, @Valid @RequestBody Member member, HttpServletRequest request) {
        save(id, member, request);
    }

    public record Status(@NotNull Boolean active) {}

    @PutMapping("/{id}/status")
    @Transactional
    public void status(@PathVariable long id, @Valid @RequestBody Status input, HttpServletRequest request) {
        changeStatus(id, input.active(), false, request);
    }

    @DeleteMapping("/{id}")
    @Transactional
    public void delete(@PathVariable long id, HttpServletRequest request) {
        changeStatus(id, false, true, request);
    }

    private void changeStatus(long id, boolean active, boolean deleted, HttpServletRequest request) {
        User actor = user(request);
        role(actor, "DISPATCHER");
        var rows = db.queryForList(
                "SELECT dispatcher_user_id FROM staff_members WHERE id=? AND deleted=false FOR UPDATE", id);
        if (rows.isEmpty()) throw error(404, "Staff member not found.");
        Long accountId = (Long) rows.get(0).get("dispatcher_user_id");
        if (accountId != null) {
            String access = db.queryForObject(
                    "SELECT dispatch_access FROM users WHERE id=? AND role='DISPATCHER' FOR UPDATE",
                    String.class, accountId);
            if (actor.id() == accountId || !"DISPATCHER".equals(access))
                throw error(403, "Manage elevated or your own account through account settings.");
            db.update("UPDATE users SET active=? WHERE id=?", active, accountId);
        }
        // Keep historical payouts and audit records linked to the original staff member.
        db.update("UPDATE staff_members SET active=?,deleted=?,updated_by=? WHERE id=?",
                active, deleted, actor.id(), id);
        request.setAttribute("audit.target", "staff " + id + (deleted ? " removed" : active ? " unblocked" : " blocked"));
    }

    private void save(Long id, Member m, HttpServletRequest request) {
        User actor = user(request);
        role(actor, "DISPATCHER");
        String title = m.position() == Position.OTHER ? optional(m.title()) : null;
        Object[] fields = {m.firstName().strip(),m.lastName().strip(),m.position().name(),
                           title,optional(m.phone()),optional(m.email()),m.active(),actor.id()};
        Long accountId = null;
        if (id != null) {
            var existing = db.queryForList("SELECT dispatcher_user_id FROM staff_members WHERE id=? AND deleted=false FOR UPDATE", id);
            if (existing.isEmpty()) throw error(404, "Staff member not found.");
            accountId = (Long) existing.get(0).get("dispatcher_user_id");
        }
        String email = optional(m.email());
        if (email != null) email = email.toLowerCase(Locale.ROOT);
        String password = m.password();
        boolean setPassword = password != null && !password.isEmpty();
        if (setPassword && (password.length() < 10 || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72))
            throw error(400, "Use a password of at least 10 characters and at most 72 UTF-8 bytes.");
        if ((setPassword || accountId != null) && email == null)
            throw error(400, "An email address is required for dispatcher access.");
        String name = m.firstName().strip() + " " + m.lastName().strip();
        if (name.length() > 100) throw error(400, "Staff name is too long.");
        try {
            if (accountId == null && setPassword) {
                db.update("""
                    INSERT INTO users(name,email,phone,password_hash,role,dispatch_access,active,email_verified)
                    VALUES(?,?,?,?,'DISPATCHER','DISPATCHER',?,true)
                    """, name,email,optional(m.phone()),encoder.encode(password),m.active());
                accountId = db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
            } else if (accountId != null) {
                var account = db.queryForMap("SELECT email,active,dispatch_access FROM users WHERE id=? AND role='DISPATCHER' FOR UPDATE", accountId);
                boolean changesAccess = setPassword || !Objects.equals(email,account.get("email"))
                        || !Objects.equals(m.active(),account.get("active"));
                if (changesAccess && (!"DISPATCHER".equals(account.get("dispatch_access")) || actor.id()==accountId))
                    throw error(403, "Manage elevated or your own account through account settings.");
                db.update("UPDATE users SET name=?,phone=?,email=?,active=? WHERE id=?",
                        name,optional(m.phone()),email,m.active(),accountId);
                if (setPassword) db.update("UPDATE users SET password_hash=? WHERE id=?",encoder.encode(password),accountId);
            }
        } catch (DuplicateKeyException e) {
            throw error(409, "A dispatcher account already uses this email. Choose a different email address.");
        }
        if (id == null) {
            db.update("""
                INSERT INTO staff_members(first_name,last_name,position_code,custom_title,phone,email,active,updated_by,dispatcher_user_id)
                VALUES(?,?,?,?,?,?,?,?,?)
                """, fields[0],fields[1],fields[2],fields[3],fields[4],email,fields[6],fields[7],accountId);
            request.setAttribute("audit.target","staff "+db.queryForObject("SELECT LAST_INSERT_ID()",Long.class));
        } else {
            db.update("""
                UPDATE staff_members SET first_name=?,last_name=?,position_code=?,custom_title=?,
                       phone=?,email=?,active=?,updated_by=?,dispatcher_user_id=? WHERE id=?
                """, fields[0],fields[1],fields[2],fields[3],fields[4],email,fields[6],fields[7],accountId,id);
        }
    }
}
