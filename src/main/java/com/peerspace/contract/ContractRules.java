package com.peerspace.contract;

import static com.peerspace.contract.Contracts.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;

/** Pure helpers for common format checks; not a complete filesystem security boundary. */
public final class ContractRules {
    private ContractRules() {}
    /** Metadata gate only; callers still validate image format, stream and thumbnail. */
    public static boolean previewImageAllowed(long bytes, int width, int height) {
        return bytes > 0 && bytes <= MAX_PREVIEW_SOURCE_BYTES
            && width > 0 && height > 0
            && width <= MAX_PREVIEW_SOURCE_EDGE && height <= MAX_PREVIEW_SOURCE_EDGE
            && (long) width * height <= MAX_PREVIEW_SOURCE_PIXELS;
    }
    public static boolean terminal(TransferState state) {
        return switch (state) {
            case COMPLETED, CANCELLED, REJECTED, FAILED, CONFLICT -> true;
            default -> false;
        };
    }
    public static int blockCount(long size) {
        if (size < 0 || size > MAX_FILE_BYTES) throw new IllegalArgumentException("file size");
        return (int)((size + BLOCK_BYTES - 1) / BLOCK_BYTES);
    }
    public static int blockSize(long size, int index) {
        if (index < 0 || index >= blockCount(size)) throw new IllegalArgumentException("block index");
        return (int)Math.min(BLOCK_BYTES, size - (long)index * BLOCK_BYTES);
    }
    public static boolean isSha256(String value) {
        return value != null && value.matches("[0-9a-f]{64}");
    }
    public static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static final Set<String> RESERVED = Set.of("CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9");
    public static void requireRelativePath(String path) {
        if (path == null || path.isEmpty() || path.length() > 1024 || path.indexOf('\\') >= 0)
            throw new IllegalArgumentException("invalid relative path");
        for (String part : path.split("/", -1)) {
            String stem = part.split("\\.", 2)[0].toUpperCase(Locale.ROOT);
            if (part.isEmpty() || part.length() > 255 || part.equals(".") || part.equals("..") ||
                part.endsWith(".") || part.endsWith(" ") || RESERVED.contains(stem) ||
                part.chars().anyMatch(c -> c < 32 || "<>:\"|?*".indexOf(c) >= 0))
                throw new IllegalArgumentException("invalid path segment");
        }
    }
    public static Path resolveInside(Path root, String relative) {
        requireRelativePath(relative);
        Path base = root.toAbsolutePath().normalize();
        Path resolved = base.resolve(relative).normalize();
        if (!resolved.startsWith(base)) throw new IllegalArgumentException("outside root");
        // Reject known symlinks, including root; caller must also check real paths/junctions
        // and revalidate immediately before open/move to mitigate races.
        if (Files.isSymbolicLink(base)) throw new IllegalArgumentException("symlink root");
        Path cursor = base;
        for (Path part : base.relativize(resolved)) {
            cursor = cursor.resolve(part);
            if (Files.exists(cursor, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(cursor))
                throw new IllegalArgumentException("symlink path");
        }
        return resolved;
    }
    /** Canonical revision; input fields must have been validated, entries are sorted here. */
    public static String revision(Manifest manifest) {
        requireRelativePath(manifest.rootName());
        if (manifest.rootName().contains("/")) throw new IllegalArgumentException("rootName");
        StringBuilder out = new StringBuilder().append(manifest.sourceId()).append('\t')
            .append(manifest.rootName()).append('\t').append(manifest.directory()).append('\n');
        manifest.entries().stream().sorted(Comparator.comparing(Entry::path)).forEach(e -> {
            requireRelativePath(e.path());
            out.append(e.kind()).append('\t').append(e.path()).append('\t').append(e.size()).append('\t')
                .append(e.modifiedAt()).append('\t').append(e.sha256() == null ? "-" : e.sha256())
                .append('\t').append(String.join(",", e.blockHashes())).append('\n');
        });
        return sha256(out.toString().getBytes(StandardCharsets.UTF_8));
    }
}
