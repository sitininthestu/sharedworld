package link.sharedworld.sync;

import link.sharedworld.api.SharedWorldModels.DownloadPackPlanDto;
import link.sharedworld.api.SharedWorldModels.DownloadPlanDto;
import link.sharedworld.api.SharedWorldModels.DownloadPlanEntryDto;
import link.sharedworld.api.SharedWorldModels.DownloadPlanStepDto;
import link.sharedworld.api.SharedWorldModels.PackedManifestFileDto;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** Exercises real production classes with only a JDK; also called by the JUnit suite. */
public final class WorldSyncSecurityChecks {
    private final Path root;
    private int passed;
    private int skipped;
    private int sequence;

    private WorldSyncSecurityChecks(Path root) {
        this.root = root;
    }

    public record Result(int passed, int skipped) {
    }

    public static Result run(Path root) throws Exception {
        Files.createDirectories(root);
        WorldSyncSecurityChecks checks = new WorldSyncSecurityChecks(root);
        checks.roundTrips();
        checks.unsafeNames();
        checks.ambiguousNames();
        checks.malformedMetadata();
        checks.existingFiles();
        checks.downloadPlans();
        checks.filesystemLinks();
        return new Result(checks.passed, checks.skipped);
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("sharedworld-security-");
        try {
            Result result = run(root);
            System.out.println("World sync security: " + result.passed() + " checks passed, " + result.skipped() + " skipped.");
        } finally {
            // Files.walk does not follow links; only this newly-created fixture tree is removed.
            try (var paths = Files.walk(root)) {
                for (Path file : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(file);
                }
            }
        }
    }

    private void roundTrips() throws Exception {
        byte[] body = new byte[]{0, 1, 2, -1, 42};
        PreparedWorldFile nested = prepared("dimensions/example/moon/region/r.-1.0.mca", body);
        PreparedWorldFile unicode = prepared("data/caf\u00e9-\ud83c\udf0d.dat", "hello".getBytes(StandardCharsets.UTF_8));
        Path first = next(".pack");
        Path second = next(".pack");
        var built = SharedWorldPack.buildPack(List.of(unicode, nested), first);
        SharedWorldPack.buildPack(List.of(nested, unicode), second);
        require(Arrays.equals(Files.readAllBytes(first), Files.readAllBytes(second)), "deterministic pack bytes");
        var described = SharedWorldPack.describePack(SharedWorldPack.PACK_ID, List.of(nested, unicode), built.hash());
        require(built.size() == described.size() && Arrays.equals(built.files(), described.files()), "cached descriptor compatibility");
        require(Arrays.equals(SharedWorldPack.describe(first), built.files()), "wire metadata compatibility");
        Path output = next("-extract");
        var hashes = SharedWorldPack.extract(first, output);
        require(Arrays.equals(body, Files.readAllBytes(output.resolve(nested.relativePath()))), "nested binary round trip");
        require(hashes.get(nested.relativePath()).equals(nested.hash()) && hashes.get(unicode.relativePath()).equals(unicode.hash()), "extracted content hashes");

        Path empty = next(".pack");
        SharedWorldPack.buildPack(List.of(), empty);
        require(SharedWorldPack.describe(empty).length == 0 && SharedWorldPack.extract(empty, next("-empty")).isEmpty(), "empty pack");
        Path zero = next(".pack");
        PreparedWorldFile emptyFile = prepared("empty.dat", new byte[0]);
        PreparedWorldFile override = new PreparedWorldFile(null, "level.dat", "legacy-placeholder-hash", 3, 3, "application/octet-stream", false, new byte[]{4, 5, 6});
        SharedWorldPack.buildPack(List.of(emptyFile, override), zero);
        Path zeroOutput = next("-extract");
        SharedWorldPack.extract(zero, zeroOutput);
        require(Files.size(zeroOutput.resolve("empty.dat")) == 0 && Arrays.equals(new byte[]{4, 5, 6}, Files.readAllBytes(zeroOutput.resolve("level.dat"))), "zero-byte and canonical override entries");
    }

    private void unsafeNames() throws Exception {
        List<String> unsafe = List.of(
                "../escape", "", "data/../../escape", "data/../escape", "/absolute", "//server/share",
                "C:/escape", "C:escape", "data\\escape", "\\\\server\\share", "./level.dat", "data//file", "data/",
                "data/./file", "data/file:stream", "NUL", "con.txt", "data/COM1.dat", "LPT9", "COM\u00b9.dat",
                "CONIN$", "con .txt", "file.", "file ", "data/dir./file", "data/file\u0000.dat",
                "data/file\n.dat", "data/file?.dat", "data/file*.dat", "data/file|.dat", "data/<file>", "data/\"file\"",
                "data/\ud800");
        for (String name : unsafe) {
            expectIOException(() -> WorldFilePaths.resolve(this.root, name), "unsafe wire path");
            // A safe first member proves the full header set is validated before any write.
            Path output = next("-extract");
            Path pack = rawPack(List.of(new Entry("a-safe.dat", 1, 4096), new Entry(name, 1, 8192)));
            expectIOException(() -> SharedWorldPack.extract(pack, output), "unsafe pack path");
            require(!Files.exists(output), "unsafe pack must not create extraction output");
        }
    }

    private void ambiguousNames() throws Exception {
        for (List<String> names : List.of(
                List.of("data/file", "data/file"),
                List.of("data/File", "data/file"),
                List.of("data", "data/file"),
                List.of("DATA", "data/file"),
                List.of("data/caf\u00e9", "data/cafe\u0301"),
                List.of("Data/a", "data/b"),
                List.of("caf\u00e9/a", "cafe\u0301/b"))) {
            Path pack = rawPack(List.of(new Entry(names.get(0), 1, 4096), new Entry(names.get(1), 1, 8192)));
            rejectPack(pack, "alias or file/directory collision");
        }
    }

    private void malformedMetadata() throws Exception {
        Path original = rawPack(List.of(new Entry("a", 1, 4096)));
        byte[] valid = Files.readAllBytes(original);
        // Header fields for this fixture: size at 17, MIME length at 25,
        // hash length at 29, and content offset at 33 (both strings empty).
        for (int count : new int[]{-1, Integer.MAX_VALUE, 100_001}) {
            rejectPack(mutatedInt(valid, 8, count), "invalid entry count");
        }
        for (int length : new int[]{-1, Integer.MAX_VALUE, 65_537}) {
            rejectPack(mutatedInt(valid, 12, length), "invalid path length");
        }
        rejectPack(mutatedInt(valid, 25, 4097), "oversized content type");
        rejectPack(mutatedInt(valid, 29, 1025), "oversized hash");
        rejectPack(mutatedLong(valid, 17, -1), "negative entry size");
        rejectPack(mutatedLong(valid, 17, Long.MAX_VALUE), "overflowing entry range");
        for (long offset : new long[]{-1, 0, 40, Long.MAX_VALUE}) {
            rejectPack(mutatedLong(valid, 33, offset), "invalid entry offset");
        }
        byte[] badUtf8 = valid.clone();
        badUtf8[16] = (byte) 0xff;
        rejectPack(writeBytes(badUtf8), "malformed UTF-8");
        for (int length : new int[]{0, 4, 10, 15, 40, 4096}) {
            rejectPack(writeBytes(Arrays.copyOf(valid, length)), "truncated pack");
        }
        rejectPack(mutatedInt(valid, 0, 0), "invalid magic");
        rejectPack(mutatedInt(valid, 4, 2), "unsupported format version");
        rejectPack(rawPack(List.of(new Entry("a", 4, 4096), new Entry("b", 4, 4098))), "overlapping entry bodies");
        rejectPack(rawPack(List.of(new Entry("a", 0, 4096), new Entry("b", 1, 0))), "body inside another header");

        // Each string is individually legal but together they exceed the metadata budget.
        var output = new ByteArrayOutputStream();
        try (var data = new DataOutputStream(output)) {
            data.writeInt(0x5357504b);
            data.writeInt(1);
            data.writeInt(300);
            byte[] longPath = "x".repeat(60_000).getBytes(StandardCharsets.UTF_8);
            for (int i = 0; i < 300; i++) {
                data.writeInt(longPath.length);
                data.write(longPath);
                data.writeLong(0);
                data.writeInt(0);
                data.writeInt(0);
                data.writeLong(0);
            }
        }
        rejectPack(writeBytes(output.toByteArray()), "aggregate metadata budget");
    }

    private void existingFiles() throws Exception {
        Path pack = rawPack(List.of(new Entry("a-new.dat", 1, 4096), new Entry("z-existing.dat", 1, 8192)));
        Path output = Files.createDirectory(next("-extract"));
        Path existing = output.resolve("z-existing.dat");
        Files.writeString(existing, "keep-me");
        expectIOException(() -> SharedWorldPack.extract(pack, output), "existing extraction target");
        require(Files.readString(existing).equals("keep-me") && !Files.exists(output.resolve("a-new.dat")), "existing files preserved before any extraction");
    }

    private void downloadPlans() throws Exception {
        DownloadPlanEntryDto safe = loose("data/a.dat");
        DownloadPackPlanDto pack = bundle("non-region", "level.dat");
        DownloadPlanPaths.validate(plan(new DownloadPlanEntryDto[]{safe}, pack, new DownloadPackPlanDto[]{bundle("region-bundle:region:1:1", "region/r.0.0.mca")}, new String[]{"data/a.dat", "data/retained.dat"}), this.root);
        require(true, "valid mixed download plan");
        for (DownloadPlanDto invalid : List.of(
                plan(new DownloadPlanEntryDto[]{loose("../escape")}, null, null, new String[0]),
                plan(new DownloadPlanEntryDto[]{safe}, bundle("non-region", "../escape"), null, new String[0]),
                plan(new DownloadPlanEntryDto[0], null, new DownloadPackPlanDto[]{bundle("region-bundle:x", "../escape")}, new String[0]),
                plan(new DownloadPlanEntryDto[0], null, null, new String[]{"../escape"}),
                plan(new DownloadPlanEntryDto[]{safe}, bundle("non-region", "data/a.dat"), null, new String[0]),
                plan(new DownloadPlanEntryDto[]{safe}, null, null, new String[]{"data/A.dat"}),
                plan(new DownloadPlanEntryDto[]{loose("data")}, null, null, new String[]{"data/a.dat"}))) {
            Path world = next("-world");
            expectIOException(() -> DownloadPlanPaths.validate(invalid, world), "unsafe or conflicting plan paths");
            require(!Files.exists(world), "plan validation has no filesystem writes");
        }
    }

    private void filesystemLinks() throws Exception {
        Path outside = Files.createDirectory(next("-outside"));
        Files.writeString(outside.resolve("sentinel.dat"), "keep-me");
        Path output = Files.createDirectory(next("-extract"));
        Path link = output.resolve("linked");
        try {
            Files.createSymbolicLink(link, outside);
        } catch (UnsupportedOperationException | FileSystemException unavailable) {
            this.skipped++;
            System.out.println("Skipped symbolic-link fixtures: " + unavailable.getClass().getSimpleName());
            return;
        }
        Path pack = rawPack(List.of(new Entry("linked/sentinel.dat", 1, 4096)));
        expectIOException(() -> SharedWorldPack.extract(pack, output), "symlinked extraction parent");
        expectIOException(() -> WorldFilePaths.resolve(link, "new.dat"), "symlinked extraction root");
        expectIOException(() -> DownloadPlanPaths.validate(plan(new DownloadPlanEntryDto[]{loose("linked/sentinel.dat")}, null, null, new String[0]), output), "symlinked plan target");
        Path directLink = output.resolve("direct.dat");
        Files.createSymbolicLink(directLink, outside.resolve("sentinel.dat"));
        expectIOException(() -> WorldFilePaths.resolve(output, "direct.dat"), "symlinked destination file");
        require(Files.readString(outside.resolve("sentinel.dat")).equals("keep-me"), "symlink target preserved");
    }

    private void rejectPack(Path pack, String description) throws Exception {
        expectIOException(() -> SharedWorldPack.describe(pack), description + " during describe");
        Path output = next("-extract");
        expectIOException(() -> SharedWorldPack.extract(pack, output), description + " during extract");
        require(!Files.exists(output), description + " before output writes");
    }

    private void expectIOException(ThrowingAction action, String description) throws Exception {
        try {
            action.run();
        } catch (IOException expected) {
            this.passed++;
            return;
        }
        throw new AssertionError("Expected IOException: " + description);
    }

    private void require(boolean condition, String description) {
        if (!condition) {
            throw new AssertionError(description);
        }
        this.passed++;
    }

    private Path next(String suffix) {
        return this.root.resolve("fixture-" + (++this.sequence) + suffix);
    }

    private PreparedWorldFile prepared(String name, byte[] body) throws IOException {
        Path file = writeBytes(body);
        return new PreparedWorldFile(file, name, LocalWorldHasher.hashBytes(body), body.length, body.length, "application/octet-stream", false, null);
    }

    private Path writeBytes(byte[] bytes) throws IOException {
        Path file = next(".pack");
        Files.write(file, bytes);
        return file;
    }

    private Path mutatedInt(byte[] original, int offset, int value) throws IOException {
        byte[] bytes = original.clone();
        ByteBuffer.wrap(bytes).putInt(offset, value);
        return writeBytes(bytes);
    }

    private Path mutatedLong(byte[] original, int offset, long value) throws IOException {
        byte[] bytes = original.clone();
        ByteBuffer.wrap(bytes).putLong(offset, value);
        return writeBytes(bytes);
    }

    private Path rawPack(List<Entry> entries) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var data = new DataOutputStream(bytes)) {
            data.writeInt(0x5357504b);
            data.writeInt(1);
            data.writeInt(entries.size());
            for (Entry entry : entries) {
                byte[] path = entry.path().getBytes(StandardCharsets.UTF_8);
                data.writeInt(path.length);
                data.write(path);
                data.writeLong(entry.size());
                data.writeInt(0);
                data.writeInt(0);
                data.writeLong(entry.offset());
            }
        }
        return writeBytes(Arrays.copyOf(bytes.toByteArray(), 16_384));
    }

    private static DownloadPlanEntryDto loose(String name) {
        return new DownloadPlanEntryDto(name, "hash", 1, "application/octet-stream", new DownloadPlanStepDto[0]);
    }

    private static DownloadPackPlanDto bundle(String id, String name) {
        return new DownloadPackPlanDto(id, "hash", 1, new PackedManifestFileDto[]{new PackedManifestFileDto(name, "hash", 1, "application/octet-stream")}, new DownloadPlanStepDto[0]);
    }

    private static DownloadPlanDto plan(DownloadPlanEntryDto[] files, DownloadPackPlanDto pack, DownloadPackPlanDto[] bundles, String[] retained) {
        return new DownloadPlanDto("world-test", "snapshot-test", files, pack, bundles, retained, null);
    }

    private record Entry(String path, long size, long offset) {
    }

    @FunctionalInterface
    private interface ThrowingAction {
        void run() throws Exception;
    }
}
