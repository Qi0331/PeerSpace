package com.peerspace.app;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/** Checks an explicitly configured native-library directory before JDBC loads. */
public final class SqliteEnvironment {
    private SqliteEnvironment() {}
    public static Optional<Path> configuredDirectory() throws IOException {
        return validate(System.getProperty("org.sqlite.tmpdir"));
    }
    static Optional<Path> validate(String configured) throws IOException {
        if (configured == null) return Optional.empty();
        if (configured.isBlank()) throw new IOException("org.sqlite.tmpdir is empty");
        Path path;
        try { path = Path.of(configured); }
        catch (RuntimeException e) { throw new IOException("Invalid org.sqlite.tmpdir", e); }
        if (!path.isAbsolute()) throw new IOException("org.sqlite.tmpdir must be absolute");
        Files.createDirectories(path);
        if (!Files.isDirectory(path) || !Files.isWritable(path)) throw new IOException("org.sqlite.tmpdir is not a writable directory");
        return Optional.of(path.toRealPath());
    }
}
