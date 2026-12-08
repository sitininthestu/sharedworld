package link.sharedworld.compat;

import link.sharedworld.sync.LocalWorldHasher;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** Runs with a JDK alone and through JUnit; tests the production profile and file reader. */
public final class CompatibilityChecks {
    private CompatibilityChecks() {}
    private static CompatibilityProfile profile(Map<String, String> mods, Map<String, String> configs) {
        return new CompatibilityProfile(1, "1.21.11", "fabric", "0.18.2", mods, configs);
    }
    public static int run(Path root) throws Exception {
        int passed = 0;
        Map<String, String> mods = new java.util.HashMap<>(Map.of("example", "1.0"));
        var first = profile(mods, Map.of("example.toml", "a".repeat(64)));
        mods.put("injected", "2.0");
        check(first.mods().size() == 1, "defensive inventory copy"); passed++;
        check(first.equals(profile(Map.of("example", "1.0"), Map.of("example.toml", "a".repeat(64)))), "exact profile equality"); passed++;
        check(!first.equals(profile(Map.of("example", "2.0"), first.configHashes())), "changed mod version"); passed++;
        check(!first.equals(profile(Map.of("example", "1.0", "extra", "1"), first.configHashes())), "extra mod"); passed++;
        check(!first.equals(profile(Map.of(), first.configHashes())), "missing mod"); passed++;
        check(!first.equals(profile(first.mods(), Map.of())), "missing config"); passed++;
        check(!first.equals(profile(first.mods(), Map.of("example.toml", "b".repeat(64)))), "changed config"); passed++;
        for (String loader : new String[]{"forge", "neoforge"}) {
            check(!first.equals(new CompatibilityProfile(1, "1.21.11", loader, "0.18.2", first.mods(), first.configHashes())), "changed loader"); passed++;
        }
        check(!first.equals(new CompatibilityProfile(1, "1.21.10", "fabric", "0.18.2", first.mods(), first.configHashes())), "changed Minecraft"); passed++;
        check(!first.equals(new CompatibilityProfile(1, "1.21.11", "fabric", "0.18.3", first.mods(), first.configHashes())), "changed loader version"); passed++;
        for (String invalid : new String[]{"", " ", "version\n", "x".repeat(129), "\u2603"}) {
            reject(() -> new CompatibilityProfile(1, invalid, "fabric", "0.18.2", Map.of(), Map.of())); passed++;
            reject(() -> profile(Map.of("example", invalid), Map.of())); passed++;
        }
        for (String invalid : new String[]{"", "../escape", "/absolute", "a//b", "a/../b", "a\\b", "C:file", "data\n", "\u2603.toml"}) {
            reject(() -> profile(Map.of(), Map.of(invalid, "a".repeat(64)))); passed++;
        }
        reject(() -> new CompatibilityProfile(0, "1.21.11", "fabric", "0.18.2", Map.of(), Map.of())); passed++;
        reject(() -> new CompatibilityProfile(1, "1.21.11", null, "0.18.2", Map.of(), Map.of())); passed++;
        reject(() -> new CompatibilityProfile(1, "1.21.11", "unknown", "0.18.2", Map.of(), Map.of())); passed++;
        reject(() -> profile(null, Map.of())); passed++;
        reject(() -> profile(Map.of(), null)); passed++;
        reject(() -> profile(Map.of("Bad ID", "1"), Map.of())); passed++;
        for (String hash : new String[]{"", "a".repeat(63), "A".repeat(64), "x".repeat(64)}) {
            reject(() -> profile(Map.of(), Map.of("example.toml", hash))); passed++;
        }
        var tooMany = new java.util.HashMap<String, String>();
        for (int i = 0; i < 4097; i++) tooMany.put("mod" + i, "1");
        reject(() -> profile(tooMany, Map.of())); passed++;
        var tooLarge = new java.util.HashMap<String, String>();
        for (int i = 0; i < 4096; i++) tooLarge.put("mod" + i, "v".repeat(128));
        reject(() -> profile(tooLarge, Map.of())); passed++;

        Files.createDirectories(root);
        Path config = root.resolve("config");
        check(ConfigFingerprints.capture(config).isEmpty(), "absent config directory"); passed++;
        Files.createDirectories(config.resolve("nested"));
        Files.writeString(config.resolve("example.toml"), "value=1");
        Files.writeString(config.resolve("nested/settings.json"), "{}");
        Files.writeString(config.resolve("sharedworld-sessions.json"), "private-token");
        Files.writeString(config.resolve("sharedworld-client.json"), "personal-preference");
        Files.writeString(config.resolve("SHAREDWORLD-SESSIONS.JSON"), "private-token-case-alias");
        Files.writeString(config.resolve("sharedworld-example.toml"), "still-required");
        var hashes = ConfigFingerprints.capture(config);
        check(hashes.size() == 3, "exclude only exact root SharedWorld state paths"); passed++;
        check(hashes.get("example.toml").equals(LocalWorldHasher.hashBytes("value=1".getBytes(java.nio.charset.StandardCharsets.UTF_8))), "SHA-256 fingerprint"); passed++;
        Files.writeString(config.resolve("sharedworld-sessions.json.tmp"), "token-during-atomic-save");
        check(ConfigFingerprints.capture(config).equals(hashes), "atomic state-file temps never pin personal tokens"); passed++;
        Files.writeString(config.resolve("sharedworld-sessions.json"), "different-private-token");
        check(ConfigFingerprints.capture(config).equals(hashes), "tokens never affect compatibility"); passed++;
        Files.writeString(config.resolve("example.toml"), "value=2");
        check(!ConfigFingerprints.capture(config).equals(hashes), "changed bytes detected"); passed++;
        Files.writeString(config.resolve("nested/sharedworld-client.json"), "a real nested mod config");
        check(ConfigFingerprints.capture(config).containsKey("nested/sharedworld-client.json"), "nested names cannot hide required config"); passed++;
        Path notDirectory = root.resolve("ordinary-file");
        Files.writeString(notDirectory, "x");
        try { ConfigFingerprints.capture(notDirectory); throw new AssertionError("non-directory config root accepted"); }
        catch (java.io.IOException expected) { passed++; }
        return passed;
    }
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("sharedworld-compatibility-");
        try { System.out.println("Compatibility: " + run(root) + " checks passed."); }
        finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    private static void reject(Runnable action) {
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Invalid profile accepted");
    }
}
