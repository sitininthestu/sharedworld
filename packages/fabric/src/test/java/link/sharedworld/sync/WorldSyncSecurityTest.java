package link.sharedworld.sync;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

final class WorldSyncSecurityTest {
    @TempDir
    Path tempDir;

    @Test
    void rejectsUnsafePacksAndDownloadPlans() throws Exception {
        WorldSyncSecurityChecks.run(this.tempDir);
    }
}
