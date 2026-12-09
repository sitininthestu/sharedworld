package link.sharedworld.cloud;

import com.google.gson.*;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.Flow;

/** Experimental Drive v2 metadata CAS. Not enabled for gameplay until live-provider validation. */
public final class GoogleDriveControlStore implements ConditionalCloudStore {
    @FunctionalInterface public interface AccessToken { String get() throws IOException; }
    private static final String FIELDS = "id,etag,description,mimeType,parents(id),userPermission(role),labels(trashed)";
    private final HttpClient client;
    private final AccessToken token;
    private final URI origin;
    private final String folderId;
    private final String fileId;

    public GoogleDriveControlStore(AccessToken token, String folderId, String fileId) {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NEVER).build(),
                token, URI.create("https://www.googleapis.com"), folderId, fileId);
    }
    GoogleDriveControlStore(HttpClient client, AccessToken token, URI origin, String folderId, String fileId) {
        if (client.followRedirects() != HttpClient.Redirect.NEVER) throw new IllegalArgumentException("Cloud credentials must not follow redirects.");
        if (!origin.equals(URI.create("https://www.googleapis.com")) && !(origin.getScheme().equals("http")
                && "127.0.0.1".equals(origin.getHost()) && origin.getUserInfo() == null && origin.getRawQuery() == null
                && origin.getRawFragment() == null && (origin.getPath().isEmpty() || origin.getPath().equals("/")))) {
            throw new IllegalArgumentException("Unsupported Drive API origin.");
        }
        validId(folderId); validId(fileId);
        this.client = client; this.token = Objects.requireNonNull(token); this.origin = origin;
        this.folderId = folderId; this.fileId = fileId;
    }
    static void validId(String id) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,256}")) throw new IllegalArgumentException("Invalid Drive file id.");
    }
    @Override public Read read() throws IOException, InterruptedException {
        return parse(call("GET", null, null));
    }
    @Override public Read compareAndSet(Read expected, CloudControl replacement) throws IOException, InterruptedException {
        Objects.requireNonNull(expected); Objects.requireNonNull(replacement);
        if (!expected.control().worldId().equals(replacement.worldId())
                || !expected.control().compatibilityHash().equals(replacement.compatibilityHash())
                || expected.control().revision().equals(replacement.revision())) throw new IOException("Invalid control transition.");
        var body = new JsonObject(); body.addProperty("description", CloudControlCodec.encode(replacement));
        Read updated = parse(call("PATCH", expected.version(), body.toString()));
        if (!updated.control().equals(replacement) || expected.version().equals(updated.version())) {
            throw new IOException("Drive did not confirm the exact conditional update.");
        }
        return updated;
    }
    private HttpResponse<byte[]> call(String method, String version, String body) throws IOException, InterruptedException {
        String secret = token.get();
        if (secret == null || secret.isBlank() || secret.chars().anyMatch(c -> c <= 32 || c >= 127)) throw new IOException("Google sign-in is required.");
        var builder = HttpRequest.newBuilder(origin.resolve("/drive/v2/files/" + fileId + "?fields=" + FIELDS))
                .timeout(Duration.ofSeconds(8)).header("Authorization", "Bearer " + secret).header("Accept", "application/json");
        if (version != null) builder.header("If-Match", version);
        builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        if (body != null) builder.header("Content-Type", "application/json; charset=UTF-8");
        HttpResponse<byte[]> response = sendBounded(client, builder.build());
        if (response.statusCode() == 412) throw new Conflict();
        if (response.statusCode() == 401 || response.statusCode() == 403) throw new IOException("Google Drive access was denied. Stop hosting and reconnect your account.");
        if (response.statusCode() != 200) throw new IOException("Google Drive request failed (HTTP " + response.statusCode() + ").");
        return response;
    }
    private Read parse(HttpResponse<byte[]> response) throws IOException {
        try {
            var json = JsonParser.parseString(new String(response.body(), StandardCharsets.UTF_8)).getAsJsonObject();
            if (!fileId.equals(json.get("id").getAsString()) || !"application/octet-stream".equals(json.get("mimeType").getAsString())
                    || json.getAsJsonObject("labels").get("trashed").getAsBoolean()) throw new IOException("Invalid cloud control file.");
            var parents = json.getAsJsonArray("parents");
            if (parents.size() != 1 || !folderId.equals(parents.get(0).getAsJsonObject().get("id").getAsString())) throw new IOException("Control file is outside this shared world folder.");
            String role = json.getAsJsonObject("userPermission").get("role").getAsString();
            if (!Set.of("owner", "writer").contains(role)) throw new IOException("This Google account cannot host this world.");
            String etag = json.get("etag").getAsString();
            String headerTag = response.headers().firstValue("ETag").orElse(etag);
            if (!etag.equals(headerTag)) throw new IOException("Google returned inconsistent control versions.");
            Instant date = ZonedDateTime.parse(response.headers().firstValue("Date").orElseThrow(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            return new Read(CloudControlCodec.decode(json.get("description").getAsString()), etag, date);
        } catch (RuntimeException malformed) { throw new IOException("Google returned invalid control metadata.", malformed); }
    }

    static HttpResponse<byte[]> sendBounded(HttpClient client, HttpRequest request) throws IOException, InterruptedException {
        CompletableFuture<HttpResponse<byte[]>> future = client.sendAsync(request, unused -> new LimitedBody());
        try { return future.get(10, TimeUnit.SECONDS); }
        catch (TimeoutException timeout) { future.cancel(true); throw new IOException("Google request timed out; its result is unknown."); }
        catch (InterruptedException interrupted) { future.cancel(true); throw interrupted; }
        catch (ExecutionException failed) { throw new IOException("Google request failed; its result is unknown."); }
    }
    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        final CompletableFuture<byte[]> result = new CompletableFuture<>();
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        Flow.Subscription subscription;
        public CompletionStage<byte[]> getBody() { return result; }
        public void onSubscribe(Flow.Subscription value) { subscription = value; value.request(Long.MAX_VALUE); }
        public void onNext(List<ByteBuffer> values) {
            for (ByteBuffer value : values) {
                if (value.remaining() > 65_536 - bytes.size()) { subscription.cancel(); result.completeExceptionally(new IOException("Cloud metadata is too large.")); return; }
                byte[] part = new byte[value.remaining()]; value.get(part); bytes.writeBytes(part);
            }
        }
        public void onError(Throwable error) { result.completeExceptionally(new IOException("Cloud response failed.")); }
        public void onComplete() { result.complete(bytes.toByteArray()); }
    }
}
