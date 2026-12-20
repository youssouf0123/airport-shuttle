package com.airportshuttle;

import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
public class TripUpdates {
    private static final class Client {
        final SseEmitter stream = new SseEmitter(300_000L);
        final AtomicBoolean dirty = new AtomicBoolean(true);
        final AtomicBoolean roster = new AtomicBoolean();
        final AtomicBoolean sending = new AtomicBoolean();
        long lastSent;
    }

    // User IDs are positive. Zero is the dispatcher audience.
    private final ConcurrentMap<Long, Set<Client>> clients = new ConcurrentHashMap<>();
    private final ThreadPoolExecutor writers = new ThreadPoolExecutor(2, 4, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(256));

    @GetMapping(value="/api/trip-updates", produces="text/event-stream")
    public SseEmitter subscribe(HttpServletRequest request, HttpServletResponse response) {
        var user = Auth.user(request);
        long audience = "DISPATCHER".equals(user.role()) ? 0L : user.id();
        response.setHeader("X-Accel-Buffering", "no");
        Client client = new Client();
        clients.compute(audience, (id, group) -> {
            if (group == null) group = ConcurrentHashMap.newKeySet();
            group.add(client);
            return group;
        });
        Runnable remove = () -> clients.computeIfPresent(audience, (id, group) -> {
            group.remove(client);
            return group.isEmpty() ? null : group;
        });
        client.stream.onCompletion(remove);
        client.stream.onTimeout(remove);
        client.stream.onError(error -> remove.run());
        return client.stream;
    }

    // Send only a refresh hint. Data is always fetched through the authenticated API.
    void changed(long passenger, Long driver) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                mark(0L);
                mark(passenger);
                if (driver != null) mark(driver);
            }
        });
    }

    void dutyChanged() {
        var group=clients.get(0L);
        if(group!=null)group.forEach(client->{client.roster.set(true);client.dirty.set(true);});
    }

    private void mark(long id) {
        var group = clients.get(id);
        if (group != null) group.forEach(client -> client.dirty.set(true));
    }

    @Scheduled(fixedDelay=1000)
    void flush() {
        long now = System.currentTimeMillis();
        clients.values().forEach(group -> group.forEach(client -> {
            if (!client.sending.compareAndSet(false, true)) return;
            if (!client.dirty.get() && now - client.lastSent < 20000) {
                client.sending.set(false);
                return;
            }
            try {
                writers.execute(() -> {
                    try {
                        client.stream.send(client.dirty.getAndSet(false)
                                ? SseEmitter.event().data(client.roster.getAndSet(false)?"roster":"refresh") : SseEmitter.event().comment("keepalive"));
                        client.lastSent = now;
                    } catch (IOException | IllegalStateException error) {
                        client.stream.completeWithError(error);
                    } finally {
                        client.sending.set(false);
                    }
                });
            } catch (RejectedExecutionException busy) {
                client.sending.set(false);
            }
        }));
    }

    // Close streams before Tomcat starts waiting for active requests.
    @org.springframework.context.event.EventListener(org.springframework.context.event.ContextClosedEvent.class)
    void closeStreams() {
        clients.values().forEach(group -> group.forEach(client -> client.stream.complete()));
        clients.clear();
    }

    @PreDestroy void stop() {
        writers.shutdownNow();
    }
}
