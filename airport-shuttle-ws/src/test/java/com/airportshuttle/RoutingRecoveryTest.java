package com.airportshuttle;

import com.sun.net.httpserver.HttpServer;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;

class RoutingRecoveryTest {
    @Test void repeatedOutagesPauseTrafficAndThenRecover() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var calls = new AtomicInteger();
        server.createContext("/", exchange -> {
            try (exchange) {
                if (calls.incrementAndGet() <= 3) {
                    exchange.sendResponseHeaders(503,-1);
                    return;
                }
                byte[] json = """
                    {"routes":[{"distance":100,"duration":30,"geometry":{"coordinates":[[0,0],[1,1]]}}]}
                    """.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type","application/json");
                exchange.sendResponseHeaders(200,json.length);
                exchange.getResponseBody().write(json);
            }
        });
        server.start();
        try {
            var service = new FareService(null,BigDecimal.ONE,"http://127.0.0.1:"+server.getAddress().getPort());
            var points = List.of(new double[]{0,0},new double[]{1,1});
            for (int i=0;i<4;i++)
                assertThatThrownBy(() -> service.route(points)).isInstanceOf(ResponseStatusException.class);
            assertThat(calls.get()).isEqualTo(3);
            ReflectionTestUtils.setField(service,"resumeAt",0L);
            assertThat(service.route(points).durationSeconds()).isEqualTo(30);
            assertThat(calls.get()).isEqualTo(4);
        } finally {
            server.stop(0);
        }
    }
}
