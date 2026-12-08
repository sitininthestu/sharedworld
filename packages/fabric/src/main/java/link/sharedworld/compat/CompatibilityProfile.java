package link.sharedworld.compat;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Immutable v1 contract. Unknown mods are required; no version ranges or guesses. */
public record CompatibilityProfile(int format, String minecraftVersion, String loader, String loaderVersion,
                                   Map<String, String> mods, Map<String, String> configHashes) {
    public CompatibilityProfile {
        if (format != 1 || loader == null || !Set.of("fabric", "forge", "neoforge").contains(loader)) {
            throw new IllegalArgumentException("Unsupported SharedWorld compatibility profile.");
        }
        requireText(minecraftVersion);
        requireText(loaderVersion);
        mods = copy(mods, false);
        configHashes = copy(configHashes, true);
        int bytes = minecraftVersion.length() + loader.length() + loaderVersion.length();
        for (var group : java.util.List.of(mods, configHashes)) {
            for (var entry : group.entrySet()) {
                bytes += entry.getKey().getBytes(java.nio.charset.StandardCharsets.UTF_8).length + entry.getValue().length();
            }
        }
        if (bytes > 262_144) {
            throw new IllegalArgumentException("SharedWorld compatibility profile is too large.");
        }
    }

    private static Map<String, String> copy(Map<String, String> input, boolean hashes) {
        if (input == null || input.size() > 4096) {
            throw new IllegalArgumentException("SharedWorld compatibility inventory is missing or too large.");
        }
        var result = new TreeMap<String, String>();
        for (var entry : input.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (hashes) {
                if (!validConfigPath(key) || value == null || !value.matches("[0-9a-f]{64}")) {
                    throw new IllegalArgumentException("Invalid SharedWorld config fingerprint.");
                }
            } else {
                if (key == null || !key.matches("[a-z0-9_.-]{1,128}")) {
                    throw new IllegalArgumentException("Invalid SharedWorld mod id.");
                }
                requireText(value);
            }
            result.put(key, value);
        }
        return java.util.Collections.unmodifiableMap(result);
    }

    public static boolean validConfigPath(String path) {
        if (path == null || path.isEmpty() || path.length() > 512 || path.contains("\\") || path.contains(":")) {
            return false;
        }
        for (String part : path.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) {
                return false;
            }
            for (int i = 0; i < part.length(); i++) {
                char c = part.charAt(i);
                // ASCII names make the cross-language contract and filesystem spellings exact.
                if (c < 32 || c > 126 || "<>\"|?*".indexOf(c) >= 0) {
                    return false;
                }
            }
        }
        return true;
    }

    private static void requireText(String value) {
        if (value == null || value.isBlank() || value.length() > 128
                || value.chars().anyMatch(c -> c < 32 || c > 126)) {
            throw new IllegalArgumentException("SharedWorld version metadata is missing or invalid.");
        }
    }
}
