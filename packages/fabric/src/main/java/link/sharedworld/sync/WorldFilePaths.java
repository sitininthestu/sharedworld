package link.sharedworld.sync;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.text.Normalizer;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Portable, world-relative wire paths. Remote names never grant filesystem authority. */
final class WorldFilePaths {
    private static final Pattern WINDOWS_DEVICE = Pattern.compile(
            "(?i)(?:con|prn|aux|nul|conin\\$|conout\\$|com[1-9¹²³]|lpt[1-9¹²³])(?:\\..*)?");

    private WorldFilePaths() {
    }

    static void validate(String relativePath) throws IOException {
        if (relativePath == null || relativePath.isEmpty() || relativePath.length() > 32_767) {
            throw unsafePath();
        }
        for (String segment : relativePath.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")
                    || segment.endsWith(".") || segment.endsWith(" ")
                    || WINDOWS_DEVICE.matcher(segment).matches()
                    || WINDOWS_DEVICE.matcher(segment.split("\\.", 2)[0].stripTrailing()).matches()) {
                throw unsafePath();
            }
            for (int i = 0; i < segment.length(); i++) {
                char c = segment.charAt(i);
                if (Character.isISOControl(c) || "\\:<>\"|?*".indexOf(c) >= 0) {
                    throw unsafePath();
                }
                if (Character.isHighSurrogate(c)) {
                    if (++i >= segment.length() || !Character.isLowSurrogate(segment.charAt(i))) {
                        throw unsafePath();
                    }
                } else if (Character.isLowSurrogate(c)) {
                    throw unsafePath();
                }
            }
        }
    }

    /** Reject aliases and file/directory conflicts before the first extraction write. */
    static void validateDistinct(List<String> paths) throws IOException {
        Set<String> names = new HashSet<>();
        var spellings = new HashMap<String, String>();
        for (String relativePath : paths) {
            validate(relativePath);
            if (!names.add(canonicalName(relativePath))) {
                throw new IOException("SharedWorld file paths collide.");
            }
            // Aliased parent directories also break exact retained-path matching on
            // case-insensitive filesystems, even when their leaf filenames differ.
            for (int end = relativePath.indexOf('/'); ; end = relativePath.indexOf('/', end + 1)) {
                String prefix = end < 0 ? relativePath : relativePath.substring(0, end);
                String previous = spellings.putIfAbsent(canonicalName(prefix), prefix);
                if (previous != null && !previous.equals(prefix)) {
                    throw new IOException("SharedWorld directory path spellings collide.");
                }
                if (end < 0) {
                    break;
                }
            }
        }
        for (String name : names) {
            for (int slash = name.indexOf('/'); slash >= 0; slash = name.indexOf('/', slash + 1)) {
                if (names.contains(name.substring(0, slash))) {
                    throw new IOException("SharedWorld file paths conflict with a directory.");
                }
            }
        }
    }

    private static String canonicalName(String name) {
        return Normalizer.normalize(name, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    /**
     * Checks existing components without following links. The caller owns the directory
     * and must keep other local processes from replacing components during IO.
     */
    static Path resolve(Path directory, String relativePath) throws IOException {
        validate(relativePath);
        Path root = directory.toAbsolutePath().normalize();
        Path target = root.resolve(relativePath).normalize();
        if (target.equals(root) || !target.startsWith(root)) {
            throw unsafePath();
        }
        rejectLink(root);
        Path cursor = root;
        for (Path segment : root.relativize(target)) {
            cursor = cursor.resolve(segment);
            rejectLink(cursor);
        }
        return target;
    }

    private static void rejectLink(Path path) throws IOException {
        try {
            BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            // isOther also covers reparse points that are not ordinary symbolic links.
            if (attributes.isSymbolicLink() || attributes.isOther()) {
                throw new IOException("SharedWorld file path crosses a filesystem link or special file.");
            }
        } catch (NoSuchFileException missing) {
            // A not-yet-created child is safe to resolve, provided its existing parents passed.
        }
    }

    private static IOException unsafePath() {
        return new IOException("SharedWorld file path is not a portable world-relative path.");
    }
}
