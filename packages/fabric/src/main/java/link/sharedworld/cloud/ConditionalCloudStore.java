package link.sharedworld.cloud;

import java.io.IOException;
import java.time.Instant;

/** A provider must enforce If-Match atomically; never emulate this using read + ordinary write. */
public interface ConditionalCloudStore {
    record Read(CloudControl control, String version, Instant serverTime) {
        public Read {
            if (control == null || version == null || version.length() > 1024
                    || !version.matches("\"[\\x21\\x23-\\x7e]+\"") || serverTime == null) {
                throw new IllegalArgumentException("Provider omitted a strong version or server time.");
            }
        }
    }
    Read read() throws IOException, InterruptedException;
    Read compareAndSet(Read expected, CloudControl replacement) throws IOException, InterruptedException;

    /** The provider definitely rejected this write without committing it. */
    final class Conflict extends IOException {
        public Conflict() { super("The cloud world changed; read its current state before retrying."); }
    }
}
