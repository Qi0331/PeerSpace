package com.peerspace.network;

import com.peerspace.contract.Contracts.*;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class TextServiceTest {
    static final class FailingStore extends NetworkNodeTest.MemoryStore {
        volatile boolean fail = true;
        @Override public synchronized void put(String namespace, String key, String value) {
            if (fail && namespace.equals("net.text")) throw new RuntimeException("store unavailable");
            super.put(namespace, key, value);
        }
    }
    @Test void rejectsUnpairedSurrogate() {
        assertThrows(IllegalArgumentException.class, () -> TextService.validateText("\ud800"));
    }
    @Test void expiryRejectsAndLateApprovalCannotReverseIt() throws Exception {
        var store = new NetworkNodeTest.MemoryStore(); var approval = new CompletableFuture<Boolean>();
        var codec = new JsonCodec();
        try (var timer = new ScheduledThreadPoolExecutor(1)) {
            var service = new TextService(store, item -> approval, codec, (peer, op, body) -> { throw new java.io.IOException(); }, timer, 50);
            UUID id = UUID.randomUUID(); var peer = new Peer(UUID.randomUUID(), "peer", "127.0.0.1", 1234);
            var context = new RpcContext(UUID.randomUUID(), peer);
            assertEquals(Decision.PENDING, codec.decode(service.offer(context, codec.encode(new TextOffer(id, "你好"))).bodyJson(), DecisionReply.class).decision());
            Decision state = Decision.PENDING;
            for (int i = 0; i < 100 && state == Decision.PENDING; i++) {
                Thread.sleep(10);
                state = codec.decode(service.status(context, codec.encode(new IdRequest(id))).bodyJson(), DecisionReply.class).decision();
            }
            assertEquals(Decision.REJECTED, state);
            approval.complete(true);
            timer.submit(() -> {}).get(1, TimeUnit.SECONDS);
            assertEquals(Decision.REJECTED, codec.decode(service.status(context, codec.encode(new IdRequest(id))).bodyJson(), DecisionReply.class).decision());
            var stranger = new RpcContext(UUID.randomUUID(), new Peer(UUID.randomUUID(), "other", "127.0.0.1", 1234));
            assertEquals(ErrorCode.NOT_FOUND, assertThrows(RpcFailure.class, () -> service.status(stranger, codec.encode(new IdRequest(id)))).code());
        }
    }

    @Test void decisionPersistenceFailureIsVisibleAndRetryable() throws Exception {
        var store = new FailingStore(); var approval = new CompletableFuture<Boolean>();
        var codec = new JsonCodec();
        try (var timer = new ScheduledThreadPoolExecutor(1)) {
            var service = new TextService(store, item -> approval, codec, (peer, op, body) -> { throw new java.io.IOException(); }, timer, 5000);
            UUID id = UUID.randomUUID(); var peer = new Peer(UUID.randomUUID(), "peer", "127.0.0.1", 1234);
            store.fail = false;
            assertEquals(Decision.PENDING, codec.decode(service.offer(new RpcContext(UUID.randomUUID(), peer), codec.encode(new TextOffer(id, "x"))).bodyJson(), DecisionReply.class).decision());
            store.fail = true;
            approval.complete(true);
            Thread.sleep(50);
            assertEquals(ErrorCode.IO_ERROR, assertThrows(RpcFailure.class, () -> service.status(new RpcContext(UUID.randomUUID(), peer), codec.encode(new IdRequest(id)))).code());
            store.fail = false;
            assertEquals(Decision.ACCEPTED, codec.decode(service.status(new RpcContext(UUID.randomUUID(), peer), codec.encode(new IdRequest(id))).bodyJson(), DecisionReply.class).decision());
        }
    }
}
