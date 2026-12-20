package com.airportshuttle;

import static com.airportshuttle.Auth.*;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/staff")
public class StaffDirectory {
    private final JdbcTemplate db;

    public StaffDirectory(JdbcTemplate db) {
        this.db = db;
    }

    // Job titles are independent of authentication roles.
    public enum Position { DISPATCHER, MANAGER, DEVELOPER, OTHER }
    public record Member(@NotBlank @Size(max=50) String firstName,
                         @NotBlank @Size(max=50) String lastName,
                         @NotNull Position position, @Size(max=80) String title,
                         @Size(max=30) String phone, @Email @Size(max=190) String email,
                         @NotNull Boolean active) {}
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
             WHERE LOCATE(LOWER(?),LOWER(CONCAT_WS(' ',first_name,last_name,phone,email,position_code,custom_title)))>0
            """;
        String query = search.strip();
        long total = db.queryForObject("SELECT COUNT(*)" + filter, Long.class, query);
        int current = (int)Math.min(page, Math.max(0,total-1)/size);
        var rows = db.queryForList("""
            SELECT id,first_name AS firstName,last_name AS lastName,position_code AS position,
                   custom_title AS title,phone,email,active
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
    public void edit(@PathVariable long id, @Valid @RequestBody Member member, HttpServletRequest request) {
        save(id, member, request);
    }

    private void save(Long id, Member m, HttpServletRequest request) {
        User actor = user(request);
        role(actor, "DISPATCHER");
        String title = m.position() == Position.OTHER ? optional(m.title()) : null;
        Object[] fields = {m.firstName().strip(),m.lastName().strip(),m.position().name(),
                           title,optional(m.phone()),optional(m.email()),m.active(),actor.id()};
        if (id == null) {
            db.update("""
                INSERT INTO staff_members(first_name,last_name,position_code,custom_title,phone,email,active,updated_by)
                VALUES(?,?,?,?,?,?,?,?)
                """, fields);
            request.setAttribute("audit.target","staff "+db.queryForObject("SELECT LAST_INSERT_ID()",Long.class));
        } else {
            Object[] params = java.util.Arrays.copyOf(fields, fields.length+1);
            params[fields.length] = id;
            if (db.update("""
                UPDATE staff_members SET first_name=?,last_name=?,position_code=?,custom_title=?,
                       phone=?,email=?,active=?,updated_by=? WHERE id=?
                """, params) == 0)
                throw error(404, "Staff member not found.");
        }
    }
}
