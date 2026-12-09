package com.peerspace.network;

import com.peerspace.contract.Contracts.*;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class TextServiceTest {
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
}
