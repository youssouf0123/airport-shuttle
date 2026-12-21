package com.airportshuttle;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.Map;
import java.util.HashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

@RestController
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class Operations extends OncePerRequestFilter {
    private static final org.slf4j.Logger log = LoggerFactory.getLogger(Operations.class);
    private final HikariDataSource pool;
    private final org.springframework.jdbc.core.JdbcTemplate db;
    private volatile long failedPayments, stalledPayments;
    private final LongAdder requests = new LongAdder(), failed = new LongAdder(),
            slow = new LongAdder(), elapsed = new LongAdder();
    private long previousFailures, previousSlow;
    private volatile long lastMinuteErrors, lastMinuteSlow;

    public Operations(HikariDataSource pool, org.springframework.jdbc.core.JdbcTemplate db) { this.pool = pool; this.db=db; }

    @Override protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/") ||
                request.getRequestURI().equals("/api/trip-updates");
    }

    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        long start = System.nanoTime();
        boolean completed = false;
        try {
            chain.doFilter(request, response);
            completed = true;
        } finally {
            long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            int status = completed ? response.getStatus() : 500;
            requests.increment();
            elapsed.add(ms);
            if (status >= 500) failed.increment();
            if (ms >= 1000) slow.increment();
            if (status >= 500 || ms >= 1000) {
                // Only the route pattern, never query values, request bodies or user identifiers.
                log.warn("api_request route={} status={} duration_ms={}",
                        request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE), status, ms);
            }
        }
    }

    @GetMapping("/api/operations/metrics")
    public Map<String,Long> metrics(HttpServletRequest request) {
        Auth.role(Auth.user(request),"DISPATCHER");
        return snapshot();
    }

    private Map<String,Long> snapshot() {
        var stats = pool.getHikariPoolMXBean();
        long count = requests.sum();
        var result = new HashMap<>(Map.of("requests", count, "serverErrors", failed.sum(), "slowRequests", slow.sum(),
                "averageMs", elapsed.sum()/Math.max(1,count), "poolActive", (long)stats.getActiveConnections(),
                "poolIdle", (long)stats.getIdleConnections(), "poolWaiting", (long)stats.getThreadsAwaitingConnection(),
                "poolLimit", (long)pool.getMaximumPoolSize()));
        Runtime vm = Runtime.getRuntime();
        result.put("heapUsed", vm.totalMemory()-vm.freeMemory());
        result.put("heapMax", vm.maxMemory());
        result.put("uptimeSeconds", java.lang.management.ManagementFactory.getRuntimeMXBean().getUptime()/1000);
        result.put("failedPayments",failedPayments);
        result.put("stalledPayments",stalledPayments);
        result.put("minuteErrors", lastMinuteErrors);
        result.put("minuteSlow", lastMinuteSlow);
        return result;
    }

    @Scheduled(initialDelay=60000, fixedDelay=60000)
    void report() {
        try {
            var payments=db.queryForMap("""
                SELECT (SELECT COUNT(*) FROM trip_transactions WHERE status='FAILED' AND created_at>=NOW()-INTERVAL 15 MINUTE) AS failed,
                       (SELECT COUNT(*) FROM trip_transactions WHERE status='PENDING' AND created_at<NOW()-INTERVAL 1 HOUR)
                       + (SELECT COUNT(*) FROM ride_checkouts WHERE state='REVIEW' OR (state IN ('PENDING','CREATING') AND created_at<NOW()-INTERVAL 1 HOUR)) AS stalled
                """);
            failedPayments=((Number)payments.get("failed")).longValue();
            stalledPayments=((Number)payments.get("stalled")).longValue();
            if(failedPayments+stalledPayments>0)
                log.warn("SHUTTLE_ALERT payment review failed={} stalled={}",failedPayments,stalledPayments);
        } catch(org.springframework.dao.DataAccessException ex) {
            log.error("SHUTTLE_ALERT database unavailable for payment checks");
        }
        var stats = snapshot();
        long errors = stats.get("serverErrors") - previousFailures;
        long delays = stats.get("slowRequests") - previousSlow;
        lastMinuteErrors = errors;
        lastMinuteSlow = delays;
        previousFailures = stats.get("serverErrors");
        previousSlow = stats.get("slowRequests");
        log.info("shuttle_metrics {}", stats);
        if (errors >= 3 || delays >= 10 || stats.get("poolWaiting") > 0)
            log.error("SHUTTLE_ALERT errors={} slow={} waiting={}", errors, delays, stats.get("poolWaiting"));
    }
}
