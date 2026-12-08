package link.sharedworld.api;

import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import link.sharedworld.compat.CompatibilityProfile;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

final class SoloSessionApiTest {
    @Test void soloReadinessAndRequestsUseExplicitProtocolWithoutLegacyFallback() throws Exception {
        var seen = new AtomicReference<String>();
        var pathSeen = new AtomicReference<String>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (!path.startsWith("/auth/")) { seen.set(body); pathSeen.set(path); }
            String response;
            if (path.equals("/auth/dev-complete")) response = "{\"token\":\"test-token\",\"playerUuid\":\"11111111111111111111111111111111\",\"playerName\":\"HostA\",\"expiresAt\":\"2099-01-01T00:00:00Z\"}";
            else if (path.endsWith("/session/enter-solo")) response = "{\"action\":\"host\",\"world\":{\"id\":\"world-1\"}}";
            else if (path.endsWith("/heartbeat-solo")) response = "{\"heartbeat\":{\"runtimeEpoch\":1,\"phase\":\"host-live\"},\"negotiation\":{\"runtimeEpoch\":1,\"negotiationId\":\"request-1\",\"joiners\":[{\"playerUuid\":\"guest\",\"playerName\":\"Guest\"}]}}";
            else if (path.endsWith("/publication/consent")) response = "{\"accepted\":true}";
            else { exchange.sendResponseHeaders(404, -1); exchange.close(); return; }
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (var output = exchange.getResponseBody()) { output.write(bytes); }
        });
        server.start();
        try {
            var api = new SharedWorldApiClient("http://127.0.0.1:" + server.getAddress().getPort(), HttpClient.newHttpClient(),
                    () -> new SharedWorldApiClient.SessionIdentity("11111111-1111-1111-1111-111111111111", "HostA", "dev:test-secret"),
                    java.util.Optional::empty, () -> new CompatibilityProfile(1, "1.21.11", "fabric", "0.18.2", Map.of(), Map.of()));
            api.enterSession("world-1");
            assertEquals("/worlds/world-1/session/enter-solo", pathSeen.get());
            assertEquals(2, JsonParser.parseString(seen.get()).getAsJsonObject().get("hostingProtocol").getAsInt());
            assertTrue(api.isSoloWorld("world-1"));
            api.beginSoloAttempt("world-1");
            api.heartbeatHost("world-1", 1, "host-token", null);
            assertFalse(JsonParser.parseString(seen.get()).getAsJsonObject().get("worldReady").getAsBoolean());
            api.markSoloWorldReady("world-1", 1);
            var response = api.heartbeatHost("world-1", 1, "host-token", null);
            assertTrue(JsonParser.parseString(seen.get()).getAsJsonObject().get("worldReady").getAsBoolean());
            assertNull(response.joinTarget());
            assertEquals("request-1", api.soloNegotiation("world-1").negotiationId());
            api.consentSoloPublication("world-1", 1, "host-token", "request-1");
            assertEquals("/worlds/world-1/publication/consent", pathSeen.get());
            api.beginSoloAttempt("world-1");
            assertNull(api.soloNegotiation("world-1"));
        } finally { server.stop(0); }
    }
}
