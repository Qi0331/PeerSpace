package com.peerspace.transfer;

import com.peerspace.contract.ContractRules;
import com.peerspace.contract.Contracts.Entry;
import com.peerspace.contract.Contracts.EntryKind;
import com.peerspace.contract.Contracts.Manifest;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import static com.peerspace.contract.Contracts.*;

/** Filesystem checks shared by the sender and receiver. */
final class TransferFiles {
    private TransferFiles() {}

    static Manifest scan(UUID sourceId, Path source) throws IOException {
        for (int attempt = 0; attempt < 3; attempt++) {
            ScanResult result = scanOnce(sourceId, source);
            try { Thread.sleep(30); }
            catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IOException("Source scan interrupted", ex);
            }
            if (stillSame(source.toAbsolutePath().normalize(), result)) return result.manifest();
        }
        throw new IOException("Source changed while scanning");
    }

    private record ScanResult(Manifest manifest, long rootModifiedAt) {}

    private static ScanResult scanOnce(UUID sourceId, Path source) throws IOException {
        if (sourceId == null || source == null) throw new IllegalArgumentException("source");
        Path root = source.toAbsolutePath().normalize();
        rejectLink(root);
        if (!Files.isReadable(root) || (!Files.isRegularFile(root) && !Files.isDirectory(root)))
            throw new IOException("Source is missing or unreadable: " + root);
        String rootName = root.getFileName().toString();
        ContractRules.requireRelativePath(rootName);
        if (rootName.contains("/")) throw new IllegalArgumentException("root name");
        boolean directory = Files.isDirectory(root);
        long rootModifiedAt = Files.getLastModifiedTime(root, LinkOption.NOFOLLOW_LINKS).toMillis();
        List<Entry> entries = new ArrayList<>();
        if (directory) {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                    rejectLink(dir);
                    if (!dir.equals(root)) {
                        String relative = wirePath(root.relativize(dir));
                        entries.add(new Entry(relative, EntryKind.DIRECTORY, 0,
                            attrs.lastModifiedTime().toMillis(), null, List.of()));
                        limit(entries.size());
                    }
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    rejectLink(file);
                    if (!attrs.isRegularFile()) throw new IOException("Unsupported source entry: " + file);
                    entries.add(hashEntry(file, wirePath(root.relativize(file))));
                    limit(entries.size());
                    return FileVisitResult.CONTINUE;
                }
            });
        } else {
            entries.add(hashEntry(root, rootName));
        }
        entries.sort(Comparator.comparing(Entry::path));
        Manifest draft = new Manifest(sourceId, rootName, directory, "", List.copyOf(entries));
        Manifest result = new Manifest(sourceId, rootName, directory,
            ContractRules.revision(draft), draft.entries());
        validate(result);
        return new ScanResult(result, rootModifiedAt);
    }

    private static boolean stillSame(Path root, ScanResult result) throws IOException {
        rejectLink(root);
        if (Files.getLastModifiedTime(root, LinkOption.NOFOLLOW_LINKS).toMillis()
            != result.rootModifiedAt()) return false;
        for (Entry entry : result.manifest().entries()) {
            Path path = result.manifest().directory()
                ? resolve(root, entry.path()) : root;
            if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return false;
            if (entry.kind() == EntryKind.DIRECTORY) {
                if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) return false;
            } else if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                || Files.size(path) != entry.size()) return false;
            if (Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toMillis()
                != entry.modifiedAt()) return false;
        }
        return true;
    }

    private static Entry hashEntry(Path file, String path) throws IOException {
        ContractRules.requireRelativePath(path);
        BasicFileAttributes before = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!before.isRegularFile() || before.size() < 0 || before.size() > MAX_FILE_BYTES)
            throw new IOException("Source file exceeds limit or is not regular: " + file);
        MessageDigest whole = digest();
        List<String> blocks = new ArrayList<>();
        byte[] buffer = new byte[BLOCK_BYTES];
        long count = 0;
        try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            int read;
            while ((read = in.readNBytes(buffer, 0, buffer.length)) > 0) {
                count += read;
                if (count > MAX_FILE_BYTES) throw new IOException("Source file exceeds limit: " + file);
                whole.update(buffer, 0, read);
                MessageDigest block = digest();
                block.update(buffer, 0, read);
                blocks.add(HexFormat.of().formatHex(block.digest()));
            }
        }
        BasicFileAttributes after = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!after.isRegularFile() || before.size() != count || after.size() != count
            || !before.lastModifiedTime().equals(after.lastModifiedTime())
            || !Objects.equals(before.fileKey(), after.fileKey()))
            throw new IOException("Source changed while scanning: " + file);
        return new Entry(path, EntryKind.FILE, count, after.lastModifiedTime().toMillis(),
            HexFormat.of().formatHex(whole.digest()), List.copyOf(blocks));
    }

    static void validate(Manifest manifest) {
        if (manifest == null || manifest.sourceId() == null || manifest.entries() == null
            || manifest.rootName() == null || manifest.revision() == null) throw new IllegalArgumentException("manifest");
        ContractRules.requireRelativePath(manifest.rootName());
        if (manifest.rootName().contains("/") || manifest.entries().size() > MAX_ENTRIES)
            throw new IllegalArgumentException("manifest root/size");
        Map<String, EntryKind> paths = new HashMap<>();
        Set<String> folded = new HashSet<>();
        for (Entry e : manifest.entries()) {
            if (e == null || e.path() == null || e.kind() == null) throw new IllegalArgumentException("entry");
            ContractRules.requireRelativePath(e.path());
            if (paths.putIfAbsent(e.path(), e.kind()) != null
                || !folded.add(e.path().toLowerCase(Locale.ROOT))) throw new IllegalArgumentException("duplicate path");
            if (e.kind() == EntryKind.DIRECTORY) {
                if (e.size() != 0 || e.sha256() != null || e.blockHashes() == null
                    || !e.blockHashes().isEmpty()) throw new IllegalArgumentException("directory entry");
            } else {
                if (e.size() < 0 || e.size() > MAX_FILE_BYTES || !ContractRules.isSha256(e.sha256())
                    || e.blockHashes() == null || e.blockHashes().size() != ContractRules.blockCount(e.size())
                    || e.blockHashes().stream().anyMatch(h -> !ContractRules.isSha256(h)))
                    throw new IllegalArgumentException("file entry");
            }
        }
        if (!manifest.directory()) {
            if (manifest.entries().size() != 1 || manifest.entries().getFirst().kind() != EntryKind.FILE
                || !manifest.entries().getFirst().path().equals(manifest.rootName()))
                throw new IllegalArgumentException("single file manifest");
        } else {
            for (String path : paths.keySet()) {
                int slash = path.lastIndexOf('/');
                if (slash > 0 && paths.get(path.substring(0, slash)) != EntryKind.DIRECTORY)
                    throw new IllegalArgumentException("missing parent directory");
            }
        }
        if (!ContractRules.isSha256(manifest.revision())
            || !manifest.revision().equals(ContractRules.revision(manifest)))
            throw new IllegalArgumentException("manifest revision");
    }

    static Path resolve(Path root, String relative) throws IOException {
        Path base = root.toAbsolutePath().normalize();
        Path target = ContractRules.resolveInside(base, relative);
        Path cursor = base;
        rejectLink(cursor);
        for (Path part : base.relativize(target)) {
            cursor = cursor.resolve(part);
            if (Files.exists(cursor, LinkOption.NOFOLLOW_LINKS)) rejectLink(cursor);
        }
        Path existing = target;
        while (existing != null && !Files.exists(existing, LinkOption.NOFOLLOW_LINKS))
            existing = existing.getParent();
        if (existing != null) {
            // toRealPath also expands 8.3 short names (e.g. RUNNER~1) and normalizes case,
            // so equality with the lexical path is not a valid redirect check. rejectLink
            // above already rejects symlinks/reparse points component by component; here we
            // only require the real path to stay inside the real root.
            Path real = existing.toRealPath(LinkOption.NOFOLLOW_LINKS);
            Path baseReal = base.toRealPath(LinkOption.NOFOLLOW_LINKS);
            if (!real.startsWith(baseReal)) throw new IOException("Reparsed path: " + existing);
        }
        return target;
    }

    static void rejectLink(Path path) throws IOException {
        for (Path cursor = path.toAbsolutePath().normalize(); cursor != null; cursor = cursor.getParent()) {
            if (Files.isSymbolicLink(cursor)) throw new IOException("Symbolic link is not allowed: " + cursor);
            if (Files.exists(cursor, LinkOption.NOFOLLOW_LINKS)) {
                try {
                    Object reparse = Files.getAttribute(cursor, "dos:reparsePoint", LinkOption.NOFOLLOW_LINKS);
                    if (Boolean.TRUE.equals(reparse))
                        throw new IOException("Reparse point is not allowed: " + cursor);
                } catch (UnsupportedOperationException | IllegalArgumentException ignored) {
                    // The no-follow and real-path checks still apply on other filesystems.
                }
            }
        }
    }

    static String wirePath(Path relative) {
        StringBuilder result = new StringBuilder();
        for (Path part : relative) {
            if (result.length() > 0) result.append('/');
            result.append(part);
        }
        return result.toString();
    }

    static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    static String sha256(Path file) throws IOException {
        MessageDigest digest = digest();
        byte[] buffer = new byte[BLOCK_BYTES];
        try (InputStream in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            int read;
            while ((read = in.read(buffer)) != -1) digest.update(buffer, 0, read);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static void limit(int count) throws IOException {
        if (count > MAX_ENTRIES) throw new IOException("Manifest has too many entries");
    }
}
