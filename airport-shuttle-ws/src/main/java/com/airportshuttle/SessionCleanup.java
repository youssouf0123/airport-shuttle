package com.airportshuttle;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class SessionCleanup {
    private static final Logger log = LoggerFactory.getLogger(SessionCleanup.class);
    private static final int BATCH = 50;
    private static final int ATTEMPTS = 3;
    private final JdbcTemplate db;

    public SessionCleanup(JdbcTemplate db) { this.db = db; }

    @Scheduled(cron="${shuttle.session.cleanup-cron}")
    public void clean() {
        // MySQL named locks belong to the physical connection, across batch commits.
        db.execute((ConnectionCallback<Void>) connection -> {
            if (!connection.getAutoCommit()) throw new SQLException("Session cleanup requires autocommit");
            try (var lock = connection.createStatement()) {
                try (var result = lock.executeQuery("SELECT GET_LOCK(CONCAT('sessions:',MD5(DATABASE())),0)")) {
                    if (!result.next() || result.getInt(1) != 1) return null;
                }
                try {
                    long cutoff = System.currentTimeMillis();
                    for (int batch=0; batch<100; batch++) {
                        if (!deleteBatch(connection,cutoff)) break;
                    }
                    lock.executeUpdate("DELETE FROM session_cleanup_conflicts WHERE occurred_at < NOW() - INTERVAL 90 DAY LIMIT 500");
                } finally {
                    lock.execute("SELECT RELEASE_LOCK(CONCAT('sessions:',MD5(DATABASE())))");
                }
            }
            return null;
        });
    }

    private boolean deleteBatch(Connection connection, long cutoff) throws SQLException {
        // Select without locks, then delete by primary key only if the session is still expired.
        var keys = new ArrayList<String>(BATCH);
        try (var select = connection.prepareStatement(
                "SELECT PRIMARY_ID FROM SPRING_SESSION WHERE EXPIRY_TIME < ? ORDER BY EXPIRY_TIME, PRIMARY_ID LIMIT ?")) {
            select.setLong(1,cutoff);
            select.setInt(2,BATCH);
            try (var rows = select.executeQuery()) {
                while (rows.next()) keys.add(rows.getString(1));
            }
        }
        if (keys.isEmpty()) return false;
        String placeholders = String.join(",", Collections.nCopies(keys.size(),"?"));
        String sql = "DELETE FROM SPRING_SESSION WHERE PRIMARY_ID IN (" + placeholders + ") AND EXPIRY_TIME < ?";
        for (int attempt=1; attempt<=ATTEMPTS; attempt++) {
            try (var delete = connection.prepareStatement(sql)) {
                for (int i=0;i<keys.size();i++) delete.setString(i+1,keys.get(i));
                delete.setLong(keys.size()+1,cutoff);
                delete.executeUpdate();
                return keys.size()==BATCH;
            } catch (SQLException e) {
                if (e.getErrorCode()!=1213 && e.getErrorCode()!=1205) throw e;
                log.warn("Session cleanup lock conflict, MySQL code {}, attempt {}/{}, batch size {}",
                         e.getErrorCode(),attempt,ATTEMPTS,keys.size());
                try (var audit = connection.prepareStatement("""
                    INSERT INTO session_cleanup_conflicts(connection_id,mysql_code,sql_state,attempt,batch_size)
                    VALUES(CONNECTION_ID(),?,?,?,?)
                    """)) {
                    audit.setInt(1,e.getErrorCode());
                    audit.setString(2,e.getSQLState());
                    audit.setInt(3,attempt);
                    audit.setInt(4,keys.size());
                    audit.executeUpdate();
                } catch (SQLException auditFailure) {
                    log.warn("Could not record session cleanup conflict",auditFailure);
                }
                if (attempt==ATTEMPTS) throw e;
                try {
                    Thread.sleep(ThreadLocalRandom.current().nextLong(50,151)*attempt);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return false;
    }
}
