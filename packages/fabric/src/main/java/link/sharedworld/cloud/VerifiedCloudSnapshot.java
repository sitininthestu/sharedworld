package link.sharedworld.cloud;

import java.io.*;
import java.security.*;
import java.util.HexFormat;
import java.util.Objects;

/** Content verification is mandatory before a snapshot may become the committed cloud pointer. */
public final class VerifiedCloudSnapshot {
    private final String worldId;
    private final CloudControl.Snapshot pointer;
    private VerifiedCloudSnapshot(String worldId, CloudControl.Snapshot pointer) { this.worldId = worldId; this.pointer = pointer; }
    public String worldId() { return worldId; }
    public CloudControl.Snapshot pointer() { return pointer; }

    /** Consume and close the uploaded object's stream. The provider must scope it to this world folder. */
    public static VerifiedCloudSnapshot verify(String worldId, CloudControl.Snapshot pointer, InputStream uploadedObject) throws IOException {
        CloudControl.uuid(worldId); Objects.requireNonNull(pointer); Objects.requireNonNull(uploadedObject);
        try (InputStream input = uploadedObject) {
            if (pointer.bytes() > (1L << 40)) throw new IOException("Cloud snapshot exceeds the supported size.");
            MessageDigest digest;
            try { digest = MessageDigest.getInstance("SHA-256"); }
            catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
            byte[] buffer = new byte[65_536]; long total = 0;
            while (true) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Snapshot verification cancelled.");
                int count = input.read(buffer, 0, (int)Math.min(buffer.length, pointer.bytes() - total + 1));
                if (count == -1) break;
                if (count == 0) { int one = input.read(); if (one == -1) break; digest.update((byte)one); total++; }
                else { digest.update(buffer, 0, count); total += count; }
                if (total > pointer.bytes()) throw new IOException("Cloud snapshot is larger than its declared size.");
            }
            if (total != pointer.bytes() || !MessageDigest.isEqual(digest.digest(), HexFormat.of().parseHex(pointer.sha256()))) {
                throw new IOException("Cloud snapshot content did not match its declared hash and size.");
            }
            return new VerifiedCloudSnapshot(worldId, pointer);
        }
    }
}
