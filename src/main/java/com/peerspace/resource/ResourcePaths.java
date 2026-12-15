package com.peerspace.resource;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;

final class ResourcePaths {
    private ResourcePaths() {}
    static Path checked(Path input) throws IOException {
        Path path = input.toAbsolutePath().normalize();
        Path cursor = path.getRoot();
        for (Path part : path) {
            cursor = cursor.resolve(part);
            var attrs = Files.readAttributes(cursor, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (attrs.isSymbolicLink() || attrs.isOther()) throw new IOException("不允许符号链接或目录联接点");
        }
        // toRealPath expands Windows 8.3 short names (RUNNER~1) and normalizes case; comparing it
        // to the lexical path rejected valid resources on CI runners. The per-component no-follow
        // checks above already reject symlinks/junctions, so returning the canonical path is safe.
        Path real = path.toRealPath();
        if (!Files.isRegularFile(real, LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(real, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("请选择普通文件或文件夹");
        return real;
    }
}
