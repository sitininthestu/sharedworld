package link.sharedworld.cloud;

import com.google.gson.*;
import com.sun.net.httpserver.*;
import org.junit.jupiter.api.Test;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

final class GoogleDriveControlStoreTest {
    @Test void realHttpRequestsUseExactEtagsAndRejectStaleUpdates() throws Exception {
        try (var fixture = new Fixture()) {
            ConditionalWriteProbe.verify(fixture.store());
            assertTrue(fixture.conflicts.get() >= 2);
            assertEquals("Bearer fixture-token", fixture.authorization);
            assertEquals("application/json; charset=UTF-8", fixture.contentType);
            assertNull(fixture.protocolError);
        }
    }
    @Test void providerIgnoringConditionsFailsScratchProbe() throws Exception {
        try (var fixture = new Fixture()) {
            fixture.ignoreCondition = true;
            assertThrows(IOException.class, () -> ConditionalWriteProbe.verify(fixture.store()));
        }
    }
    @Test void revokedReadOnlyAndWrongFolderCannotGrantAccess() throws Exception {
        try (var fixture = new Fixture()) {
            fixture.denied = true;
            IOException denied = assertThrows(IOException.class, () -> fixture.store().read());
            assertFalse(denied.toString().contains("fixture-token"));
            fixture.denied = false; fixture.role = "reader";
            assertThrows(IOException.class, () -> fixture.store().read());
            fixture.role = "writer"; fixture.parent = "unrelated-folder";
            assertThrows(IOException.class, () -> fixture.store().read());
        }
    }
    @Test void redirectsAndOversizedMetadataFailClosed() throws Exception {
        try (var fixture = new Fixture()) {
            fixture.redirect = true;
            assertThrows(IOException.class, () -> fixture.store().read());
            assertEquals(0, fixture.redirectHits.get());
            fixture.redirect = false; fixture.oversized = true;
            assertThrows(IOException.class, () -> fixture.store().read());
            fixture.oversized = false; fixture.etag = "* ";
            assertThrows(IOException.class, () -> fixture.store().read());
        }
    }
    @Test void controlAndSnapshotPointerTravelTogether() throws Exception {
        try (var fixture = new Fixture()) {
            var client = new CloudLeaseClient(fixture.store(), CloudAuthorityChecks.WORLD, CloudAuthorityChecks.HASH);
            var grant = client.acquire(false);
            var saved = new CloudControl.Snapshot("verified-snapshot", CloudAuthorityChecks.HASH, 4096);
            client.finish(grant.authority(), saved);
            var read = fixture.store().read();
            assertNull(read.control().holder());
            assertEquals(saved, read.control().snapshot());
            assertEquals(1, read.control().epoch());
        }
    }
    private static final class Fixture implements AutoCloseable {
        final HttpServer server;
        final ExecutorService executor = Executors.newCachedThreadPool();
        CloudControl value = CloudControl.idle(CloudAuthorityChecks.WORLD, CloudAuthorityChecks.HASH);
        long revision = 1;
        volatile String authorization, contentType, protocolError, etag;
        volatile String parent = "world-folder", role = "writer";
        volatile boolean denied, ignoreCondition, redirect, oversized;
        final AtomicInteger conflicts = new AtomicInteger(), redirectHits = new AtomicInteger();
        Fixture() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(executor);
            server.createContext("/drive/v2/files/control-file", this::handle);
            server.createContext("/credential-trap", exchange -> { redirectHits.incrementAndGet(); exchange.sendResponseHeaders(500, -1); exchange.close(); });
            server.start();
        }
        GoogleDriveControlStore store() {
            return new GoogleDriveControlStore(HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build(),
                    () -> "fixture-token", URI.create("http://127.0.0.1:" + server.getAddress().getPort()), "world-folder", "control-file");
        }
        synchronized void handle(HttpExchange exchange) throws IOException {
            try {
                authorization = exchange.getRequestHeaders().getFirst("Authorization");
                if (denied) { reply(exchange, 403, "fixture-token must never be echoed in exceptions"); return; }
                if (redirect) { exchange.getResponseHeaders().set("Location", "/credential-trap"); exchange.sendResponseHeaders(302, -1); return; }
                if (oversized) { reply(exchange, 200, "x".repeat(70_000)); return; }
                String version = "\"v" + revision + "\"";
                if (exchange.getRequestMethod().equals("PATCH")) {
                    contentType = exchange.getRequestHeaders().getFirst("Content-Type");
                    if (!ignoreCondition && !version.equals(exchange.getRequestHeaders().getFirst("If-Match"))) {
                        conflicts.incrementAndGet(); reply(exchange, 412, "stale"); return;
                    }
                    JsonObject patch = JsonParser.parseString(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
                    if (patch.size() != 1 || !patch.has("description")) protocolError = "Unexpected metadata fields changed";
                    value = CloudControlCodec.decode(patch.get("description").getAsString());
                    revision++;
                }
                var json = new JsonObject();
                json.addProperty("id", "control-file"); json.addProperty("etag", etag == null ? "\"v" + revision + "\"" : etag);
                json.addProperty("mimeType", "application/octet-stream"); json.addProperty("description", CloudControlCodec.encode(value));
                var parents = new JsonArray(); var folder = new JsonObject(); folder.addProperty("id", parent); parents.add(folder); json.add("parents", parents);
                var permission = new JsonObject(); permission.addProperty("role", role); json.add("userPermission", permission);
                var labels = new JsonObject(); labels.addProperty("trashed", false); json.add("labels", labels);
                reply(exchange, 200, json.toString());
            } finally { exchange.close(); }
        }
        static void reply(HttpExchange exchange, int status, String body) throws IOException {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (var output = exchange.getResponseBody()) { output.write(bytes); }
        }
        public void close() { server.stop(0); executor.shutdownNow(); }
    }
}
