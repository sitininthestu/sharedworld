package link.sharedworld.cloud;

import org.junit.jupiter.api.Test;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import static org.junit.jupiter.api.Assertions.*;

final class DesktopGoogleAuthTest {
    private DesktopGoogleAuth.Client client() { return new DesktopGoogleAuth.Client("123-test.apps.googleusercontent.com", "fixture-secret"); }
    @Test void pkceUsesThePublishedS256VectorAndRedactsTokens() {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", DesktopGoogleAuth.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"));
        assertFalse(client().toString().contains("fixture-secret"));
        assertFalse(new DesktopGoogleAuth.Token("private-token").toString().contains("private-token"));
        assertThrows(IllegalArgumentException.class, () -> DesktopGoogleAuth.query("state=a&state=b"));
        assertThrows(IllegalArgumentException.class, () -> new DesktopGoogleAuth.Client("https://attacker.invalid", "secret"));
    }
    @Test void forgedCallbacksCannotCompleteOrCancelTheActualLogin() throws Exception {
        try (var pending = new DesktopGoogleAuth.Pending(client())) {
            var params = DesktopGoogleAuth.query(pending.authorizationUri().getRawQuery());
            assertEquals("https://www.googleapis.com/auth/drive.file", params.get("scope"));
            assertEquals("S256", params.get("code_challenge_method"));
            assertEquals("online", params.get("access_type"));
            URI redirect = URI.create(params.get("redirect_uri"));
            assertEquals("127.0.0.1", redirect.getHost());
            assertTrue(redirect.getPort() > 0);
            var http = HttpClient.newHttpClient();
            int bad = http.send(HttpRequest.newBuilder(URI.create(redirect + "?state=forged&code=bad")).GET().build(), HttpResponse.BodyHandlers.discarding()).statusCode();
            assertEquals(400, bad); assertFalse(pending.code.isDone());
            int good = http.send(HttpRequest.newBuilder(URI.create(redirect + "?state=" + params.get("state") + "&code=fixture-code")).GET().build(), HttpResponse.BodyHandlers.discarding()).statusCode();
            assertEquals(200, good);
            assertEquals("fixture-code", pending.awaitCode(Duration.ofSeconds(1)));
        }
    }
    @Test void cancellingSignInStopsTheLoopbackListener() throws Exception {
        var pending = new DesktopGoogleAuth.Pending(client());
        URI callback = URI.create(DesktopGoogleAuth.query(pending.authorizationUri().getRawQuery()).get("redirect_uri"));
        pending.close();
        assertTrue(pending.code.isCancelled());
        assertThrows(Exception.class, () -> HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(callback).timeout(Duration.ofSeconds(1)).GET().build(), HttpResponse.BodyHandlers.discarding()));
    }
}
