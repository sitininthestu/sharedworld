package link.sharedworld.sync;

import link.sharedworld.api.SharedWorldModels.DownloadPackPlanDto;
import link.sharedworld.api.SharedWorldModels.DownloadPlanDto;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Validates all plan destinations before downloads or working-copy changes begin. */
final class DownloadPlanPaths {
    private DownloadPlanPaths() {
    }

    static void validate(DownloadPlanDto plan, Path worldDirectory) throws IOException {
        List<String> downloads = new ArrayList<>();
        for (var file : plan.downloads()) {
            downloads.add(file.path());
        }
        addPackPaths(downloads, plan.nonRegionPackDownload());
        if (plan.regionBundleDownloads() != null) {
            for (var bundle : plan.regionBundleDownloads()) {
                addPackPaths(downloads, bundle);
            }
        }
        WorldFilePaths.validateDistinct(downloads);
        // Retained paths may also name downloads; exact repeats are harmless, aliases are not.
        var allPaths = new LinkedHashSet<>(downloads);
        if (plan.retainedPaths() != null) {
            for (String relativePath : plan.retainedPaths()) {
                allPaths.add(relativePath);
            }
        }
        WorldFilePaths.validateDistinct(new ArrayList<>(allPaths));
        for (String relativePath : allPaths) {
            WorldFilePaths.resolve(worldDirectory, relativePath);
        }
    }

    private static void addPackPaths(List<String> paths, DownloadPackPlanDto pack) {
        if (pack != null) {
            for (var file : pack.files()) {
                paths.add(file.path());
            }
        }
    }
}
