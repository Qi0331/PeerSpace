package com.peerspace.network;

import com.peerspace.contract.Contracts.Peer;
import org.junit.jupiter.api.Test;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

class PeerDirectoryTest {
    @SuppressWarnings("unchecked")
    private static Map<UUID, ?> raw(PeerDirectory directory) throws Exception {
        var field = PeerDirectory.class.getDeclaredField("peers");
        field.setAccessible(true);
        return (Map<UUID, ?>) field.get(directory);
    }
    @Test void replacesEndpointExpiresAndRecovers() {
        UUID self = UUID.randomUUID(), id = UUID.randomUUID(); AtomicLong clock = new AtomicLong();
        var directory = new PeerDirectory(self, clock::get);
        directory.observe(new Peer(self, "self", "127.0.0.1", 1));
        assertTrue(directory.snapshot().isEmpty());
        directory.observe(new Peer(id, "old", "192.0.2.1", 10));
        clock.addAndGet(TimeUnit.SECONDS.toNanos(2));
        var changed = new Peer(id, "new", "192.0.2.2", 11); directory.observe(changed);
        assertEquals(changed, directory.find(id).orElseThrow());
        assertThrows(UnsupportedOperationException.class, () -> directory.snapshot().clear());
        clock.addAndGet(TimeUnit.SECONDS.toNanos(6));
        assertTrue(directory.find(id).isEmpty());
        directory.observe(changed);
        assertEquals(changed, directory.find(id).orElseThrow());
    }
    /** A-05: unqueried devices must not accumulate forever. */
    @Test void expiredEntriesArePurgedByLaterObservations() throws Exception {
        AtomicLong clock = new AtomicLong();
        var directory = new PeerDirectory(UUID.randomUUID(), clock::get);
        UUID stale = UUID.randomUUID();
        directory.observe(new Peer(stale, "stale", "192.0.2.1", 10));
        assertEquals(1, raw(directory).size());
        clock.addAndGet(TimeUnit.SECONDS.toNanos(7));
        directory.observe(new Peer(UUID.randomUUID(), "fresh", "192.0.2.2", 11));
        assertEquals(1, raw(directory).size(), "an observation must evict entries that were never queried");
        assertTrue(directory.find(stale).isEmpty());
    }
    @Test void directoryIsBoundedEvenWhenEveryPeerStaysFresh() throws Exception {
        AtomicLong clock = new AtomicLong();
        var directory = new PeerDirectory(UUID.randomUUID(), clock::get);
        for (int i = 0; i < 800; i++) {
            directory.observe(new Peer(UUID.randomUUID(), "peer-" + i, "192.0.2.1", 10));
        }
        assertEquals(512, raw(directory).size(), "peer directory must enforce its capacity bound");
        assertTrue(directory.snapshot().size() <= 512);
    }
}
