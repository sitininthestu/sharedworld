package link.sharedworld.cloud;

import com.google.gson.*;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/** Installed-app PKCE login. The loopback listener exists only during browser sign-in. */
public final class DesktopGoogleAuth {
    public record Client(String id, String secret) {
        public Client {
            if (id == null || !id.matches("[A-Za-z0-9_.-]{1,200}\\.apps\\.googleusercontent\\.com")) throw new IllegalArgumentException("Use a Google Desktop OAuth client registration.");
            if (secret != null && (secret.length() > 256 || secret.chars().anyMatch(c -> c < 33 || c > 126))) throw new IllegalArgumentException("Invalid desktop OAuth configuration.");
        }
        @Override public String toString() { return "GoogleDesktopClient[redacted]"; }
        public static Client read(Path json) throws IOException {
            if (Files.isSymbolicLink(json) || !Files.isRegularFile(json, LinkOption.NOFOLLOW_LINKS) || Files.size(json) > 32_768) throw new IOException("Invalid desktop OAuth client file.");
            try {
                var installed = JsonParser.parseString(Files.readString(json)).getAsJsonObject().getAsJsonObject("installed");
                return new Client(installed.get("client_id").getAsString(), installed.has("client_secret") ? installed.get("client_secret").getAsString() : null);
            } catch (RuntimeException invalid) { throw new IOException("Expected the downloaded Google Desktop OAuth client JSON."); }
        }
    }
    public record Token(String value) {
        public Token { if (value == null || value.isBlank() || value.length() > 16_384 || value.chars().anyMatch(c -> c <= 32 || c >= 127)) throw new IllegalArgumentException("Invalid access token."); }
        @Override public String toString() { return "GoogleAccessToken[redacted]"; }
    }
    private DesktopGoogleAuth() {}
    private static String random() { byte[] bytes = new byte[32]; new SecureRandom().nextBytes(bytes); return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes); }
    static String challenge(String verifier) {
        try { return Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII))); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    static String form(Map<String, String> fields) {
        return fields.entrySet().stream().map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8)).collect(java.util.stream.Collectors.joining("&"));
    }
    static Map<String, String> query(String raw) {
        if (raw == null || raw.length() > 4096) throw new IllegalArgumentException("Invalid callback.");
        var values = new HashMap<String, String>();
        for (String part : raw.split("&")) {
            var pair = part.split("=", 2);
            if (pair.length != 2) throw new IllegalArgumentException("Invalid callback.");
            String key = URLDecoder.decode(pair[0], StandardCharsets.UTF_8), value = URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
            if (values.putIfAbsent(key, value) != null) throw new IllegalArgumentException("Duplicate OAuth parameter.");
        }
        return values;
    }
    public static final class Pending implements AutoCloseable {
        private final Client client;
        private final String verifier = random(), state = random();
        private final HttpServer listener;
        private final String callback;
        final CompletableFuture<String> code = new CompletableFuture<>();
        public Pending(Client client) throws IOException {
            this.client = Objects.requireNonNull(client);
            listener = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            callback = "http://127.0.0.1:" + listener.getAddress().getPort() + "/callback";
            listener.createContext("/callback", exchange -> {
                int status = 400;
                try {
                    if (exchange.getRequestMethod().equals("GET") && exchange.getRequestURI().getPath().equals("/callback")) {
                        var params = query(exchange.getRequestURI().getRawQuery());
                        if (MessageDigest.isEqual(state.getBytes(StandardCharsets.US_ASCII), params.getOrDefault("state", "").getBytes(StandardCharsets.US_ASCII))) {
                            if (params.containsKey("error")) { code.completeExceptionally(new IOException("Google sign-in was declined.")); status = 200; }
                            else if (params.containsKey("code") && !params.get("code").isBlank()) { code.complete(params.get("code")); status = 200; }
                        }
                    }
                } catch (IllegalArgumentException malformed) { /* Invalid/forged requests cannot cancel the legitimate login. */ }
                byte[] message = (status == 200 ? "Sign-in received. You can return to SharedWorld." : "Invalid sign-in response.").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Cache-Control", "no-store");
                exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
                exchange.sendResponseHeaders(status, message.length);
                try (var body = exchange.getResponseBody()) { body.write(message); }
                finally { exchange.close(); }
            });
            listener.start();
        }
        public URI authorizationUri() {
            return URI.create("https://accounts.google.com/o/oauth2/v2/auth?" + form(Map.of(
                    "client_id", client.id(), "redirect_uri", callback, "response_type", "code", "scope", "https://www.googleapis.com/auth/drive.file",
                    "state", state, "code_challenge", challenge(verifier), "code_challenge_method", "S256", "access_type", "online")));
        }
        String awaitCode(Duration timeout) throws IOException, InterruptedException {
            try { return code.get(timeout.toMillis(), TimeUnit.MILLISECONDS); }
            catch (ExecutionException | TimeoutException failed) { throw new IOException("Google sign-in was cancelled or timed out."); }
        }
        public Token finish() throws IOException, InterruptedException {
            String authorizationCode = awaitCode(Duration.ofMinutes(5));
            var fields = new LinkedHashMap<String, String>();
            fields.put("client_id", client.id()); fields.put("code", authorizationCode); fields.put("code_verifier", verifier);
            fields.put("redirect_uri", callback); fields.put("grant_type", "authorization_code");
            if (client.secret() != null) fields.put("client_secret", client.secret());
            var request = HttpRequest.newBuilder(URI.create("https://oauth2.googleapis.com/token")).timeout(Duration.ofSeconds(8))
                    .header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form(fields))).build();
            var response = GoogleDriveControlStore.sendBounded(HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build(), request);
            if (response.statusCode() != 200) throw new IOException("Google did not complete sign-in. Check the Desktop client registration and consent settings.");
            try {
                var json = JsonParser.parseString(new String(response.body(), StandardCharsets.UTF_8)).getAsJsonObject();
                if (!"Bearer".equalsIgnoreCase(json.get("token_type").getAsString())) throw new IOException("Unsupported Google authorization response.");
                return new Token(json.get("access_token").getAsString());
            } catch (RuntimeException malformed) { throw new IOException("Invalid Google authorization response."); }
        }
        public void close() { listener.stop(0); code.cancel(true); }
    }
}
