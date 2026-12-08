package link.sharedworld.compat;

import link.sharedworld.sync.LocalWorldHasher;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Config bytes stay local. v1 conservatively includes every non-SharedWorld config file. */
public final class ConfigFingerprints {
    // These files are machine-specific state and can contain bearer tokens.
    private static final Set<String> LOCAL_STATE = Set.of(
            "sharedworld-client.json", "sharedworld-sessions.json", "sharedworld-worlds.json",
            "sharedworld-recovery.json", "sharedworld-host-recovery.json", "sharedworld-release.json");
    private static final long MAX_FILE_BYTES = 16L * 1024 * 1024;
    private static final long MAX_TOTAL_BYTES = 64L * 1024 * 1024;

    private ConfigFingerprints() {
    }

    public static Map<String, String> capture(Path directory) throws IOException {
        Path root = directory.toAbsolutePath().normalize();
        try {
            var attributes = Files.readAttributes(root, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            checkOrdinary(attributes);
            if (!attributes.isDirectory()) throw new IOException("The mod config path is not a directory.");
        } catch (NoSuchFileException missing) {
            return Map.of();
        }
        var hashes = new TreeMap<String, String>();
        long total = 0;
        // walk never follows links. Reject them rather than hashing data outside config/.
        try (var stream = Files.walk(root)) {
            var iterator = stream.iterator();
            while (iterator.hasNext()) {
                Path file = iterator.next();
                if (file.equals(root)) continue;
                String relative = root.relativize(file).toString().replace('\\', '/');
                // Exact root names only; arbitrary similarly-named mod configs still count.
                String localName = relative.toLowerCase(java.util.Locale.ROOT);
                // AtomicJsonFile writes these sibling temps; they can contain tokens
                // and must never become part of a world's permanent baseline.
                if (localName.endsWith(".tmp")) localName = localName.substring(0, localName.length() - 4);
                if (LOCAL_STATE.contains(localName)) continue;
                var before = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                checkOrdinary(before);
                if (before.isDirectory()) continue;
                if (!before.isRegularFile() || !CompatibilityProfile.validConfigPath(relative)
                        || before.size() > MAX_FILE_BYTES || before.size() > MAX_TOTAL_BYTES - total
                        || hashes.size() >= 4096) {
                    throw new IOException("A mod config cannot be fingerprinted safely: " + relative);
                }
                total += before.size();
                String hash = hashBounded(file, before.size());
                var after = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                checkOrdinary(after);
                if (!after.isRegularFile() || before.size() != after.size()
                        || !before.lastModifiedTime().equals(after.lastModifiedTime())
                        || !java.util.Objects.equals(before.fileKey(), after.fileKey())) {
                    throw new IOException("A mod config changed while being checked. Try again.");
                }
                hashes.put(relative, hash);
            }
        } catch (java.io.UncheckedIOException failure) {
            throw failure.getCause();
        }
        return java.util.Collections.unmodifiableMap(hashes);
    }

    private static String hashBounded(Path file, long expected) throws IOException {
        var digest = LocalWorldHasher.newSha256();
        long readTotal = 0;
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                if (read > expected - readTotal) {
                    throw new IOException("A mod config grew while being checked. Try again.");
                }
                digest.update(buffer, 0, read);
                readTotal += read;
            }
        }
        if (readTotal != expected) throw new IOException("A mod config changed while being checked. Try again.");
        return java.util.HexFormat.of().formatHex(digest.digest());
    }

    private static void checkOrdinary(BasicFileAttributes attributes) throws IOException {
        if (attributes.isSymbolicLink() || attributes.isOther()) {
            throw new IOException("Mod config fingerprints cannot include filesystem links or special files.");
        }
    }
}
