package com.peerspace.network;

import com.peerspace.contract.Contracts.*;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class TextServiceTest {
    static final class FailingStore extends NetworkNodeTest.MemoryStore {
        volatile boolean fail = true;
        volatile boolean failHistory;
        @Override public synchronized void put(String namespace, String key, String value) {
            if (fail && namespace.equals("net.text")) throw new RuntimeException("store unavailable");
            super.put(namespace, key, value);
        }
        @Override public synchronized void upsertHistory(HistoryItem item) {
            if (failHistory) throw new RuntimeException("history unavailable");
            super.upsertHistory(item);
        }
    }
    private static final Codec CODEC = new JsonCodec();
    /** Closing a scheduler must not wait for long-delay cleanup tasks (they are cancelled). */
    private static ScheduledThreadPoolExecutor timer(int threads) {
        var timer = new ScheduledThreadPoolExecutor(threads);
        timer.setRemoveOnCancelPolicy(true);
        timer.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        timer.setContinueExistingPeriodicTasksAfterShutdownPolicy(false);
        return timer;
    }
    private static Peer peer(String name) { return new Peer(UUID.randomUUID(), name, "127.0.0.1", 45455); }
    private static int pendingOf(TextService service) throws Exception {
        var field = TextService.class.getDeclaredField("pending");
        field.setAccessible(true);
        return field.getInt(service);
    }
    private static String stateOf(NetworkNodeTest.MemoryStore store, UUID id) {
        return store.get("net.text", id.toString()).orElseThrow();
    }

    @Test void rejectsUnpairedSurrogate() {
        assertThrows(IllegalArgumentException.class, () -> TextService.validateText("\ud800"));
    }
    @Test void expiryRejectsAndLateApprovalCannotReverseIt() throws Exception {
        var store = new NetworkNodeTest.MemoryStore(); var approval = new CompletableFuture<Boolean>();
        var codec = new JsonCodec();
        try (var timer = timer(1)) {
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
        try (var timer = timer(1)) {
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

    /** A-02: an accepted text must never be reported when its history row cannot be written. */
    @Test void historyFailurePreventsReportingAccepted() throws Exception {
        var store = new FailingStore(); store.fail = false; store.failHistory = true;
        var approval = new CompletableFuture<Boolean>();
        try (var timer = timer(1)) {
            var service = new TextService(store, item -> approval, CODEC, (peer, op, body) -> { throw new IOException(); }, timer, 5000);
            UUID id = UUID.randomUUID(); Peer peer = peer("peer");
            var context = new RpcContext(UUID.randomUUID(), peer);
            assertEquals(Decision.PENDING, CODEC.decode(service.offer(context, CODEC.encode(new TextOffer(id, "hello"))).bodyJson(), DecisionReply.class).decision());
            approval.complete(true);
            Thread.sleep(100);
            assertEquals(ErrorCode.IO_ERROR, assertThrows(RpcFailure.class,
                    () -> service.status(context, CODEC.encode(new IdRequest(id)))).code());
            assertTrue(store.history.isEmpty(), "history failure must not be reported as accepted");

            store.failHistory = false;
            assertEquals(Decision.ACCEPTED, CODEC.decode(
                    service.status(context, CODEC.encode(new IdRequest(id))).bodyJson(), DecisionReply.class).decision());
            assertEquals(1, store.history.size());
        }
    }

    /** A-03: a record whose decision cannot be persisted is eventually dropped from the pending quota. */
    @Test void failedDecisionQuotaIsReleasedAfterCleanupWindow() throws Exception {
        var store = new FailingStore(); store.fail = false;
        var approval = new CompletableFuture<Boolean>();
        try (var timer = timer(1)) {
            // approval timeout 200 ms + 100 ms grace for a fast cleanup assertion
            var service = new TextService(store, item -> approval, CODEC, (peer, op, body) -> { throw new IOException(); }, timer, 200, 100);
            UUID id = UUID.randomUUID(); Peer peer = peer("peer");
            var context = new RpcContext(UUID.randomUUID(), peer);
            assertEquals(Decision.PENDING, CODEC.decode(service.offer(context, CODEC.encode(new TextOffer(id, "x"))).bodyJson(), DecisionReply.class).decision());
            store.fail = true;
            approval.complete(true);
            Thread.sleep(80);
            assertEquals(1, pendingOf(service), "failed decision keeps the quota while it is retryable");
            assertEquals(ErrorCode.IO_ERROR, assertThrows(RpcFailure.class,
                    () -> service.status(context, CODEC.encode(new IdRequest(id)))).code());
            Thread.sleep(500);
            assertEquals(0, pendingOf(service), "cleanup must release the pending quota");

            // The durable record is still PENDING, so a later retry can finish the decision.
            store.fail = false;
            assertEquals(Decision.ACCEPTED, CODEC.decode(
                    service.status(context, CODEC.encode(new IdRequest(id))).bodyJson(), DecisionReply.class).decision());
        }
    }

    /** A-04: an invalid retry must not persist a decision before identity/content checks pass. */
    @Test void invalidRetryDoesNotTriggerDecisionWrite() throws Exception {
        var store = new FailingStore(); store.fail = false;
        var approval = new CompletableFuture<Boolean>();
        try (var timer = timer(1)) {
            var service = new TextService(store, item -> approval, CODEC, (peer, op, body) -> { throw new IOException(); }, timer, 5000);
            UUID id = UUID.randomUUID(); Peer owner = peer("owner");
            assertEquals(Decision.PENDING, CODEC.decode(service.offer(new RpcContext(UUID.randomUUID(), owner),
                    CODEC.encode(new TextOffer(id, "private"))).bodyJson(), DecisionReply.class).decision());
            store.fail = true;
            approval.complete(true);
            Thread.sleep(80); // decision persistence failed, retry is pending
            store.fail = false;

            // A different device reuses the same business UUID; it must be rejected without
            // completing the decision that was withheld from the owner.
            Peer stranger = peer("stranger");
            assertEquals(ErrorCode.CONFLICT, assertThrows(RpcFailure.class, () -> service.offer(
                    new RpcContext(UUID.randomUUID(), stranger), CODEC.encode(new TextOffer(id, "private")))).code());
            assertEquals("PENDING", CODEC.decode(stateOf(store, id), TextServiceRecordState.class).state(),
                    "an invalid sender must not persist the pending decision");

            // The legitimate owner can still complete the retry.
            assertEquals(Decision.ACCEPTED, CODEC.decode(service.status(new RpcContext(UUID.randomUUID(), owner),
                    CODEC.encode(new IdRequest(id))).bodyJson(), DecisionReply.class).decision());
        }
    }

    /** Mirrors the private stored record so tests can inspect it without exposing production API. */
    private record TextServiceRecordState(String state) {}

    /** Sender must outlive the receiver's approval window: an acceptance just before expiry is seen. */
    @Test void senderSeesAcceptanceAfterReceiverApprovalWindow() throws Exception {
        var store = new NetworkNodeTest.MemoryStore();
        var codec = new JsonCodec();
        long acceptAfter = 1_400;
        var start = System.nanoTime();
        RpcClient rpc = (target, op, body) -> {
            long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            return new RpcReply(codec.encode(new DecisionReply(
                    elapsed >= acceptAfter ? Decision.ACCEPTED : Decision.PENDING)), new byte[0]);
        };
        try (var timer = timer(2)) {
            // 1.5 s approval window + 1 s grace: the receiver expires at 1.5 s, the sender polls until 2.5 s.
            var service = new TextService(store, item -> new CompletableFuture<>(), codec, rpc, timer, 1_500, 1_000);
            Peer target = peer("peer");
            assertTimeoutPreemptively(Duration.ofSeconds(6),
                    () -> assertTrue(service.send(target, "late but valid", () -> target)));
        }
    }

    /** The sender window is approvalTimeout + read grace, not a fixed 60 seconds. */
    @Test void senderGivesUpInsideConfiguredWindow() throws Exception {
        var store = new NetworkNodeTest.MemoryStore();
        var codec = new JsonCodec();
        RpcClient pending = (target, op, body) ->
                new RpcReply(codec.encode(new DecisionReply(Decision.PENDING)), new byte[0]);
        try (var timer = timer(2)) {
            var service = new TextService(store, item -> new CompletableFuture<>(), codec, pending, timer, 300, 200);
            Peer target = peer("peer");
            long start = System.nanoTime();
            assertTimeoutPreemptively(Duration.ofSeconds(4),
                    () -> assertFalse(service.send(target, "timeout", () -> target)));
            long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertTrue(elapsed >= 450, "sender must wait for approvalTimeout + grace, was " + elapsed + " ms");
        }
    }

    /** A network error still surfaces as an exceptional completion, not a fake acceptance. */
    @Test void senderReportsTransportFailure() throws Exception {
        var store = new NetworkNodeTest.MemoryStore();
        var codec = new JsonCodec();
        RpcClient failing = (target, op, body) -> { throw new IOException("connection reset"); };
        try (var timer = timer(2)) {
            var service = new TextService(store, item -> new CompletableFuture<>(), codec, failing, timer, 300, 200);
            Peer target = peer("peer");
            assertThrows(IOException.class, () -> service.send(target, "x", () -> target));
            var history = store.searchHistory("", 10, 0);
            assertEquals(1, history.size());
            assertEquals("FAILED", history.getFirst().state());
        }
    }
}
