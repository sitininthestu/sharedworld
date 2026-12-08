package link.sharedworld.compat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
final class CompatibilityTest {
    @TempDir Path tempDir;
    @Test void checksProfilesAndLocalFingerprints() throws Exception { CompatibilityChecks.run(tempDir); }
}
