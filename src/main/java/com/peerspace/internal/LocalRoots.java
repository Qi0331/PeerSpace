package com.peerspace.internal;

import com.peerspace.contract.Contracts.Codec;
import com.peerspace.contract.Contracts.StateStore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/** Read-only projections of the two local path fields. No wire or schema changes.
 * Both factories share the same StateStore. Hold its monitor through registration
 * so two simultaneous requests cannot both observe an unclaimed directory. */
public final class LocalRoots {
    private LocalRoots() {}
    private record SubscriptionPath(String localRoot) {}
    private record PublishedPath(String path) {}

    public static void check(StateStore store, Codec codec, Path candidate, boolean subscribing)
            throws IOException {
        if (!Thread.holdsLock(store)) throw new IllegalStateException("Root registration needs store lock");
        Path root = canonical(candidate);
        for (var entry : store.list("sync.subscriptions")) {
            rejectOverlap(root, codec.decode(entry.json(), SubscriptionPath.class).localRoot());
        }
        if (subscribing) {
            for (var entry : store.list("share.resources")) {
                rejectOverlap(root, codec.decode(entry.json(), PublishedPath.class).path());
            }
        }
    }

    private static void rejectOverlap(Path root, String existing) throws IOException {
        Path other = canonical(Path.of(existing));
        if (root.startsWith(other) || other.startsWith(root)) {
            throw new IllegalArgumentException("订阅目录不能与其他订阅目录或本机发布路径重叠");
        }
    }

    // A new subscription may target a directory that does not exist yet.
    private static Path canonical(Path path) throws IOException {
        Path absolute = path.toAbsolutePath().normalize();
        Path parent = absolute;
        while (parent != null && Files.notExists(parent, LinkOption.NOFOLLOW_LINKS)) {
            parent = parent.getParent();
        }
        if (parent == null) throw new IOException("无法识别目录所在磁盘");
        return parent.toRealPath().resolve(parent.relativize(absolute)).normalize();
    }
}
