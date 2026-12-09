package link.sharedworld.cloud;

import java.util.UUID;

/** The lease and committed snapshot pointer MUST be one conditional-write unit. */
public record CloudControl(int format, String worldId, String revision, long epoch,
                           String compatibilityHash, String holder, long expiresAtMillis,
                           Snapshot snapshot) {
    public CloudControl {
        if (format != 1 || epoch < 0 || epoch == Long.MAX_VALUE) throw new IllegalArgumentException("Invalid cloud protocol.");
        uuid(worldId); uuid(revision); hash(compatibilityHash);
        if (holder == null ? expiresAtMillis != 0 : expiresAtMillis <= 0 || epoch == 0) {
            throw new IllegalArgumentException("Invalid cloud lease.");
        }
        if (holder != null) uuid(holder);
    }

    public record Snapshot(String fileId, String sha256, long bytes) {
        public Snapshot {
            if (fileId == null || !fileId.matches("[A-Za-z0-9_-]{1,256}") || bytes <= 0) {
                throw new IllegalArgumentException("Invalid cloud snapshot.");
            }
            hash(sha256);
        }
    }

    public static CloudControl idle(String worldId, String compatibilityHash) {
        return new CloudControl(1, worldId, UUID.randomUUID().toString(), 0, compatibilityHash, null, 0, null);
    }

    static void hash(String value) {
        if (value == null || !value.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid SHA-256.");
    }
    static void uuid(String value) {
        if (value == null || !UUID.fromString(value).toString().equals(value)) throw new IllegalArgumentException("Invalid cloud identity.");
    }
}
