package com.peerspace.network;

import com.peerspace.contract.Contracts.Peer;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

class PeerDirectoryTest {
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
}
