package link.sharedworld.compat;

import link.sharedworld.platform.SharedWorldPlatform;

import java.io.IOException;

/** Only this adapter touches the loader and Minecraft; the contract and hashing are headless. */
public final class LocalCompatibility {
    private LocalCompatibility() {
    }

    public static CompatibilityProfile capture() throws IOException {
        try {
            var platform = SharedWorldPlatform.get();
            return new CompatibilityProfile(1, link.sharedworld.versioned.ClientCompat.currentMinecraftVersion(),
                    platform.loaderId(), platform.loaderVersion(), platform.compatibilityMods(),
                    ConfigFingerprints.capture(platform.configDir()));
        } catch (IllegalArgumentException | IllegalStateException failure) {
            throw new IOException("Could not verify this modpack: " + failure.getMessage(), failure);
        }
    }
}
