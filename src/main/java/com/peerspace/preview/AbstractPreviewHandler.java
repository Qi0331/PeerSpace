package com.peerspace.preview;

import com.peerspace.contract.Contracts.*;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Locale;

/** Shared metadata and conservative decode-failure fallback for preview handlers. */
abstract class AbstractPreviewHandler {
    final PreviewData preview(Path file) throws IOException {
        BasicFileAttributes before = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!before.isRegularFile()) throw new IOException("预览目标不是普通文件");
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String type = dot < 0 ? "file" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        PreviewMeta meta = new PreviewMeta(name, type, before.size(), before.lastModifiedTime().toMillis(),
                PreviewKind.METADATA_ONLY, false);
        PreviewData data;
        try {
            data = decode(file, meta);
        } catch (IOException invalidContent) {
            // Unsupported/corrupt contents retain file information, per the preview contract.
            data = new PreviewData(meta, new byte[0]);
        }
        BasicFileAttributes after = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!after.isRegularFile() || before.size() != after.size()
                || !before.lastModifiedTime().equals(after.lastModifiedTime())
                || !java.util.Objects.equals(before.fileKey(), after.fileKey()))
            throw new IOException("预览期间文件发生变化，请重试");
        return data;
    }

    abstract PreviewData decode(Path file, PreviewMeta meta) throws IOException;

    static PreviewData content(PreviewMeta meta, PreviewKind kind, byte[] bytes, boolean truncated) {
        return new PreviewData(new PreviewMeta(meta.name(), meta.type(), meta.size(), meta.modifiedAt(), kind, truncated), bytes);
    }
}
