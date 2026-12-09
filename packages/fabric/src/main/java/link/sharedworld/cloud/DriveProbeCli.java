package link.sharedworld.cloud;

import com.google.gson.*;
import java.awt.Desktop;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;

/** Opt-in live-provider gate. No gameplay or real saves are opened by this diagnostic. */
public final class DriveProbeCli {
    private DriveProbeCli() {}
    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IOException("Usage: java -jar sharedworld-cloud-probe.jar <desktop-oauth-client.json>");
        var config = DesktopGoogleAuth.Client.read(Path.of(args[0]));
        DesktopGoogleAuth.Token token;
        try (var pending = new DesktopGoogleAuth.Pending(config)) {
            System.out.println("Sign in to Google in your browser. This probe only requests access to files created or opened by this app.");
            System.out.println("It creates a disposable SharedWorld test folder, tests conditional updates, then removes that folder.");
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) Desktop.getDesktop().browse(pending.authorizationUri());
            else System.out.println("Open this sign-in link: " + pending.authorizationUri());
            token = pending.finish();
        }
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NEVER).build();
        String folder = null, file = null;
        try {
            var metadata = new JsonObject();
            metadata.addProperty("title", "SharedWorld disposable safety test " + UUID.randomUUID());
            metadata.addProperty("mimeType", "application/vnd.google-apps.folder");
            folder = create(client, token, metadata);
            var initial = CloudControl.idle(UUID.randomUUID().toString(), "0".repeat(64));
            var control = new JsonObject(); control.addProperty("title", "disposable-control");
            control.addProperty("mimeType", "application/octet-stream"); control.addProperty("description", CloudControlCodec.encode(initial));
            var parents = new JsonArray(); var parent = new JsonObject(); parent.addProperty("id", folder); parents.add(parent); control.add("parents", parents);
            file = create(client, token, control);
            ConditionalWriteProbe.verify(new GoogleDriveControlStore(token::value, folder, file));
            System.out.println("PASS: stale updates rejected; simultaneous updates have exactly one winner.");
            System.out.println("This is single-account provider evidence, not a gameplay or shared-account acceptance test.");
        } finally {
            if (file != null) remove(client, token, file);
            if (folder != null) remove(client, token, folder);
        }
    }
    private static String create(HttpClient client, DesktopGoogleAuth.Token token, JsonObject metadata) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("https://www.googleapis.com/drive/v2/files?fields=id"))
                .timeout(Duration.ofSeconds(8)).header("Authorization", "Bearer " + token.value())
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(metadata.toString(), StandardCharsets.UTF_8)).build();
        var response = GoogleDriveControlStore.sendBounded(client, request);
        if (response.statusCode() != 200 && response.statusCode() != 201) throw new IOException("Could not create the disposable Drive probe (HTTP " + response.statusCode() + ").");
        try {
            String id = JsonParser.parseString(new String(response.body(), StandardCharsets.UTF_8)).getAsJsonObject().get("id").getAsString();
            GoogleDriveControlStore.validId(id); return id;
        } catch (RuntimeException malformed) { throw new IOException("Drive omitted the disposable file identifier."); }
    }
    private static void remove(HttpClient client, DesktopGoogleAuth.Token token, String id) throws Exception {
        GoogleDriveControlStore.validId(id);
        var request = HttpRequest.newBuilder(URI.create("https://www.googleapis.com/drive/v2/files/" + id))
                .timeout(Duration.ofSeconds(8)).header("Authorization", "Bearer " + token.value()).DELETE().build();
        int code = GoogleDriveControlStore.sendBounded(client, request).statusCode();
        if (code != 204 && code != 404) System.err.println("The disposable test folder could not be fully cleaned up; remove the SharedWorld disposable safety test folder in Drive.");
    }
}
