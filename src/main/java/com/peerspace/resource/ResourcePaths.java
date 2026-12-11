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
        if (!path.toRealPath().equals(path)) throw new IOException("资源路径发生重定向");
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("请选择普通文件或文件夹");
        return path;
    }
}
