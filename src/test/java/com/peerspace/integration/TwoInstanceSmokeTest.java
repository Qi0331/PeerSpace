package com.peerspace.integration;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.peerspace.contract.ContractRules;
import com.peerspace.contract.Contracts;
import com.peerspace.contract.Contracts.AccessPurpose;
import com.peerspace.contract.Contracts.Approval;
import com.peerspace.contract.Contracts.ApprovalService;
import com.peerspace.contract.Contracts.DownloadSpec;
import com.peerspace.contract.Contracts.Entry;
import com.peerspace.contract.Contracts.EntryKind;
import com.peerspace.contract.Contracts.FilePlan;
import com.peerspace.contract.Contracts.HistoryItem;
import com.peerspace.contract.Contracts.HistoryKind;
import com.peerspace.contract.Contracts.Manifest;
import com.peerspace.contract.Contracts.Network;
import com.peerspace.contract.Contracts.Peer;
import com.peerspace.contract.Contracts.PreviewData;
import com.peerspace.contract.Contracts.PreviewKind;
import com.peerspace.contract.Contracts.PreviewService;
import com.peerspace.contract.Contracts.ResourceInfo;
import com.peerspace.contract.Contracts.ShareService;
import com.peerspace.contract.Contracts.SourceRef;
import com.peerspace.contract.Contracts.SourceRegistry;
import com.peerspace.contract.Contracts.StateStore;
import com.peerspace.contract.Contracts.SubscriptionView;
import com.peerspace.contract.Contracts.SyncService;
import com.peerspace.contract.Contracts.SyncState;
import com.peerspace.contract.Contracts.TransferKind;
import com.peerspace.contract.Contracts.TransferService;
import com.peerspace.contract.Contracts.TransferState;
import com.peerspace.contract.Contracts.TransferView;
import com.peerspace.network.NetworkModule;
import com.peerspace.network.SourceRegistryImpl;
import com.peerspace.persistence.PersistenceModule;
import com.peerspace.preview.PreviewModule;
import com.peerspace.resource.ShareModule;
import com.peerspace.sync.SyncModule;
import com.peerspace.transfer.TransferModule;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static com.peerspace.contract.Contracts.BLOCK_BYTES;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 同机双实例联调：真实 SQLite、真实 A/B/C/D 工厂、真实 TCP（关闭 UDP，手动 127.0.0.1）。
 *
 * <p>唯一的测试替身是审批服务（没有人操作 GUI 弹窗），它明确接受或拒绝；这不代表真实人工审批、
 * 双机广播或四机验收。
 */
class TwoInstanceSmokeTest {
    @TempDir Path temp;

    @Test void fourLoopbackInstancesKeepThreeRecipientsIndependent() throws Exception {
        List<Instance> nodes = new ArrayList<>();
        List<Integer> ports = new ArrayList<>();
        try {
            for (int i = 0; i < 4; i++) {
                int port = freePort();
                ports.add(port);
                var approval = new SwitchApproval();
                approval.accept = i != 2;
                Instance node = Instance.create(temp.resolve("node-" + i), "设备-" + i, port, approval);
                nodes.add(node);
                node.start();
            }
            Instance sender = nodes.getFirst();
            Path file = Files.writeString(temp.resolve("广播.txt"), "one to three");
            List<CompletableFuture<UUID>> submissions = new ArrayList<>();
            for (int i = 1; i < nodes.size(); i++) {
                Peer peer = sender.network.devices().connect("127.0.0.1", ports.get(i))
                        .toCompletableFuture().get(10, TimeUnit.SECONDS);
                nodes.get(i).network.devices().connect("127.0.0.1", ports.getFirst())
                        .toCompletableFuture().get(10, TimeUnit.SECONDS);
                submissions.add(sender.transfers.send(peer, file).toCompletableFuture());
            }
            var ids = new java.util.HashSet<UUID>();
            for (int i = 1; i < nodes.size(); i++) {
                UUID id = submissions.get(i - 1).get(15, TimeUnit.SECONDS);
                assertTrue(ids.add(id));
                TransferView view = sender.transfers.await(id).toCompletableFuture().get(45, TimeUnit.SECONDS);
                Path received = nodes.get(i).download.resolve(file.getFileName());
                if (i == 2) {
                    assertEquals(TransferState.REJECTED, view.state(), view.message());
                    assertTrue(Files.notExists(received));
                } else {
                    assertEquals(TransferState.COMPLETED, view.state(), view.message());
                    assertEquals(-1L, Files.mismatch(file, received));
                }
            }
            assertEquals(3, ids.size());
        } finally {
            for (Instance node : nodes) node.close();
        }
    }

    @Test void endToEndTransferSharePreviewAndSubscription() throws Exception {
        Path dirA = temp.resolve("a"), dirB = temp.resolve("b");
        var approvalA = new SwitchApproval();
        var approvalB = new SwitchApproval();
        int portA = freePort(), portB = freePort();
        Instance a = Instance.create(dirA, "设备-A", portA, approvalA);
        Instance b = Instance.create(dirB, "设备-B", portB, approvalB);
        try {
            a.start(); b.start();
            Peer peerB = a.network.devices().connect("127.0.0.1", portB).toCompletableFuture().get(10, TimeUnit.SECONDS);
            Peer peerA = b.network.devices().connect("127.0.0.1", portA).toCompletableFuture().get(10, TimeUnit.SECONDS);
            assertEquals(b.network.devices().localId(), peerB.id());
            assertEquals(a.network.devices().localId(), peerA.id());
            assertFalse(peerB.name().isBlank());

            // --- text: accepted, then rejected, both persisted -------------------------------
            assertTrue(a.network.devices().sendText(peerB, "中文文本 https://example.com\nclass A {}")
                    .toCompletableFuture().get(30, TimeUnit.SECONDS));
            awaitHistory(b.store, HistoryKind.TEXT, "ACCEPTED", "设备-B 必须保存接收历史");
            awaitHistory(a.store, HistoryKind.TEXT, "ACCEPTED", "设备-A 必须保存发送历史");
            approvalB.accept = false;
            assertFalse(a.network.devices().sendText(peerB, "拒绝我").toCompletableFuture().get(30, TimeUnit.SECONDS));
            approvalB.accept = true;
            awaitHistory(b.store, HistoryKind.TEXT, "REJECTED", "拒绝必须写入接收历史");

            // --- single file: real TCP, SHA-256 checked --------------------------------------
            Path quick = Files.writeString(temp.resolve("快速.txt"), "PeerSpace 单文件\n" + "x".repeat(4096), StandardCharsets.UTF_8);
            UUID sendId = a.transfers.send(peerB, quick).toCompletableFuture().get(30, TimeUnit.SECONDS);
            TransferView sent = a.transfers.await(sendId).toCompletableFuture().get(90, TimeUnit.SECONDS);
            assertEquals(TransferState.COMPLETED, sent.state(), sent.message());
            Path received = b.download.resolve("快速.txt");
            assertTrue(Files.isRegularFile(received), "接收端必须落盘: " + received);
            assertEquals(ContractRules.sha256(Files.readAllBytes(quick)), ContractRules.sha256(Files.readAllBytes(received)));

            // --- directory: nested, Chinese, empty file and empty directory -------------------
            Path tree = temp.resolve("资料 目录");
            Files.createDirectories(tree.resolve("子目录").resolve("空目录"));
            Files.writeString(tree.resolve("中文.txt"), "多级目录", StandardCharsets.UTF_8);
            Files.writeString(tree.resolve("子目录").resolve("note.java"), "class Note {}", StandardCharsets.UTF_8);
            Files.write(tree.resolve("empty.bin"), new byte[0]);
            UUID treeId = a.transfers.send(peerB, tree).toCompletableFuture().get(30, TimeUnit.SECONDS);
            assertEquals(TransferState.COMPLETED,
                    a.transfers.await(treeId).toCompletableFuture().get(90, TimeUnit.SECONDS).state());
            Path receivedTree = b.download.resolve("资料 目录");
            assertEquals("多级目录", Files.readString(receivedTree.resolve("中文.txt"), StandardCharsets.UTF_8));
            assertTrue(Files.isDirectory(receivedTree.resolve("子目录").resolve("空目录")));
            assertEquals(0, Files.size(receivedTree.resolve("empty.bin")));

            // --- share: publish, browse, authorize, download and preview ---------------------
            Path shared = temp.resolve("共享目录");
            Files.createDirectories(shared);
            Files.writeString(shared.resolve("readme.txt"), "共享文本内容", StandardCharsets.UTF_8);
            BufferedImage image = new BufferedImage(32, 24, BufferedImage.TYPE_INT_RGB);
            image.setRGB(1, 1, 0x3366cc);
            assertTrue(ImageIO.write(image, "png", shared.resolve("图片.png").toFile()));
            image.flush();
            ResourceInfo published = b.shares.publish(shared).toCompletableFuture().get(120, TimeUnit.SECONDS);
            List<ResourceInfo> browsed = a.shares.browse(peerB).toCompletableFuture().get(30, TimeUnit.SECONDS);
            assertEquals(1, browsed.size());
            assertEquals(published.id(), browsed.getFirst().id());

            SourceRef grant = a.shares.authorize(peerB, published.id(), AccessPurpose.DOWNLOAD)
                    .toCompletableFuture().get(30, TimeUnit.SECONDS);
            Manifest manifest = a.transfers.manifest(peerB, grant).toCompletableFuture().get(60, TimeUnit.SECONDS);
            List<FilePlan> plans = manifest.entries().stream().filter(e -> e.kind() == EntryKind.FILE)
                    .map(e -> new FilePlan(e.path(), e.path(), null, List.of())).toList();
            Path sharedDownload = temp.resolve("共享下载");
            UUID downloadId = UUID.randomUUID();
            DownloadSpec spec = new DownloadSpec(downloadId, peerB, grant, manifest, sharedDownload, plans,
                    true, TransferKind.RESOURCE);
            assertEquals(downloadId, a.transfers.download(spec).toCompletableFuture().get(30, TimeUnit.SECONDS));
            assertEquals(TransferState.COMPLETED,
                    a.transfers.await(downloadId).toCompletableFuture().get(90, TimeUnit.SECONDS).state());
            assertEquals("共享文本内容", Files.readString(sharedDownload.resolve("readme.txt"), StandardCharsets.UTF_8));

            PreviewData textPreview = a.preview.remote(peerB, grant, "readme.txt").toCompletableFuture()
                    .get(30, TimeUnit.SECONDS);
            assertEquals(PreviewKind.TEXT_UTF8, textPreview.meta().kind());
            assertTrue(new String(textPreview.bytes(), StandardCharsets.UTF_8).contains("共享文本内容"));
            PreviewData imagePreview = a.preview.remote(peerB, grant, "图片.png").toCompletableFuture()
                    .get(30, TimeUnit.SECONDS);
            assertEquals(PreviewKind.IMAGE_PNG, imagePreview.meta().kind());
            assertTrue(imagePreview.bytes().length > 0);

            // --- subscription: first sync, incremental block reuse, conflict, remote delete ---
            Path source = temp.resolve("订阅源");
            Files.createDirectories(source);
            Files.writeString(source.resolve("a.txt"), "v1", StandardCharsets.UTF_8);
            byte[] sampleFile = sampleFile((byte) 1, (byte) 2);
            Files.write(source.resolve("big.bin"), sampleFile);
            ResourceInfo subscriptionResource = b.shares.publish(source).toCompletableFuture().get(120, TimeUnit.SECONDS);
            Path localRoot = temp.resolve("订阅副本");
            final SyncService syncA = a.sync;
            UUID subscriptionId = a.sync.subscribe(peerB, subscriptionResource, localRoot, false)
                    .toCompletableFuture().get(30, TimeUnit.SECONDS);
            await(() -> stateOf(syncA, subscriptionId) == SyncState.UP_TO_DATE, 60,
                    "首次订阅同步未完成: " + a.sync.subscriptions());
            assertEquals("v1", Files.readString(localRoot.resolve("a.txt"), StandardCharsets.UTF_8));
            assertArrayEquals(sampleFile, Files.readAllBytes(localRoot.resolve("big.bin")));

            final ShareService sharesA = a.shares;
            var overlap = assertThrows(java.util.concurrent.ExecutionException.class, () ->
                    sharesA.publish(localRoot.resolve("a.txt")).toCompletableFuture().get(30, TimeUnit.SECONDS));
            assertTrue(overlap.getCause().getMessage().contains("重叠"));
            Path publishedRoot = Files.createDirectory(temp.resolve("独立发布"));
            var own = sharesA.publish(Files.writeString(publishedRoot.resolve("local.txt"), "local")).toCompletableFuture().get(30, TimeUnit.SECONDS);
            var reverse = assertThrows(java.util.concurrent.ExecutionException.class, () ->
                    syncA.subscribe(peerB, subscriptionResource, publishedRoot, false)
                            .toCompletableFuture().get(30, TimeUnit.SECONDS));
            assertTrue(reverse.getCause().getMessage().contains("重叠"));
            sharesA.unpublish(own.id()).toCompletableFuture().get(30, TimeUnit.SECONDS);
            assertEquals(1, syncA.subscriptions().size());

            byte[] changed = sampleFile((byte) 1, (byte) 9);
            Files.write(source.resolve("big.bin"), changed);
            // UP_TO_DATE becomes visible before the initial history write releases the
            // per-subscription guard. A check during that window is coalesced, and
            // retry explicitly here to exercise the manual action before the next poll.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            do {
                syncA.check(subscriptionId).toCompletableFuture().get(60, TimeUnit.SECONDS);
                if (stateOf(syncA, subscriptionId) != SyncState.UP_TO_DATE) break;
                Thread.sleep(50);
            } while (System.nanoTime() < deadline);
            assertEquals(SyncState.UPDATE_AVAILABLE, stateOf(syncA, subscriptionId),
                    () -> "手动检查必须只标记更新: " + syncA.subscriptions());
            assertArrayEquals(sampleFile, Files.readAllBytes(localRoot.resolve("big.bin")),
                    "手动检查不能提前下载新内容");
            a.sync.sync(subscriptionId).toCompletableFuture().get(90, TimeUnit.SECONDS);
            await(() -> stateOf(syncA, subscriptionId) == SyncState.UP_TO_DATE, 30,
                    "手动同步未完成: " + syncA.subscriptions());
            assertArrayEquals(changed, Files.readAllBytes(localRoot.resolve("big.bin")));
            TransferView incremental = a.transfers.transfers().stream()
                    .filter(v -> v.kind() == TransferKind.SUBSCRIPTION && v.state() == TransferState.COMPLETED)
                    .min(java.util.Comparator.comparingLong(TransferView::networkBytes)).orElse(null);
            assertNotNull(incremental);
            assertEquals((long) BLOCK_BYTES, incremental.networkBytes(),
                    "只应传输变化的块，实际 " + incremental.networkBytes());

            // local edit + remote edit -> conflict, local copy preserved and not downloaded
            Files.writeString(localRoot.resolve("a.txt"), "本地修改", StandardCharsets.UTF_8);
            Files.writeString(source.resolve("a.txt"), "远端修改", StandardCharsets.UTF_8);
            a.sync.check(subscriptionId).toCompletableFuture().get(60, TimeUnit.SECONDS);
            await(() -> stateOf(syncA, subscriptionId) == SyncState.CONFLICT, 30,
                    "本地修改必须标记冲突: " + syncA.subscriptions());
            assertEquals("本地修改", Files.readString(localRoot.resolve("a.txt"), StandardCharsets.UTF_8));

            // remote deletion keeps the local copy
            Files.delete(source.resolve("a.txt"));
            a.sync.check(subscriptionId).toCompletableFuture().get(60, TimeUnit.SECONDS);
            assertEquals("本地修改", Files.readString(localRoot.resolve("a.txt"), StandardCharsets.UTF_8));

            // --- restart: history, settings, publications and subscriptions survive -------------
            var preferences = new Contracts.Settings("设备-A", dirA.resolve("新目录").toAbsolutePath(), 3, true);
            a.network.devices().updateSettings(preferences).toCompletableFuture().get(10, TimeUnit.SECONDS);
            a.close(); b.close();
            a = Instance.reopen(dirA, "不应覆盖已存名称", portA, approvalA);
            b = Instance.reopen(dirB, "设备-B", portB, approvalB);
            a.start(); b.start();
            assertEquals("设备-A", a.network.devices().settings().deviceName());
            assertEquals(preferences, a.network.devices().settings());
            assertFalse(a.store.searchHistory("", 200, 0).isEmpty(), "重启后历史必须仍在");
            assertTrue(b.shares.localResources().stream().anyMatch(r -> r.id().equals(published.id())),
                    "重启后发布必须恢复");
            assertEquals(subscriptionId, a.sync.subscriptions().getFirst().id(), "重启后订阅必须恢复");
            Peer peerB2 = a.network.devices().connect("127.0.0.1", portB).toCompletableFuture().get(10, TimeUnit.SECONDS);
            assertNotNull(peerB2);

            // --- unsubscribe keeps files; unpublish revokes the old token ---------------------
            b.shares.unpublish(subscriptionResource.id()).toCompletableFuture().get(30, TimeUnit.SECONDS);
            a.sync.check(subscriptionId).toCompletableFuture().get(30, TimeUnit.SECONDS);
            assertEquals(SyncState.ERROR, a.sync.subscriptions().getFirst().state());
            assertTrue(a.sync.subscriptions().getFirst().message().contains("授权"));
            a.sync.unsubscribe(subscriptionId).toCompletableFuture().get(30, TimeUnit.SECONDS);
            assertTrue(a.sync.subscriptions().isEmpty());
            assertTrue(Files.isRegularFile(localRoot.resolve("big.bin")), "取消订阅必须保留已下载文件");
            assertTrue(a.store.get("sync.baselines", subscriptionId.toString()).isEmpty());

            b.shares.unpublish(published.id()).toCompletableFuture().get(30, TimeUnit.SECONDS);
            final TransferService transfersA = a.transfers;
            var failure = assertThrows(java.util.concurrent.ExecutionException.class,
                    () -> transfersA.manifest(peerB2, grant).toCompletableFuture().get(30, TimeUnit.SECONDS));
            assertTrue(failure.getCause() instanceof Contracts.RpcFailure, "取消发布后旧 token 必须被拒绝");
        } finally {
            a.close();
            b.close();
        }
    }

    // ------------------------------------------------------------------ fixtures

    static final class SwitchApproval implements ApprovalService {
        volatile boolean accept = true;
        volatile int prompts;
        @Override public CompletionStage<Boolean> confirm(Approval approval) {
            prompts++;
            return CompletableFuture.completedFuture(accept);
        }
    }

    static final class Instance {
        final Path data;
        final Path download;
        final StateStore store;
        final Network network;
        final TransferService transfers;
        final ShareService shares;
        final PreviewService preview;
        final SyncService sync;

        private Instance(Path data, Path download, StateStore store, Network network, TransferService transfers,
                ShareService shares, PreviewService preview, SyncService sync) {
            this.data = data; this.download = download; this.store = store; this.network = network;
            this.transfers = transfers; this.shares = shares; this.preview = preview; this.sync = sync;
        }
        static Instance create(Path root, String name, int port, ApprovalService approval) {
            try {
                Path data = root.resolve("data");
                Path download = root.resolve("downloads");
                Files.createDirectories(data);
                Files.createDirectories(download);
                StateStore store = PersistenceModule.open(data.resolve("peerspace.db"));
                JsonObject settings = new JsonObject();
                settings.addProperty("deviceName", name);
                settings.addProperty("downloadDir", download.toAbsolutePath().toString());
                settings.addProperty("parallelism", 2);
                settings.addProperty("autoSyncDefault", false);
                if (store.get("net.settings", "self").isEmpty()) {
                store.put("net.settings", "self", settings.toString());
            }
                Network network = NetworkModule.create(store, approval, data, port, false);
                SourceRegistry sources = new SourceRegistryImpl();
                TransferService transfers = TransferModule.create(network.rpc(), network.router(), network.codec(),
                        network.devices(), sources, store, approval, data);
                ShareService shares = ShareModule.create(network.rpc(), network.router(), network.codec(),
                        network.devices(), transfers, sources, store, approval);
                PreviewService preview = PreviewModule.create(network.rpc(), network.router(), network.codec(), sources);
                SyncService sync = SyncModule.create(network.devices(), transfers, shares, network.codec(), store);
                return new Instance(data, download, store, network, transfers, shares, preview, sync);
            } catch (IOException error) {
                throw new IllegalStateException("Cannot create instance " + name, error);
            }
        }
        static Instance reopen(Path root, String name, int port, ApprovalService approval) {
            return create(root, name, port, approval);
        }
        void start() throws IOException {
            shares.start();
            transfers.start();
            network.start();
            sync.start();
        }
        void close() {
            try { sync.close(); } catch (RuntimeException ignored) { }
            try { preview.close(); } catch (RuntimeException ignored) { }
            try { shares.close(); } catch (RuntimeException ignored) { }
            try { transfers.close(); } catch (RuntimeException ignored) { }
            try { network.close(); } catch (RuntimeException ignored) { }
            try { store.close(); } catch (RuntimeException ignored) { }
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) { return socket.getLocalPort(); }
    }
    private static SyncState stateOf(SyncService sync, UUID id) {
        return sync.subscriptions().stream().filter(v -> v.id().equals(id)).findFirst()
                .map(SubscriptionView::state).orElse(null);
    }
    private static TransferView lastTask(TransferService transfers, TransferKind kind) {
        return transfers.transfers().stream().filter(v -> v.kind() == kind).reduce((first, second) -> second).orElse(null);
    }
    private static void await(BooleanSupplier condition, long seconds, String message) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) return;
            Thread.sleep(50L);
        }
        fail(message);
    }
    private static void awaitHistory(StateStore store, HistoryKind kind, String state, String message) throws Exception {
        await(() -> store.searchHistory("", 200, 0).stream()
                .anyMatch(h -> h.kind() == kind && state.equals(h.state())), 20, message);
    }
    private static byte[] sampleFile(byte first, byte second) {
        byte[] data = new byte[16 * BLOCK_BYTES];
        java.util.Arrays.fill(data, 0, BLOCK_BYTES, first);
        java.util.Arrays.fill(data, BLOCK_BYTES, 2 * BLOCK_BYTES, second);
        return data;
    }
}
