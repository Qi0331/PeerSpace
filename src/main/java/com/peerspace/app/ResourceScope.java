package com.peerspace.app;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;

/** Owns successfully initialized resources and closes them in reverse registration order. */
public final class ResourceScope implements AutoCloseable {
    private final Deque<AutoCloseable> resources = new ArrayDeque<>();
    private boolean closed;

    public synchronized <T extends AutoCloseable> T own(T resource) {
        Objects.requireNonNull(resource, "resource");
        if (closed) throw new IllegalStateException("Resource scope is closed");
        resources.push(resource);
        return resource;
    }

    @Override public synchronized void close() throws Exception {
        if (closed) return;
        closed = true;
        Exception failure = null;
        while (!resources.isEmpty()) {
            try { resources.pop().close(); }
            catch (Exception e) {
                if (failure == null) failure = e; else failure.addSuppressed(e);
            }
        }
        if (failure != null) throw failure;
    }
}
