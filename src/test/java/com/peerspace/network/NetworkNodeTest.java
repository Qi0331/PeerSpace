package com.peerspace.network;

import com.peerspace.contract.Contracts.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class NetworkNodeTest {
    @TempDir Path temp;
    private int port() throws Exception { try (var s = new ServerSocket(0)) { return s.getLocalPort(); } }
    private MemoryStore store(String name) {
        var store = new MemoryStore();
        var settings = new com.google.gson.JsonObject(); settings.addProperty("deviceName", name);
        settings.addProperty("downloadDir", temp.resolve(name).toAbsolutePath().toString());
        settings.addProperty("parallelism", 2); settings.addProperty("autoSyncDefault", false);
        store.put("net.settings", "self", settings.toString()); return store;
    }
    static class MemoryStore implements StateStore {
        final Map<String, Map<String, String>> data = new HashMap<>(); final Map<String, HistoryItem> history = new HashMap<>();
        public synchronized Optional<String> get(String ns, String key) { return Optional.ofNullable(data.getOrDefault(ns, Map.of()).get(key)); }
        public synchronized List<StoredEntry> list(String ns) { return data.getOrDefault(ns, Map.of()).entrySet().stream().map(e -> new StoredEntry(e.getKey(), e.getValue())).toList(); }
        public synchronized void put(String ns, String key, String value) { data.computeIfAbsent(ns, ignored -> new HashMap<>()).put(key, value); }
        public synchronized void remove(String ns, String key) { data.getOrDefault(ns, Map.of()).remove(key); }
        public synchronized void upsertHistory(HistoryItem item) { history.put(item.id() + ":" + item.direction(), item); }
        public synchronized List<HistoryItem> searchHistory(String q, int limit, int offset) { return List.copyOf(history.values()); }
        public void close() {}
    }
    @Test void twoNodesConnectAndTextApprovalIsIdempotent() throws Exception {
        var storeA = store("downloads-a"); var storeB = store("downloads-b");
        var answer = new CompletableFuture<Boolean>(); var prompts = new AtomicInteger();
        int aPort = port(), bPort = port(); UUID aId;
        try (Network a = NetworkModule.create(storeA, x -> CompletableFuture.completedFuture(true), temp.resolve("a"), aPort, false);
             Network b = NetworkModule.create(storeB, x -> { prompts.incrementAndGet(); return answer; }, temp.resolve("b"), bPort, false)) {
            a.start(); b.start(); aId = a.devices().localId();
            Peer peerB = a.devices().connect("127.0.0.1", bPort).toCompletableFuture().get(5, TimeUnit.SECONDS);
            assertEquals(b.devices().localId(), peerB.id());
            Peer wrong = new Peer(UUID.randomUUID(), "unexpected", "127.0.0.1", bPort);
            assertThrows(ExecutionException.class, () -> a.devices().sendText(wrong, "test").toCompletableFuture().get());
            assertTrue(a.devices().find(wrong.id()).isEmpty());
            assertTrue(storeA.searchHistory("", 20, 0).stream().anyMatch(h -> h.peerId().equals(wrong.id()) && h.state().equals("FAILED")));
            Peer peerA = b.devices().connect("127.0.0.1", aPort).toCompletableFuture().get(5, TimeUnit.SECONDS);
            assertEquals(aId, peerA.id());
            UUID textId = UUID.randomUUID(); String body = a.codec().encode(new TextOffer(textId, "中文代码\nhttps://example.com"));
            assertEquals(Decision.PENDING, a.codec().decode(a.rpc().call(peerB, Op.TEXT_OFFER, body).bodyJson(), DecisionReply.class).decision());
            assertEquals(Decision.PENDING, a.codec().decode(a.rpc().call(peerB, Op.TEXT_OFFER, body).bodyJson(), DecisionReply.class).decision());
            assertEquals(1, prompts.get());
            assertEquals(ErrorCode.CONFLICT, assertThrows(RpcFailure.class, () -> a.rpc().call(peerB, Op.TEXT_OFFER, a.codec().encode(new TextOffer(textId, "different")))).code());
            answer.complete(true);
            Decision decision = Decision.PENDING;
            for (int i = 0; i < 30 && decision == Decision.PENDING; i++) {
                Thread.sleep(20);
                decision = a.codec().decode(a.rpc().call(peerB, Op.TEXT_STATUS, a.codec().encode(new IdRequest(textId))).bodyJson(), DecisionReply.class).decision();
            }
            assertEquals(Decision.ACCEPTED, decision);
            assertEquals("ACCEPTED", storeB.searchHistory("", 20, 0).getFirst().state());
            assertTrue(a.devices().sendText(peerB, "第二条中文").toCompletableFuture().get(5, TimeUnit.SECONDS));
            assertTrue(storeA.searchHistory("", 20, 0).stream().anyMatch(h -> h.direction() == Direction.SEND && h.state().equals("ACCEPTED")));
            assertThrows(ExecutionException.class, () -> a.devices().sendText(peerB, "").toCompletableFuture().get());
            assertThrows(ExecutionException.class, () -> a.devices().sendText(peerB, "界".repeat(22000)).toCompletableFuture().get());
            Path download = temp.resolve("downloads");
            a.devices().updateSettings(new Settings("新名字", download, 3, true)).toCompletableFuture().get();
        }
        try (Network restored = NetworkModule.create(storeA, x -> CompletableFuture.completedFuture(false), temp.resolve("a"), port(), false)) {
            assertEquals(aId, restored.devices().localId());
            assertEquals("新名字", restored.devices().settings().deviceName());
            assertEquals(3, restored.devices().settings().parallelism());
        }
    }

    @Test void pendingReceiveIsRejectedAfterRestartAndRejectIsNotSuccess() throws Exception {
        var sender = store("sender"); var receiver = store("receiver");
        var never = new CompletableFuture<Boolean>(); UUID business = UUID.randomUUID();
        int pa = port(), pb = port();
        try (Network a = NetworkModule.create(sender, x -> never, temp.resolve("a2"), pa, false);
             Network b = NetworkModule.create(receiver, x -> never, temp.resolve("b2"), pb, false)) {
            a.start(); b.start();
            Peer peer = a.devices().connect("127.0.0.1", pb).toCompletableFuture().get();
            assertEquals(Decision.PENDING, a.codec().decode(a.rpc().call(peer, Op.TEXT_OFFER,
                    a.codec().encode(new TextOffer(business, "pending"))).bodyJson(), DecisionReply.class).decision());
        }
        try (Network a = NetworkModule.create(sender, x -> never, temp.resolve("a2"), pa, false);
             Network b = NetworkModule.create(receiver, x -> CompletableFuture.completedFuture(false), temp.resolve("b2"), pb, false)) {
            a.start(); b.start();
            Peer peer = a.devices().connect("127.0.0.1", pb).toCompletableFuture().get();
            assertEquals(Decision.REJECTED, a.codec().decode(a.rpc().call(peer, Op.TEXT_STATUS,
                    a.codec().encode(new IdRequest(business))).bodyJson(), DecisionReply.class).decision());
            assertFalse(a.devices().sendText(peer, "reject me").toCompletableFuture().get(5, TimeUnit.SECONDS));
            assertTrue(sender.searchHistory("", 20, 0).stream().anyMatch(h -> h.state().equals("REJECTED")));
        }
    }

    @Test void savedManualEndpointDoesNotTrustAnotherIdentity() throws Exception {
        var sender = store("manual-sender"); var first = store("manual-first"); var replacement = store("manual-replacement");
        int pa = port(), pb = port(); UUID expected;
        try (Network a = NetworkModule.create(sender, x -> CompletableFuture.completedFuture(false), temp.resolve("ma"), pa, false);
             Network b = NetworkModule.create(first, x -> CompletableFuture.completedFuture(false), temp.resolve("mb"), pb, false)) {
            a.start(); b.start();
            expected = a.devices().connect("127.0.0.1", pb).toCompletableFuture().get().id();
        }
        try (Network a = NetworkModule.create(sender, x -> CompletableFuture.completedFuture(false), temp.resolve("ma"), pa, false);
             Network c = NetworkModule.create(replacement, x -> CompletableFuture.completedFuture(false), temp.resolve("mc"), pb, false)) {
            c.start(); a.start();
            Thread.sleep(2500);
            assertTrue(a.devices().find(expected).isEmpty());
            assertTrue(a.devices().find(c.devices().localId()).isEmpty());
        }
    }

    @Test void pendingTextDoesNotStarveConnectionsOrSettings() throws Exception {
        var sender = store("starve-sender"); var receiver = store("starve-receiver");
        var never = new CompletableFuture<Boolean>();
        int pa = port(), pb = port();
        try (Network a = NetworkModule.create(sender, x -> never, temp.resolve("sa"), pa, false);
             Network b = NetworkModule.create(receiver, x -> never, temp.resolve("sb"), pb, false)) {
            a.start(); b.start();
            Peer peer = a.devices().connect("127.0.0.1", pb).toCompletableFuture().get(5, TimeUnit.SECONDS);
            var pending = java.util.stream.IntStream.range(0, 4)
                    .mapToObj(i -> a.devices().sendText(peer, "pending-" + i)).toList();
            Thread.sleep(100);
            assertEquals(b.devices().localId(), a.devices().connect("127.0.0.1", pb).toCompletableFuture().get(5, TimeUnit.SECONDS).id());
            a.devices().updateSettings(new Settings("updated", temp.resolve("updated"), 2, false)).toCompletableFuture().get(5, TimeUnit.SECONDS);
            assertEquals("updated", a.devices().settings().deviceName());
            a.close();
            for (var stage : pending) assertTrue(stage.toCompletableFuture().isCompletedExceptionally() || stage.toCompletableFuture().isCancelled());
        }
    }
}
