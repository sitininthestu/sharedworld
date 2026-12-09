package link.sharedworld.host;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpServer;
import link.sharedworld.SharedWorldDevSessionBridge;
import link.sharedworld.api.SharedWorldApiClient;
import link.sharedworld.api.SharedWorldModels;
import link.sharedworld.sync.ManagedWorldStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.http.HttpClient;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import link.sharedworld.compat.CompatibilityProfile;
import link.sharedworld.integration.E4mcDomainTracker;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

final class SoloHostingManagerTest {
    @TempDir Path tempDir;

    @Test void privateReadyHeartbeatStartsAutosaveAndRecoveryWithoutAJoinTarget() throws Exception {
        var recovery = new AtomicReference<SharedWorldHostingManager.HostRecoveryRecord>();
        var manager = manager(true, recovery);
        try {
            confirm(manager);
            assertEquals(SharedWorldHostingManager.Phase.RUNNING, manager.phase());
            assertNull(field(manager, "publishedJoinTarget"));
            assertTrue((long) field(manager, "lastAutosaveAt") > 0L);
            assertTrue((long) field(manager, "lastSoloHeartbeatNanos") > 0L);
            assertEquals("world-1", recovery.get().worldId());
            assertEquals(7L, recovery.get().runtimeEpoch());
            assertTrue(SharedWorldDevSessionBridge.isHostingSharedWorld());
        } finally {
            SharedWorldDevSessionBridge.setHostingSharedWorld(false, null);
        }
    }

    @Test void legacyHeartbeatStillRequiresAPublishedJoinTarget() throws Exception {
        var recovery = new AtomicReference<SharedWorldHostingManager.HostRecoveryRecord>();
        var manager = manager(false, recovery);
        confirm(manager);
        assertEquals(SharedWorldHostingManager.Phase.CONFIRMING_HOST, manager.phase());
        assertNull(recovery.get());
        assertEquals(0L, (long) field(manager, "lastAutosaveAt"));
    }

    @SuppressWarnings("unchecked")
    private SharedWorldHostingManager manager(boolean solo,
            AtomicReference<SharedWorldHostingManager.HostRecoveryRecord> recovery) throws Exception {
        var api = new SharedWorldApiClient("http://127.0.0.1:1", HttpClient.newHttpClient(),
                () -> new SharedWorldApiClient.SessionIdentity("host", "Host", "dev:test"));
        return manager(api, solo, recovery);
    }

    @Test void delayedRelayRevalidatesAcceptedTicketBeforeAdvertising() throws Exception {
        var consentCount = new AtomicInteger();
        var heartbeatAfterConsent = new AtomicBoolean();
        var ticketSeen = new AtomicReference<String>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String response;
            if (path.equals("/auth/dev-complete")) response = "{\"token\":\"test-token\",\"playerUuid\":\"22222222222222222222222222222222\",\"playerName\":\"Host\",\"expiresAt\":\"2099-01-01T00:00:00Z\"}";
            else if (path.endsWith("/publication/consent")) {
                ticketSeen.set(com.google.gson.JsonParser.parseString(body).getAsJsonObject().get("negotiationId").getAsString());
                consentCount.incrementAndGet();
                response = "{\"accepted\":true}";
            } else if (path.endsWith("/heartbeat-solo")) {
                heartbeatAfterConsent.set(consentCount.get() == 1);
                response = "{\"heartbeat\":{\"runtimeEpoch\":7,\"phase\":\"host-live\",\"joinTarget\":\"join.example\"}}";
            } else { exchange.sendResponseHeaders(404, -1); exchange.close(); return; }
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var output = exchange.getResponseBody()) { output.write(bytes); }
        });
        server.start();
        try {
            var api = new SharedWorldApiClient("http://127.0.0.1:" + server.getAddress().getPort(), HttpClient.newHttpClient(),
                    () -> new SharedWorldApiClient.SessionIdentity("22222222-2222-2222-2222-222222222222", "Host", "dev:test-secret"),
                    java.util.Optional::empty, () -> new CompatibilityProfile(1, "26.2", "fabric", "0.20.1", Map.of(), Map.of()));
            var manager = manager(api, true, new AtomicReference<>());
            set(manager, "phase", SharedWorldHostingManager.Phase.WAITING_FOR_E4MC);
            set(manager, "soloPromptedNegotiation", "accepted-ticket");
            set(manager, "soloPublicationPermitUntilNanos", 0L); // Initial permit already expired during relay allocation.
            E4mcDomainTracker.captureAssignedDomain("join.example");
            Method acquire = SharedWorldHostingManager.class.getDeclaredMethod("driveJoinTargetAcquisition");
            acquire.setAccessible(true);
            assertTrue((boolean) acquire.invoke(manager));
            assertEquals("accepted-ticket", ticketSeen.get());
            assertEquals(1, consentCount.get());
            assertTrue(heartbeatAfterConsent.get());
            assertEquals("join.example", field(manager, "publishedJoinTarget"));
            assertEquals(SharedWorldHostingManager.Phase.RUNNING, manager.phase());
        } finally {
            E4mcDomainTracker.clear();
            SharedWorldDevSessionBridge.setHostingSharedWorld(false, null);
            server.stop(0);
        }
    }

    @SuppressWarnings("unchecked")
    private SharedWorldHostingManager manager(SharedWorldApiClient api, boolean solo,
            AtomicReference<SharedWorldHostingManager.HostRecoveryRecord> recovery) throws Exception {
        // Only production's successful protocol-2 handshake sets this mode.
        if (solo) ((Set<String>) field(api, "soloWorlds")).add("world-1");
        var manager = new SharedWorldHostingManager(api, new ManagedWorldStore(this.tempDir.resolve("managed")),
                null, null, new HostStartupProgressRelayController((w, e, t, p) -> {}, Runnable::run, () -> 0L),
                new SharedWorldHostingManager.HostRecoveryPersistence() {
                    public SharedWorldHostingManager.HostRecoveryRecord load() { return recovery.get(); }
                    public void save(SharedWorldHostingManager.HostRecoveryRecord record) { recovery.set(record); }
                    public void clear() { recovery.set(null); }
                }, HostingEvents.NONE, Runnable::run, Runnable::run);
        set(manager, "world", new Gson().fromJson("{\"id\":\"world-1\",\"name\":\"Solo\",\"ownerUuid\":\"11111111-1111-1111-1111-111111111111\"}",
                SharedWorldModels.WorldSummaryDto.class));
        set(manager, "hostPlayerUuid", "22222222-2222-2222-2222-222222222222");
        set(manager, "runtimeEpoch", 7L);
        set(manager, "hostToken", "token-7");
        set(manager, "startupAttemptId", 7L);
        set(manager, "hostSessionGeneration", 1L);
        set(manager, "phase", SharedWorldHostingManager.Phase.CONFIRMING_HOST);
        ((AtomicBoolean) field(manager, "startupStarted")).set(true);
        return manager;
    }

    private static void confirm(SharedWorldHostingManager manager) throws Exception {
        Method current = SharedWorldHostingManager.class.getDeclaredMethod("currentAttemptContext");
        current.setAccessible(true);
        Object context = current.invoke(manager);
        Method succeeded = SharedWorldHostingManager.class.getDeclaredMethod("onHeartbeatSucceeded", context.getClass(),
                SharedWorldModels.HostHeartbeatResponseDto.class, String.class, boolean.class);
        succeeded.setAccessible(true);
        succeeded.invoke(manager, context, new Gson().fromJson(
                "{\"worldId\":\"world-1\",\"runtimeEpoch\":7,\"phase\":\"host-live\"}",
                SharedWorldModels.HostHeartbeatResponseDto.class), null, false);
    }

    private static Object field(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
