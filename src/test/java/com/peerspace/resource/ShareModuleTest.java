package com.peerspace.resource;

import static com.peerspace.contract.Contracts.*;
import static com.peerspace.resource.TestFixtures.*;
import static org.junit.jupiter.api.Assertions.*;
import com.google.gson.JsonParser;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShareModuleTest {
    @TempDir Path temp;
    Path file() throws Exception { return Files.writeString(temp.resolve("中文资料.txt"), "中文内容"); }
    ResourceInfo publish(Node node) throws Exception { return await(node.shares.publish(file())); }
    AccessRequest request(UUID id) { return new AccessRequest(UUID.randomUUID(), id, AccessPurpose.DOWNLOAD); }

    @Test void factoryRegistersOnlyOwnedOpsAndRequiresStart() throws Exception {
        try (var node = new Node(temp)) {
            assertEquals(Set.of(Op.LIST_SHARES, Op.ACCESS_REQUEST, Op.ACCESS_STATUS), node.handlers.keySet());
            assertEquals(ErrorCode.BUSY, assertThrows(RpcFailure.class, () -> node.request(Op.LIST_SHARES, new Empty())).code());
            node.shares.start(); node.shares.start(); assertTrue(node.shares.localResources().isEmpty());
        }
    }
    @Test void publishFileAndFolderMetadataDoNotExposePrivatePaths() throws Exception {
        try (var node = new Node(temp)) {
            node.shares.start(); var info = publish(node);
            var folder = Files.createDirectory(temp.resolve("共享目录")); Files.createDirectory(folder.resolve("空目录")); Files.writeString(folder.resolve("a.txt"), "abc");
            var directory = await(node.shares.publish(folder));
            assertTrue(directory.directory()); assertEquals(3, directory.size());
            assertEquals(Files.size(file()), info.size());
            assertEquals(info.id(), await(node.shares.publish(file())).id());
            var response = node.request(Op.LIST_SHARES, new Empty());
            assertFalse(response.bodyJson().contains(temp.toString())); assertFalse(response.bodyJson().contains("token")); assertEquals(0, response.payload().length);
            assertEquals(2, await(node.shares.browse(PEER)).size());
            assertThrows(UnsupportedOperationException.class, () -> node.shares.localResources().clear());
        }
    }
    @Test void pendingApprovalIsIdempotentAndTokenIsPeerBound() throws Exception {
        try (var node = new Node(temp)) {
            node.shares.start(); var info = publish(node); var request = request(info.id());
            assertEquals(Decision.PENDING, node.access(request).decision());
            assertNull(node.status(request.id()).source()); node.access(request); assertEquals(1, node.approvals.get());
            assertTrue(node.registry.resolve(PEER, new SourceRef(SourceKind.SHARE, info.id(), "A".repeat(43))).isEmpty());
            node.answers.remove().complete(true); var reply = node.decision(request.id());
            assertEquals(Decision.ACCEPTED, reply.decision()); assertEquals(43, reply.source().token().length());
            assertEquals(file().toRealPath(), node.registry.resolve(PEER, reply.source()).orElseThrow().path());
            var foreign = new Peer(UUID.randomUUID(), "其他设备", "127.0.0.1", 45455);
            assertTrue(node.registry.resolve(foreign, reply.source()).isEmpty());
            assertEquals(ErrorCode.NOT_AUTHORIZED, assertThrows(RpcFailure.class, () -> node.request(Op.ACCESS_STATUS, CODEC.encode(new IdRequest(request.id())), foreign)).code());
            assertThrows(RpcFailure.class, () -> node.access(new AccessRequest(request.id(), info.id(), AccessPurpose.PREVIEW)));
        }
    }
    @Test void rejectionAndCancelledPublicationNeverGrantLateApproval() throws Exception {
        try (var node = new Node(temp)) {
            node.shares.start(); var info = publish(node); var denied = request(info.id()); node.access(denied);
            node.answers.remove().complete(false); assertEquals(Decision.REJECTED, node.decision(denied.id()).decision());
            var late = request(info.id()); node.access(late); var answer = node.answers.remove();
            await(node.shares.unpublish(info.id())); answer.complete(true);
            assertEquals(Decision.REJECTED, node.status(late.id()).decision()); assertNull(node.status(late.id()).source());
            assertTrue(node.shares.localResources().isEmpty()); assertTrue(Files.exists(file()));
        }
    }
    @Test void unpublishRevokesPreviouslyAcceptedTokenAndSurvivesRestart() throws Exception {
        var store = new Store(); SourceRef source; UUID resource;
        try (var node = new Node(temp, store, new Transfers())) {
            node.shares.start(); var info = publish(node); resource = info.id(); var request = request(resource);
            node.access(request); node.answers.remove().complete(true); source = node.decision(request.id()).source();
            assertTrue(node.registry.resolve(PEER, source).isPresent()); await(node.shares.unpublish(resource));
            assertTrue(node.registry.resolve(PEER, source).isEmpty());
        }
        try (var node = new Node(temp, store, new Transfers())) {
            node.shares.start(); assertTrue(node.shares.localResources().isEmpty()); assertTrue(node.registry.resolve(PEER, source).isEmpty());
            assertNotEquals(resource, publish(node).id()); assertTrue(node.registry.resolve(PEER, source).isEmpty());
        }
    }
    @Test void restartKeepsAcceptedCredentialsAndRejectsPendingRequests() throws Exception {
        var store = new Store(); SourceRef token; UUID resource; UUID pendingId;
        try (var node = new Node(temp, store, new Transfers())) {
            node.shares.start(); resource = publish(node).id(); var approved = request(resource);
            node.access(approved); node.answers.remove().complete(true); token = node.decision(approved.id()).source();
            var pending = request(resource); pendingId = pending.id(); node.access(pending);
        }
        try (var node = new Node(temp, store, new Transfers())) {
            node.shares.start(); assertEquals(resource, node.shares.localResources().getFirst().id());
            assertTrue(node.registry.resolve(PEER, token).isPresent()); assertEquals(Decision.REJECTED, node.status(pendingId).decision());
            assertEquals(0, node.approvals.get());
        }
    }
    @Test void expiredPendingRequestRejectsEvenIfApprovalArrivesLater() throws Exception {
        var store = new Store(); UUID pendingId;
        try (var node = new Node(temp, store, new Transfers())) {
            node.shares.start(); var pending = request(publish(node).id()); pendingId = pending.id(); node.access(pending);
        }
        // Seed an overdue PENDING record, then test start recovery without a 60-second sleep.
        var record = JsonParser.parseString(store.get("share.grants", pendingId.toString()).orElseThrow()).getAsJsonObject();
        record.addProperty("createdAt", System.currentTimeMillis() - 61_000); store.put("share.grants", pendingId.toString(), record.toString());
        try (var node = new Node(temp, store, new Transfers())) {
            node.shares.start(); assertEquals(Decision.REJECTED, node.status(pendingId).decision());
        }
    }
    @Test void invalidRequestsAndUnknownResourcesFail() throws Exception {
        try (var node = new Node(temp)) {
            node.shares.start(); var info = publish(node);
            assertThrows(RpcFailure.class, () -> node.request(Op.ACCESS_REQUEST, "{}", PEER));
            assertThrows(RpcFailure.class, () -> node.request(Op.ACCESS_STATUS, "null", PEER));
            assertThrows(RpcFailure.class, () -> node.request(Op.ACCESS_REQUEST, "{", PEER));
            assertEquals(ErrorCode.NOT_FOUND, assertThrows(RpcFailure.class, () -> node.access(request(UUID.randomUUID()))).code());
            assertThrows(RpcFailure.class, () -> node.access(new AccessRequest(UUID.randomUUID(), info.id(), AccessPurpose.SUBSCRIBE)));
        }
    }
    @Test void corruptStateAndFailedPersistenceAreReportedWithoutPublishing() throws Exception {
        var store = new Store(); store.put("share.resources", "broken", "{}");
        try (var node = new Node(temp, store, new Transfers())) { assertThrows(StoreFailure.class, node.shares::start); }
        store.data.clear();
        try (var node = new Node(temp, store, new Transfers())) {
            node.shares.start(); store.beforeWrite = ns -> { throw new StoreFailure("test disk full", null); };
            assertThrows(ExecutionException.class, () -> publish(node)); assertTrue(node.shares.localResources().isEmpty());
        }
    }
    @Test void authorizationClientPollsAndHandlesRejection() throws Exception {
        try (var node = new Node(temp)) {
            node.shares.start(); var resource = publish(node);
            var accepted = node.shares.authorize(PEER, resource.id(), AccessPurpose.DOWNLOAD);
            var answer = waitAnswer(node); answer.complete(true);
            assertEquals(resource.id(), await(accepted).id());
            var rejected = node.shares.authorize(PEER, resource.id(), AccessPurpose.PREVIEW);
            waitAnswer(node).complete(false); assertThrows(ExecutionException.class, () -> await(rejected));
        }
    }
    private CompletableFuture<Boolean> waitAnswer(Node node) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) { var answer = node.answers.poll(); if (answer != null) return answer; Thread.sleep(10); }
        throw new AssertionError("approval timed out");
    }
    @Test void offlineBrowseAndClosedServiceFailExplicitly() throws Exception {
        try (var node = new Node(temp)) {
            node.shares.start(); node.devices.online = List.of(); assertThrows(ExecutionException.class, () -> await(node.shares.browse(PEER)));
            node.shares.close(); node.shares.close(); assertThrows(ExecutionException.class, () -> publish(node));
        }
    }
    @Test void revokeStillDeniesAccessWhenGrantCleanupFails() throws Exception {
        try (var node = new Node(temp)) {
            node.shares.start(); var info = publish(node); var request = request(info.id()); node.access(request);
            node.answers.remove().complete(true); var source = node.decision(request.id()).source();
            node.store.beforeWrite = namespace -> { if (namespace.equals("share.grants")) throw new StoreFailure("test cleanup failure", null); };
            assertThrows(ExecutionException.class, () -> await(node.shares.unpublish(info.id())));
            assertTrue(node.registry.resolve(PEER, source).isEmpty()); assertTrue(node.shares.localResources().isEmpty());
        }
    }
    @Test void runningApprovalExpiresAndLateAnswerCannotReopenIt() throws Exception {
        try (var node = new Node(temp, new Store(), new Transfers(), 150)) {
            node.shares.start(); var request = request(publish(node).id()); node.access(request);
            var lateAnswer = node.answers.remove();
            assertEquals(Decision.REJECTED, node.decision(request.id()).decision());
            lateAnswer.complete(true);
            assertEquals(Decision.REJECTED, node.status(request.id()).decision());
            assertNull(node.status(request.id()).source());
        }
    }
    @Test void approvalsCannotPretendSuccessAfterStoreFailure() throws Exception {
        try (var node = new Node(temp)) {
            node.shares.start(); var request = request(publish(node).id()); node.access(request);
            node.store.beforeWrite = ns -> { throw new StoreFailure("test failed approval write", null); };
            node.answers.remove().complete(true);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            boolean reported = false;
            while (System.nanoTime() < deadline) {
                try { assertNotEquals(Decision.ACCEPTED, node.status(request.id()).decision()); }
                catch (StoreFailure failure) { reported = true; break; }
                Thread.sleep(10);
            }
            assertTrue(reported);
        }
    }
    @Test void concurrentSamePathPublicationHasOneStableResourceId() throws Exception {
        try (var node = new Node(temp)) {
            node.shares.start(); Path file = file(); var requests = new ArrayList<CompletionStage<ResourceInfo>>();
            for (int i = 0; i < 12; i++) requests.add(node.shares.publish(file));
            var ids = new HashSet<UUID>(); for (var result : requests) ids.add(await(result).id());
            assertEquals(1, ids.size()); assertEquals(1, node.shares.localResources().size());
        }
    }
    @Test void unpublishPreventsLateScanFromRestoringPublication() throws Exception {
        class DelayedScanner extends Transfers {
            volatile boolean hold;
            final CountDownLatch entered = new CountDownLatch(1);
            final CompletableFuture<Manifest> gate = new CompletableFuture<>();
            volatile Manifest scanned;
            @Override public CompletionStage<Manifest> scan(UUID id, Path path) {
                return super.scan(id, path).thenCompose(manifest -> {
                    if (!hold) return CompletableFuture.completedFuture(manifest);
                    scanned = manifest; entered.countDown(); return gate;
                });
            }
        }
        var scanner = new DelayedScanner();
        try (var node = new Node(temp, new Store(), scanner)) {
            node.shares.start(); var original = publish(node); scanner.hold = true;
            var slowRefresh = node.shares.publish(file());
            assertTrue(scanner.entered.await(5, TimeUnit.SECONDS));
            await(node.shares.unpublish(original.id())); scanner.gate.complete(scanner.scanned);
            assertThrows(ExecutionException.class, () -> await(slowRefresh));
            assertTrue(node.shares.localResources().isEmpty());
            assertTrue(node.store.list("share.resources").isEmpty());
        } finally { scanner.gate.completeExceptionally(new java.io.IOException("test cleanup")); }
    }
    @Test void validNetworkDeviceNameOver255CharactersCanBrowseShares() throws Exception {
        try (var node = new Node(temp)) {
            node.shares.start(); publish(node);
            // A permits names whose complete discovery frame fits 2 KiB; 300 ASCII characters fit.
            var namedPeer = new Peer(PEER.id(), "n".repeat(300), PEER.host(), PEER.port());
            var response = node.request(Op.LIST_SHARES, CODEC.encode(new Empty()), namedPeer);
            assertEquals(1, CODEC.decode(response.bodyJson(), ResourceList.class).resources().size());
        }
    }
    @Test void removedResourceFailsAuthorizationImmediatelyInsteadOfPollingFor90Seconds() throws Exception {
        try (var node = new Node(temp)) {
            node.shares.start();
            var result = node.shares.authorize(PEER, UUID.randomUUID(), AccessPurpose.DOWNLOAD);
            var error = assertThrows(ExecutionException.class, () -> result.toCompletableFuture().get(2, TimeUnit.SECONDS));
            assertEquals(ErrorCode.NOT_FOUND, ((RpcFailure)error.getCause()).code());
        }
    }
    @Test void lostAccessResponseRetriesSameIdWithoutRepeatingApproval() throws Exception {
        try (var server = new Node(temp)) {
            server.shares.start(); var resource = publish(server);
            var requests = new java.util.concurrent.atomic.AtomicInteger();
            var seenIds = ConcurrentHashMap.<UUID>newKeySet();
            RpcClient transport = (peer, op, body) -> {
                if (op == Op.ACCESS_REQUEST) {
                    seenIds.add(CODEC.decode(body, AccessRequest.class).id());
                    var response = server.request(op, body, PEER);
                    if (requests.getAndIncrement() == 0) throw new java.io.IOException("test lost response");
                    return response;
                }
                return server.request(op, body, PEER);
            };
            try (var client = ShareModule.create(transport, (op, handler) -> {}, CODEC,
                    new Devices(temp), new Transfers(), new Registry(), new Store(), approval -> CompletableFuture.completedFuture(false))) {
                client.start(); var result = client.authorize(PEER, resource.id(), AccessPurpose.DOWNLOAD);
                waitAnswer(server).complete(true);
                assertEquals(resource.id(), await(result).id());
                assertEquals(2, requests.get()); assertEquals(1, seenIds.size()); assertEquals(1, server.approvals.get());
            }
        }
    }
}
