package link.sharedworld.cloud;

import link.sharedworld.compat.CompatibilityProfile;
import java.io.*;
import java.security.*;
import java.util.*;

public final class CompatibilityFingerprint {
    private CompatibilityFingerprint() {}
    public static String of(CompatibilityProfile profile) {
        try {
            var bytes = new ByteArrayOutputStream();
            try (var out = new DataOutputStream(bytes)) {
                out.writeInt(profile.format()); out.writeUTF(profile.minecraftVersion());
                out.writeUTF(profile.loader()); out.writeUTF(profile.loaderVersion());
                for (var map : List.of(profile.mods(), profile.configHashes())) {
                    out.writeInt(map.size());
                    for (var entry : new TreeMap<>(map).entrySet()) { out.writeUTF(entry.getKey()); out.writeUTF(entry.getValue()); }
                }
            }
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
        } catch (IOException | NoSuchAlgorithmException error) { throw new IllegalStateException(error); }
    }
}
