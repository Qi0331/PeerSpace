package com.peerspace.app;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.atomic.AtomicBoolean;

/** Holds the data directory lock for the lifetime of one application instance. */
public final class DataDirectory implements AutoCloseable {
    private final Path path;
    private final FileChannel channel;
    private final FileLock lock;
    private final AtomicBoolean closed = new AtomicBoolean();

    private DataDirectory(Path path, FileChannel channel, FileLock lock) {
        this.path = path; this.channel = channel; this.lock = lock;
    }

    public static DataDirectory open(Path path) throws IOException {
        if (path == null || !path.isAbsolute()) throw new IllegalArgumentException("Data directory must be absolute");
        Files.createDirectories(path);
        Path real = path.toRealPath();
        FileChannel channel = FileChannel.open(real.resolve(".peerspace.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            FileLock lock = channel.tryLock();
            if (lock == null) throw new IOException("Data directory is already in use: " + real);
            return new DataDirectory(real, channel, lock);
        } catch (OverlappingFileLockException e) {
            channel.close();
            throw new IOException("Data directory is already in use: " + real, e);
        } catch (IOException | RuntimeException e) {
            try { channel.close(); } catch (IOException closeError) { e.addSuppressed(closeError); }
            throw e;
        }
    }
    public Path path() { return path; }
    @Override public void close() throws IOException {
        if (closed.compareAndSet(false, true)) {
            try { lock.release(); } finally { channel.close(); }
        }
    }
}
