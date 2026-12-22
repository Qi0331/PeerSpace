package com.peerspace.transfer;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.peerspace.contract.ContractRules;
import com.peerspace.contract.Contracts.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import static com.peerspace.contract.Contracts.*;
import static org.junit.jupiter.api.Assertions.*;

class TransferModuleTest {
    @TempDir Path temp;

    @Test void failedRegistrationDoesNotLeavePendingTasks() throws Exception {
        try (Pair pair = new Pair(temp)) {
            Path source = Files.writeString(temp.resolve("retry.txt"), "retry");
            for (String namespace : List.of("transfer.tasks", "transfer.offers")) {
                pair.left.store.failNamespace = namespace;
                var failure = assertThrows(java.util.concurrent.ExecutionException.class, () ->
                        pair.left.transfer.send(pair.right.peer, source).toCompletableFuture().get(10, TimeUnit.SECONDS));
                assertEquals("模拟写入失败", failure.getCause().getMessage());
                assertTrue(pair.left.transfer.transfers().isEmpty());
                assertTrue(pair.left.store.list("transfer.tasks").isEmpty());
                assertTrue(pair.left.store.list("transfer.offers").isEmpty());
            }
            pair.left.store.failNamespace = null;
            UUID id = pair.left.transfer.send(pair.right.peer, source).toCompletableFuture().get(10, TimeUnit.SECONDS);
            assertEquals(TransferState.COMPLETED,
                    pair.left.transfer.await(id).toCompletableFuture().get(20, TimeUnit.SECONDS).state());
        }
    }

    @Test void receiverPullsUnicodeFileAndReportsProgress() throws Exception {
        try (Pair pair = new Pair(temp)) {
            byte[] content = new byte[BLOCK_BYTES + 19];
            new java.util.Random(23).nextBytes(content);
            Path source = temp.resolve("中文资料.bin");
            Files.write(source, content);
            UUID id = pair.left.transfer.send(pair.right.peer, source).toCompletableFuture().get(10, TimeUnit.SECONDS);
            TransferView sender = pair.left.transfer.await(id).toCompletableFuture().get(20, TimeUnit.SECONDS);
            TransferView receiver = pair.right.transfer.await(id).toCompletableFuture().get(20, TimeUnit.SECONDS);
            assertEquals(TransferState.COMPLETED, sender.state());
            assertEquals(TransferState.COMPLETED, receiver.state());
            assertEquals(content.length, receiver.doneBytes());
            assertEquals(content.length, receiver.networkBytes());
            assertArrayEquals(content, Files.readAllBytes(pair.right.download.resolve(source.getFileName())));
            assertEquals(1, pair.right.store.history.size());
        }
    }

    @Test void pauseResumeAndCancelKeepVerifiedProgressSafe() throws Exception {
        try (Pair pair = new Pair(temp)) {
            Path source = temp.resolve("paused.bin");
            byte[] content = new byte[BLOCK_BYTES * 2 + 8];
            new java.util.Random(31).nextBytes(content);
            Files.write(source, content);
            pair.right.rpc.blockEntered = new CountDownLatch(1);
            pair.right.rpc.blockRelease = new CountDownLatch(1);
            UUID id = pair.left.transfer.send(pair.right.peer, source).toCompletableFuture().get(10, TimeUnit.SECONDS);
            assertTrue(pair.right.rpc.blockEntered.await(10, TimeUnit.SECONDS));
            pair.right.transfer.control(id, Control.PAUSE).toCompletableFuture().get(10, TimeUnit.SECONDS);
            pair.right.rpc.blockRelease.countDown();
            awaitState(pair.right.transfer, id, TransferState.PAUSED);
            assertFalse(Files.exists(pair.right.download.resolve("paused.bin")));
            pair.right.transfer.control(id, Control.RESUME).toCompletableFuture().get(10, TimeUnit.SECONDS);
            TransferView done = pair.right.transfer.await(id).toCompletableFuture().get(20, TimeUnit.SECONDS);
            assertEquals(TransferState.COMPLETED, done.state());
            assertArrayEquals(content, Files.readAllBytes(pair.right.download.resolve("paused.bin")));
            assertTrue(done.networkBytes() > content.length, "paused in-flight block was retried");
        }
    }

    @Test void corruptBlockFailsWithoutCommittingTarget() throws Exception {
        try (Pair pair = new Pair(temp)) {
            Path source = temp.resolve("corrupt.bin");
            Files.writeString(source, "correct data");
            pair.right.rpc.tamperBlock = true;
            UUID id = pair.left.transfer.send(pair.right.peer, source).toCompletableFuture().get(10, TimeUnit.SECONDS);
            awaitTask(pair.right.transfer, id);
            TransferView failed = pair.right.transfer.await(id).toCompletableFuture().get(20, TimeUnit.SECONDS);
            assertEquals(TransferState.FAILED, failed.state());
            assertFalse(Files.exists(pair.right.download.resolve("corrupt.bin")));
        }
    }

    @Test void unchangedBlockIsReusedWithoutNetworkPayload() throws Exception {
        try (Pair pair = new Pair(temp)) {
            Path source = temp.resolve("updated.bin");
            byte[] current = new byte[BLOCK_BYTES * 2];
            new java.util.Random(41).nextBytes(current);
            Files.write(source, current);
            UUID sourceId = UUID.randomUUID();
            SourceRef ref = new SourceRef(SourceKind.SHARE, sourceId, "test-only-token");
            pair.left.registry.register(SourceKind.SHARE,
                (peer, request) -> peer.id().equals(pair.right.peer.id()) && request.equals(ref)
                    ? Optional.of(new SourcePath(source, null)) : Optional.empty());
            Manifest manifest = pair.right.transfer.manifest(pair.left.peer, ref).toCompletableFuture()
                .get(10, TimeUnit.SECONDS);
            byte[] old = current.clone();
            old[BLOCK_BYTES + 7] ^= 0x31;
            Path target = pair.right.download.resolve("updated.bin");
            Files.write(target, old);
            FilePlan plan = new FilePlan("updated.bin", "updated.bin",
                ContractRules.sha256(old), List.of(0));
            UUID taskId = UUID.randomUUID();
            DownloadSpec spec = new DownloadSpec(taskId, pair.left.peer, ref, manifest,
                pair.right.download, List.of(plan), false, TransferKind.SUBSCRIPTION);
            assertEquals(taskId, pair.right.transfer.download(spec).toCompletableFuture().get(10, TimeUnit.SECONDS));
            assertEquals(taskId, pair.right.transfer.download(spec).toCompletableFuture().get(10, TimeUnit.SECONDS));
            TransferView done = pair.right.transfer.await(taskId).toCompletableFuture().get(20, TimeUnit.SECONDS);
            assertEquals(TransferState.COMPLETED, done.state());
            assertEquals(BLOCK_BYTES, done.networkBytes());
            assertArrayEquals(current, Files.readAllBytes(target));
        }
    }

    @Test void directoryTransferPreservesEmptyDirectories() throws Exception {
        try (Pair pair = new Pair(temp)) {
            Path source = temp.resolve("资料文件夹");
            Files.createDirectories(source.resolve("nested").resolve("empty"));
            Files.writeString(source.resolve("nested").resolve("说明.txt"), "中文内容");
            UUID probe = UUID.randomUUID();
            assertEquals(TransferFiles.scan(probe, source), TransferFiles.scan(probe, source),
                "unchanged directory scan must be stable");
            UUID id = pair.left.transfer.send(pair.right.peer, source).toCompletableFuture().get(10, TimeUnit.SECONDS);
            TransferView done;
            try {
                done = pair.left.transfer.await(id).toCompletableFuture().get(20, TimeUnit.SECONDS);
            } catch (java.util.concurrent.TimeoutException ex) {
                fail("Sender: " + pair.left.transfer.transfers()
                    + " Receiver: " + pair.right.transfer.transfers(), ex);
                return;
            }
            assertEquals(TransferState.COMPLETED, done.state());
            Path result = pair.right.download.resolve("资料文件夹");
            assertTrue(Files.isDirectory(result.resolve("nested").resolve("empty")));
            assertEquals("中文内容", Files.readString(result.resolve("nested").resolve("说明.txt")));
        }
    }

    @Test void quickTransferChoosesFreeNameInsteadOfOverwriting() throws Exception {
        try (Pair pair = new Pair(temp)) {
            Path source = temp.resolve("same.txt");
            Files.writeString(source, "new content");
            Path original = pair.right.download.resolve("same.txt");
            Files.writeString(original, "keep this");
            UUID id = pair.left.transfer.send(pair.right.peer, source).toCompletableFuture().get(10, TimeUnit.SECONDS);
            awaitTask(pair.right.transfer, id);
            assertEquals(TransferState.COMPLETED,
                pair.right.transfer.await(id).toCompletableFuture().get(20, TimeUnit.SECONDS).state());
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!pair.right.store.history.containsKey(id) && System.nanoTime() < deadline) Thread.sleep(10);
            assertNotNull(pair.right.store.history.get(id));
            assertEquals(pair.right.download.resolve("same (1).txt"),
                    Path.of(pair.right.store.history.get(id).localPath()));
            assertEquals("keep this", Files.readString(original));
            assertEquals("new content", Files.readString(pair.right.download.resolve("same (1).txt")));
        }
    }

    @Test void restartBetweenBlocksRetriesOnlyCurrentBlock() throws Exception {
        try (Pair pair = new Pair(temp)) {
            byte[] bytes = new byte[BLOCK_BYTES + 19];
            new java.util.Random(71).nextBytes(bytes);
            Path file = Files.write(temp.resolve("between.bin"), bytes);
            FakeRpc rpc = pair.right.rpc;
            CountDownLatch firstRead = new CountDownLatch(1);
            rpc.blockRelease = new CountDownLatch(1);
            rpc.blockEntered = firstRead;
            UUID id = pair.left.transfer.send(pair.right.peer, file).toCompletableFuture().get(10, TimeUnit.SECONDS);
            assertTrue(firstRead.await(10, TimeUnit.SECONDS));
            // Block zero has been served. Replace the sender before the next request.
            pair.left.transfer.close();
            Endpoint sender = new Endpoint(temp.resolve("left"), pair.left.peer.id(), pair.left.store);
            try {
                sender.rpc.remote = pair.right;
                sender.devices.other = pair.right.peer;
                sender.transfer.start();
                rpc.remote = sender;
                rpc.blockRelease.countDown();
                TransferView result = pair.right.transfer.await(id).toCompletableFuture().get(10, TimeUnit.SECONDS);
                assertEquals(TransferState.COMPLETED, result.state(), result.message());
                assertEquals(List.of(0, 1, 1), rpc.requested);
                assertEquals(2, rpc.manifests.get());
                assertEquals(bytes.length, result.networkBytes());
                assertArrayEquals(bytes, Files.readAllBytes(pair.right.download.resolve("between.bin")));
            } finally {
                rpc.blockRelease.countDown();
                sender.transfer.close();
            }
        }
    }

    @Test void changedRevisionStopsBeforeRetry() throws Exception {
        verifyStaleFailure(true);
    }

    @Test void secondStaleResponseStopsWithoutAnotherRefresh() throws Exception {
        verifyStaleFailure(false);
    }

    private void verifyStaleFailure(boolean change) throws Exception {
        try (Pair pair = new Pair(temp)) {
            Path source = Files.writeString(temp.resolve("shared.txt"), "original");
            SourceRef ref = new SourceRef(SourceKind.SHARE, UUID.randomUUID(), "test-only-token");
            pair.left.registry.register(SourceKind.SHARE, (peer, request) ->
                ref.equals(request) ? Optional.of(new SourcePath(source, null)) : Optional.empty());
            TransferService service = pair.right.transfer;
            Manifest m = service.manifest(pair.left.peer, ref).toCompletableFuture().get(10, TimeUnit.SECONDS);
            if (change) Files.writeString(source, "changed contents");
            else pair.right.rpc.alwaysStale = true;
            DownloadSpec spec = new DownloadSpec(UUID.randomUUID(), pair.left.peer, ref, m, pair.right.download,
                List.of(new FilePlan("shared.txt", "shared.txt", null, List.of())), false, TransferKind.RESOURCE);
            UUID id = service.download(spec).toCompletableFuture().get(10, TimeUnit.SECONDS);
            TransferView result = service.await(id).toCompletableFuture().get(10, TimeUnit.SECONDS);
            assertEquals(TransferState.FAILED, result.state());
            assertEquals(2, pair.right.rpc.manifests.get());
            assertEquals(change ? List.of(0) : List.of(0, 0), pair.right.rpc.requested);
            assertFalse(Files.exists(pair.right.download.resolve("shared.txt")));
        }
    }

    @Test void senderRestartRefreshesManifestAndKeepsVerifiedBlocks() throws Exception {
        try (Pair pair = new Pair(temp)) {
            byte[] bytes = new byte[BLOCK_BYTES + 19];
            new java.util.Random(73).nextBytes(bytes);
            Path file = Files.write(temp.resolve("restart.bin"), bytes);
            pair.right.rpc.failBlockIndex = 1;
            UUID id = pair.left.transfer.send(pair.right.peer, file).toCompletableFuture().get(10, TimeUnit.SECONDS);
            awaitState(pair.right.transfer, id, TransferState.INTERRUPTED);
            pair.left.transfer.close();
            Endpoint sender = new Endpoint(temp.resolve("left"), pair.left.peer.id(), pair.left.store);
            try {
                sender.rpc.remote = pair.right;
                sender.devices.other = pair.right.peer;
                pair.right.rpc.remote = sender;
                sender.transfer.start();
                pair.right.rpc.failBlockIndex = 0; // Re-requesting the verified block must fail.
                pair.right.transfer.control(id, Control.RESUME).toCompletableFuture().get(10, TimeUnit.SECONDS);
                TransferView result = pair.right.transfer.await(id).toCompletableFuture().get(10, TimeUnit.SECONDS);
                assertEquals(TransferState.COMPLETED, result.state(), result.message());
                assertEquals(bytes.length, result.networkBytes());
                assertArrayEquals(bytes, Files.readAllBytes(pair.right.download.resolve("restart.bin")));
            } finally {
                sender.transfer.close();
            }
        }
    }

    @Test void restartRetainsVerifiedBlockAndResumesSameTask() throws Exception {
        Pair pair = new Pair(temp);
        Endpoint replacement = null;
        try {
            byte[] content = new byte[BLOCK_BYTES * 101];
            new java.util.Random(53).nextBytes(content);
            Path source = temp.resolve("resume.bin");
            Files.write(source, content);
            pair.right.rpc.failBlockIndex = 1;
            UUID id = pair.left.transfer.send(pair.right.peer, source).toCompletableFuture().get(10, TimeUnit.SECONDS);
            awaitState(pair.right.transfer, id, TransferState.INTERRUPTED);
            long before = pair.right.transfer.transfers().stream().filter(v -> v.id().equals(id))
                .findFirst().orElseThrow().doneBytes();
            assertEquals(BLOCK_BYTES, before);
            pair.right.transfer.close();
            replacement = new Endpoint(temp.resolve("right"), pair.right.peer.id(), pair.right.store);
            replacement.rpc.remote = pair.left;
            replacement.devices.other = pair.left.peer;
            pair.left.rpc.remote = replacement;
            pair.left.devices.other = replacement.peer;
            replacement.transfer.start();
            replacement.transfer.control(id, Control.RESUME).toCompletableFuture().get(10, TimeUnit.SECONDS);
            TransferView done = replacement.transfer.await(id).toCompletableFuture().get(120, TimeUnit.SECONDS);
            assertEquals(TransferState.COMPLETED, done.state());
            assertEquals(content.length, done.networkBytes(), "first verified block was not re-requested");
            assertArrayEquals(content, Files.readAllBytes(replacement.download.resolve("resume.bin")));
        } finally {
            if (replacement != null) replacement.transfer.close();
            pair.close();
        }
    }

    @Test void cancelDoesNotCommitAndRemovesTaskTempFile() throws Exception {
        try (Pair pair = new Pair(temp)) {
            Path source = temp.resolve("cancel.bin");
            Files.write(source, new byte[BLOCK_BYTES + 1]);
            pair.right.rpc.blockEntered = new CountDownLatch(1);
            pair.right.rpc.blockRelease = new CountDownLatch(1);
            UUID id = pair.left.transfer.send(pair.right.peer, source).toCompletableFuture().get(10, TimeUnit.SECONDS);
            assertTrue(pair.right.rpc.blockEntered.await(10, TimeUnit.SECONDS));
            pair.right.transfer.control(id, Control.CANCEL).toCompletableFuture().get(10, TimeUnit.SECONDS);
            pair.right.rpc.blockRelease.countDown();
            assertEquals(TransferState.CANCELLED,
                pair.right.transfer.await(id).toCompletableFuture().get(10, TimeUnit.SECONDS).state());
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (System.nanoTime() < deadline) {
                try (var files = Files.list(pair.right.download)) {
                    if (files.findAny().isEmpty()) break;
                }
                Thread.sleep(20);
            }
            assertFalse(Files.exists(pair.right.download.resolve("cancel.bin")));
            try (var files = Files.list(pair.right.download)) {
                assertEquals(0, files.count());
            }
        }
    }

    @Test void concurrentDownloadsRespectConfiguredLimit() throws Exception {
        try (Pair pair = new Pair(temp)) {
            Path source = temp.resolve("shared.bin");
            Files.write(source, new byte[BLOCK_BYTES]);
            UUID sourceId = UUID.randomUUID();
            SourceRef ref = new SourceRef(SourceKind.SHARE, sourceId, "test-only-token");
            pair.left.registry.register(SourceKind.SHARE,
                (peer, request) -> peer.id().equals(pair.right.peer.id()) && request.equals(ref)
                    ? Optional.of(new SourcePath(source, null)) : Optional.empty());
            Manifest manifest = pair.right.transfer.manifest(pair.left.peer, ref).toCompletableFuture()
                .get(10, TimeUnit.SECONDS);
            pair.right.rpc.allBlockRelease = new CountDownLatch(1);
            List<UUID> ids = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                UUID id = UUID.randomUUID();
                ids.add(id);
                Path destination = pair.right.download.resolve("task-" + i);
                DownloadSpec spec = new DownloadSpec(id, pair.left.peer, ref, manifest, destination,
                    List.of(new FilePlan("shared.bin", "shared.bin", null, List.of())),
                    false, TransferKind.RESOURCE);
                pair.right.transfer.download(spec).toCompletableFuture().get(10, TimeUnit.SECONDS);
            }
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (System.nanoTime() < deadline && pair.right.rpc.activeBlocks.get() < 2) Thread.sleep(20);
            assertEquals(2, pair.right.rpc.activeBlocks.get());
            Thread.sleep(200);
            assertEquals(2, pair.right.rpc.maxActiveBlocks.get());
            pair.right.rpc.allBlockRelease.countDown();
            for (UUID id : ids)
                assertEquals(TransferState.COMPLETED,
                    pair.right.transfer.await(id).toCompletableFuture().get(20, TimeUnit.SECONDS).state());
        }
    }

    @Test void unauthorizedSourceAndTargetConflictNeverExposeOrOverwriteData() throws Exception {
        try (Pair pair = new Pair(temp)) {
            Path source = temp.resolve("private.txt");
            Files.writeString(source, "source content");
            UUID sourceId = UUID.randomUUID();
            SourceRef ref = new SourceRef(SourceKind.SHARE, sourceId, "test-only-token");
            pair.left.registry.register(SourceKind.SHARE,
                (peer, request) -> peer.id().equals(pair.right.peer.id()) && request.equals(ref)
                    ? Optional.of(new SourcePath(source, null)) : Optional.empty());
            Peer stranger = new Peer(UUID.randomUUID(), "stranger", "127.0.0.1", 45455);
            RpcFailure unauthorized = assertThrows(RpcFailure.class, () ->
                pair.left.router.handlers.get(Op.GET_MANIFEST).handle(
                    new RpcContext(UUID.randomUUID(), stranger),
                    pair.left.codec.encode(new ManifestRequest(ref))));
            assertEquals(ErrorCode.NOT_AUTHORIZED, unauthorized.code());
            Manifest manifest = pair.right.transfer.manifest(pair.left.peer, ref)
                .toCompletableFuture().get(10, TimeUnit.SECONDS);
            RpcFailure invalidPath = assertThrows(RpcFailure.class, () ->
                pair.left.router.handlers.get(Op.GET_BLOCK).handle(
                    new RpcContext(UUID.randomUUID(), pair.right.peer),
                    pair.left.codec.encode(new BlockRequest(ref, manifest.revision(), "../private.txt", 0))));
            assertEquals(ErrorCode.NOT_FOUND, invalidPath.code());
            Path target = pair.right.download.resolve("private.txt");
            Files.writeString(target, "local content");
            UUID id = UUID.randomUUID();
            DownloadSpec spec = new DownloadSpec(id, pair.left.peer, ref, manifest,
                pair.right.download, List.of(new FilePlan("private.txt", "private.txt", null, List.of())),
                false, TransferKind.RESOURCE);
            pair.right.transfer.download(spec).toCompletableFuture().get(10, TimeUnit.SECONDS);
            assertEquals(TransferState.CONFLICT,
                pair.right.transfer.await(id).toCompletableFuture().get(10, TimeUnit.SECONDS).state());
            assertEquals("local content", Files.readString(target));
        }
    }

    private static void awaitState(TransferService service, UUID id, TransferState expected) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            if (service.transfers().stream().anyMatch(v -> v.id().equals(id) && v.state() == expected)) return;
            Thread.sleep(20);
        }
        fail("Transfer never reached " + expected);
    }
    private static void awaitTask(TransferService service, UUID id) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            if (service.transfers().stream().anyMatch(v -> v.id().equals(id))) return;
            Thread.sleep(20);
        }
        fail("Transfer was not created");
    }

    private static final class Pair implements AutoCloseable {
        final Endpoint left;
        final Endpoint right;
        Pair(Path temp) throws IOException {
            left = new Endpoint(temp.resolve("left"), "left");
            right = new Endpoint(temp.resolve("right"), "right");
            left.rpc.remote = right;
            right.rpc.remote = left;
            left.devices.other = right.peer;
            right.devices.other = left.peer;
            left.transfer.start();
            right.transfer.start();
        }
        @Override public void close() {
            right.transfer.close();
            left.transfer.close();
        }
    }

    private static final class Endpoint {
        final Peer peer;
        final Path download;
        final FakeStore store;
        final FakeRouter router = new FakeRouter();
        final FakeRegistry registry = new FakeRegistry();
        final JsonCodec codec = new JsonCodec();
        final FakeDevices devices;
        final FakeRpc rpc = new FakeRpc(this);
        final TransferService transfer;
        Endpoint(Path root, String name) throws IOException {
            this(root, UUID.randomUUID(), new FakeStore());
        }
        Endpoint(Path root, UUID id, FakeStore store) throws IOException {
            this.peer = new Peer(id, id.toString(), "127.0.0.1", 45455);
            this.store = store;
            Files.createDirectories(root);
            download = root.resolve("downloads");
            Files.createDirectories(download);
            devices = new FakeDevices(peer.id(), download);
            transfer = TransferModule.create(rpc, router, codec, devices, registry, store,
                approval -> CompletableFuture.completedFuture(true), root);
        }
    }

    private static final class JsonCodec implements Codec {
        final Gson gson = new GsonBuilder().serializeNulls().create();
        @Override public String encode(Object value) { return gson.toJson(value); }
        @Override public <T> T decode(String json, Class<T> type) { return gson.fromJson(json, type); }
    }

    private static final class FakeRpc implements RpcClient {
        final Endpoint owner;
        volatile Endpoint remote;
        volatile boolean tamperBlock;
        volatile CountDownLatch blockEntered;
        volatile CountDownLatch blockRelease;
        volatile int failBlockIndex = -1;
        volatile boolean alwaysStale;
        final AtomicInteger manifests = new AtomicInteger();
        final List<Integer> requested = java.util.Collections.synchronizedList(new ArrayList<>());
        volatile CountDownLatch allBlockRelease;
        final AtomicInteger activeBlocks = new AtomicInteger();
        final AtomicInteger maxActiveBlocks = new AtomicInteger();
        FakeRpc(Endpoint owner) { this.owner = owner; }
        @Override public RpcReply call(Peer peer, Op op, String bodyJson) throws IOException {
            if (remote == null || !remote.peer.id().equals(peer.id())) throw new IOException("offline");
            if (op == Op.GET_MANIFEST) manifests.incrementAndGet();
            if (op == Op.GET_BLOCK) {
                BlockRequest request = owner.codec.decode(bodyJson, BlockRequest.class);
                requested.add(request.index());
                if (alwaysStale) throw new RpcFailure(ErrorCode.STALE_SOURCE, "cache evicted");
                if (request.index() == failBlockIndex) throw new IOException("simulated disconnect");
            }
            RpcHandler handler = remote.router.handlers.get(op);
            if (handler == null) throw new IOException("missing handler: " + op);
            RpcReply result = handler.handle(new RpcContext(UUID.randomUUID(), owner.peer), bodyJson);
            if (op == Op.GET_BLOCK) {
                if (allBlockRelease != null) {
                    int active = activeBlocks.incrementAndGet();
                    maxActiveBlocks.accumulateAndGet(active, Math::max);
                    try {
                        if (!allBlockRelease.await(10, TimeUnit.SECONDS)) throw new IOException("blocked");
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new IOException(ex);
                    } finally { activeBlocks.decrementAndGet(); }
                }
                if (blockEntered != null) {
                    CountDownLatch entered = blockEntered;
                    blockEntered = null;
                    entered.countDown();
                    try {
                        if (!blockRelease.await(10, TimeUnit.SECONDS)) throw new IOException("blocked");
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new IOException(ex);
                    }
                }
                if (tamperBlock) {
                    byte[] wrong = result.payload().clone();
                    wrong[0] ^= 1;
                    return new RpcReply(result.bodyJson(), wrong);
                }
            }
            return result;
        }
    }

    private static final class FakeRouter implements RpcRouter {
        final Map<Op, RpcHandler> handlers = new ConcurrentHashMap<>();
        @Override public void register(Op op, RpcHandler handler) {
            if (handlers.putIfAbsent(op, handler) != null) throw new IllegalStateException("duplicate op");
        }
    }

    private static final class FakeRegistry implements SourceRegistry {
        final Map<SourceKind, SourceResolver> resolvers = new ConcurrentHashMap<>();
        @Override public void register(SourceKind kind, SourceResolver resolver) {
            if (resolvers.putIfAbsent(kind, resolver) != null) throw new IllegalStateException("duplicate source");
        }
        @Override public Optional<SourcePath> resolve(Peer remote, SourceRef ref) throws IOException {
            SourceResolver resolver = resolvers.get(ref.kind());
            return resolver == null ? Optional.empty() : resolver.resolve(remote, ref);
        }
    }

    private static final class FakeDevices implements DeviceService {
        final UUID id;
        final Path download;
        volatile Peer other;
        FakeDevices(UUID id, Path download) { this.id = id; this.download = download; }
        @Override public UUID localId() { return id; }
        @Override public List<Peer> peers() { return other == null ? List.of() : List.of(other); }
        @Override public Optional<Peer> find(UUID id) { return other != null && other.id().equals(id) ? Optional.of(other) : Optional.empty(); }
        @Override public CompletionStage<Peer> connect(String host, int port) { throw new UnsupportedOperationException(); }
        @Override public CompletionStage<Boolean> sendText(Peer target, String text) { throw new UnsupportedOperationException(); }
        @Override public Settings settings() { return new Settings("test", download, 2, false); }
        @Override public CompletionStage<Void> updateSettings(Settings settings) { throw new UnsupportedOperationException(); }
    }

    private static final class FakeStore implements StateStore {
        volatile String failNamespace;
        final Map<String, Map<String, String>> state = new ConcurrentHashMap<>();
        final Map<UUID, HistoryItem> history = new ConcurrentHashMap<>();
        @Override public Optional<String> get(String ns, String key) {
            return Optional.ofNullable(state.getOrDefault(ns, Map.of()).get(key));
        }
        @Override public List<StoredEntry> list(String ns) {
            return state.getOrDefault(ns, Map.of()).entrySet().stream()
                .map(e -> new StoredEntry(e.getKey(), e.getValue())).toList();
        }
        @Override public void put(String ns, String key, String json) {
            if (ns.equals(failNamespace)) throw new IllegalStateException("模拟写入失败");
            state.computeIfAbsent(ns, ignored -> new ConcurrentHashMap<>()).put(key, json);
        }
        @Override public void remove(String ns, String key) {
            state.computeIfAbsent(ns, ignored -> new ConcurrentHashMap<>()).remove(key);
        }
        @Override public void upsertHistory(HistoryItem item) { history.put(item.id(), item); }
        @Override public List<HistoryItem> searchHistory(String query, int limit, int offset) { return new ArrayList<>(history.values()); }
        @Override public void close() {}
    }
}
