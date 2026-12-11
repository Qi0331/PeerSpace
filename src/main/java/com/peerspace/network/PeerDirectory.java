package com.peerspace.network;

import com.peerspace.contract.Contracts.Peer;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** In-memory activity snapshots; timestamps use a monotonic clock, not wall time. */
final class PeerDirectory {
    private record Seen(Peer peer, long atNanos) {}
    private static final long TIMEOUT = TimeUnit.SECONDS.toNanos(6);
    /** Bound for devices that never reappear and are never queried again (A-05). */
    private static final int MAX_PEERS = 512;
    private final UUID self;
    private final LongSupplier clock;
    private final ConcurrentHashMap<UUID, Seen> peers = new ConcurrentHashMap<>();
    PeerDirectory(UUID self, LongSupplier clock) { this.self = self; this.clock = clock; }
    void observe(Peer peer) {
        if (peer == null || peer.id() == null || peer.id().equals(self) || peer.name() == null || peer.name().isBlank()
                || peer.host() == null || peer.host().isBlank() || peer.port() < 1 || peer.port() > 65535) return;
        long now = clock.getAsLong();
        // Opportunistic housekeeping: expired entries are normally removed by find/snapshot, but
        // a long-lived process with no queries would otherwise keep them forever.
        peers.entrySet().removeIf(entry -> now - entry.getValue().atNanos() >= TIMEOUT);
        if (peers.size() >= MAX_PEERS && !peers.containsKey(peer.id())) evictOldest();
        peers.compute(peer.id(), (id, prior) -> prior == null || now - prior.atNanos() >= 0 ? new Seen(peer, now) : prior);
    }
    private void evictOldest() {
        UUID oldest = null;
        long oldestAt = Long.MAX_VALUE;
        for (var entry : peers.entrySet()) {
            long at = entry.getValue().atNanos();
            if (at < oldestAt) { oldestAt = at; oldest = entry.getKey(); }
        }
        if (oldest != null) peers.remove(oldest);
    }
    Optional<Peer> find(UUID id) {
        if (id == null) return Optional.empty();
        Seen seen = peers.get(id);
        if (seen == null) return Optional.empty();
        if (clock.getAsLong() - seen.atNanos() >= TIMEOUT) { peers.remove(id, seen); return Optional.empty(); }
        return Optional.of(seen.peer());
    }
    List<Peer> snapshot() {
        return peers.keySet().stream().map(this::find).flatMap(Optional::stream)
                .sorted(Comparator.comparing(Peer::name).thenComparing(Peer::id)).toList();
    }
}
