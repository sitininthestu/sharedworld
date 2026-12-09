package link.sharedworld.cloud;

import java.io.*;
import java.util.Base64;

/** Compact, bounded metadata value; no Java serialization and no user-controlled class loading. */
public final class CloudControlCodec {
    public static final String PREFIX = "sharedworld-control-v1:";
    private CloudControlCodec() {}

    public static String encode(CloudControl value) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeInt(value.format()); out.writeUTF(value.worldId()); out.writeUTF(value.revision());
            out.writeLong(value.epoch()); out.writeUTF(value.compatibilityHash());
            out.writeBoolean(value.holder() != null);
            if (value.holder() != null) out.writeUTF(value.holder());
            out.writeLong(value.expiresAtMillis()); out.writeBoolean(value.snapshot() != null);
            if (value.snapshot() != null) {
                out.writeUTF(value.snapshot().fileId()); out.writeUTF(value.snapshot().sha256()); out.writeLong(value.snapshot().bytes());
            }
        }
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray());
    }

    public static CloudControl decode(String encoded) throws IOException {
        if (encoded == null || encoded.length() > 2048 || !encoded.startsWith(PREFIX)) throw new IOException("Invalid cloud control metadata.");
        try (var in = new DataInputStream(new ByteArrayInputStream(Base64.getUrlDecoder().decode(encoded.substring(PREFIX.length()))))) {
            int format = in.readInt(); String world = in.readUTF(); String revision = in.readUTF();
            long epoch = in.readLong(); String compatibility = in.readUTF();
            String holder = in.readBoolean() ? in.readUTF() : null;
            long expires = in.readLong();
            CloudControl.Snapshot snapshot = in.readBoolean() ? new CloudControl.Snapshot(in.readUTF(), in.readUTF(), in.readLong()) : null;
            if (in.read() != -1) throw new IOException("Trailing cloud control data.");
            CloudControl result = new CloudControl(format, world, revision, epoch, compatibility, holder, expires, snapshot);
            if (!encoded.equals(encode(result))) throw new IOException("Noncanonical cloud control data.");
            return result;
        } catch (IllegalArgumentException | ArithmeticException error) {
            throw new IOException("Invalid cloud control data.", error);
        }
    }
}
