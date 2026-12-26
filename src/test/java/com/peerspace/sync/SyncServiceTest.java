package com.peerspace.sync;

import static com.peerspace.contract.Contracts.BLOCK_BYTES;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.peerspace.contract.ContractRules;
import com.peerspace.contract.Contracts.AccessPurpose;
import com.peerspace.contract.Contracts.Codec;
import com.peerspace.contract.Contracts.Control;
import com.peerspace.contract.Contracts.DeviceService;
import com.peerspace.contract.Contracts.Direction;
import com.peerspace.contract.Contracts.DownloadSpec;
import com.peerspace.contract.Contracts.Entry;
import com.peerspace.contract.Contracts.EntryKind;
import com.peerspace.contract.Contracts.FilePlan;
import com.peerspace.contract.Contracts.HistoryItem;
import com.peerspace.contract.Contracts.HistoryKind;
import com.peerspace.contract.Contracts.Manifest;
import com.peerspace.contract.Contracts.Peer;
import com.peerspace.contract.Contracts.ResourceInfo;
import com.peerspace.contract.Contracts.Settings;
import com.peerspace.contract.Contracts.ShareService;
import com.peerspace.contract.Contracts.SourceKind;
import com.peerspace.contract.Contracts.SourceRef;
import com.peerspace.contract.Contracts.StateStore;
import com.peerspace.contract.Contracts.SyncService;
import com.peerspace.contract.Contracts.SyncState;
import com.peerspace.contract.Contracts.TransferKind;
import com.peerspace.contract.Contracts.TransferService;
import com.peerspace.contract.Contracts.TransferState;
import com.peerspace.contract.Contracts.TransferView;
import com.peerspace.persistence.PersistenceModule;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * M2：订阅服务编排（C）。
 * 用实现公共接口的测试替身（仅 test 目录）驱动，真实 SQLite 持久化，真实文件落盘。
 */
class SyncServiceTest {

    private static final UUID LOCAL_ID = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
    private static final UUID PEER_ID = UUID.fromString("00000000-0000-0000-0000-0000000000bb");
    private static final UUID RESOURCE_ID = UUID.fromString("00000000-0000-0000-0000-0000000000cc");
    private static final Peer PEER = new Peer(PEER_ID, "笔记本-B", "127.0.0.1", 45455);

    @TempDir
    Path temp;

    private StateStore store;
    private FakeDevices devices;
    private FakeTransfers transfers;
    private FakeShares shares;
    private SyncService service;

    @AfterEach
    void tearDown() {
        if (service != null) {
            service.close();
        }
        if (store != null) {
            store.close();
        }
    }

    private void boot() {
        store = PersistenceModule.open(temp.resolve("db").resolve("peerspace.db"));
        devices = new FakeDevices();
        transfers = new FakeTransfers();
        shares = new FakeShares();
        service = SyncModule.create(devices, transfers, shares, new GsonCodec(), store);
    }

    private static ResourceInfo resource() {
        return new ResourceInfo(RESOURCE_ID, "资料", true, 0L, 0L);
    }

    private SyncState stateOf(UUID id) {
        return service.subscriptions().stream().filter(v -> v.id().equals(id)).findFirst()
                .orElseThrow(() -> new AssertionError("订阅不存在: " + id)).state();
    }

    private void awaitState(UUID id, SyncState expected) throws Exception {
        long deadline = System.currentTimeMillis() + 15_000L;
        while (System.currentTimeMillis() < deadline) {
            if (stateOf(id) == expected) {
                return;
            }
            Thread.sleep(40L);
        }
        fail("订阅未在超时内到达 " + expected + "，当前状态: " + service.subscriptions());
    }

    /**
     * 重复触发直到到达期望状态。
     *
     * <p>首次同步在后台线程执行时，新的 {@code check}/{@code sync} 会被"每订阅单任务"规则合并，
     * 立即返回而不改变状态。因此断言前必须重试触发，否则在高负载下会读到旧状态（曾导致合体构建偶发失败）。
     */
    private void triggerUntil(UUID id, SyncState expected, java.util.function.Consumer<UUID> trigger)
            throws Exception {
        long deadline = System.currentTimeMillis() + 20_000L;
        while (System.currentTimeMillis() < deadline) {
            trigger.accept(id);
            if (stateOf(id) == expected) {
                return;
            }
            Thread.sleep(100L);
        }
        fail("在超时内未到达 " + expected + "，当前状态: " + stateOf(id));
    }

    // UP_TO_DATE is visible before the initial sync finishes persisting its history.
    // Retry only a completed, coalesced trigger. Never enqueue a second live download.
    private CompletableFuture<Void> startGatedSync(UUID id, CountDownLatch entered) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        CompletableFuture<Void> running = service.sync(id).toCompletableFuture();
        while (!entered.await(20, TimeUnit.MILLISECONDS)) {
            if (System.nanoTime() >= deadline) {
                fail("下载应已开始，当前订阅：" + service.subscriptions());
            }
            if (running.isDone()) {
                running.join();
                assertEquals(SyncState.UP_TO_DATE, stateOf(id));
                running = service.sync(id).toCompletableFuture();
            }
        }
        return running;
    }

    private void checkNow(UUID id) {
        service.check(id).toCompletableFuture().orTimeout(15, TimeUnit.SECONDS).join();
    }

    private void syncNow(UUID id) {
        service.sync(id).toCompletableFuture().orTimeout(15, TimeUnit.SECONDS).join();
    }

    private static byte[] twoBlocks(byte first, byte second) {
        byte[] data = new byte[2 * BLOCK_BYTES];
        for (int i = 0; i < BLOCK_BYTES; i++) {
            data[i] = first;
        }
        for (int i = BLOCK_BYTES; i < data.length; i++) {
            data[i] = second;
        }
        return data;
    }

    // ------------------------------------------------------------------ 用例

    @Test
    void subscribePerformsFirstSyncStoresBaselineAndHistory() throws Exception {
        boot();
        transfers.setRemote("rev-1", Map.of("a.txt", "你好，PeerSpace".getBytes(UTF_8)));
        Path root = temp.resolve("订阅目录");

        UUID id = service.subscribe(PEER, resource(), root, false).toCompletableFuture().get(15, TimeUnit.SECONDS);

        awaitState(id, SyncState.UP_TO_DATE);
        assertTrue(Files.isRegularFile(root.resolve("a.txt")), "首次同步必须落盘");
        assertEquals(1, transfers.specs.size());
        assertEquals(TransferKind.SUBSCRIPTION, transfers.specs.get(0).kind());
        assertTrue(store.get("sync.baselines", id.toString()).isPresent(), "首传后必须保存基线");
        assertTrue(store.get("sync.subscriptions", id.toString()).isPresent(), "订阅必须持久化");

        List<HistoryItem> history = store.searchHistory("", 200, 0);
        assertEquals(1, history.size(), "一轮同步写一条 SYNC 历史");
        assertEquals(HistoryKind.SYNC, history.get(0).kind());
        assertEquals(Direction.RECEIVE, history.get(0).direction());
        assertEquals("资料", history.get(0).title());
    }

    @Test
    void manualCheckOnlyMarksUpdateAvailableWithoutDownloading() throws Exception {
        boot();
        transfers.setRemote("rev-1", Map.of("a.txt", "v1".getBytes(UTF_8)));
        Path root = temp.resolve("订阅目录");
        UUID id = service.subscribe(PEER, resource(), root, false).toCompletableFuture().get(15, TimeUnit.SECONDS);
        awaitState(id, SyncState.UP_TO_DATE);

        transfers.setRemote("rev-2", Map.of("a.txt", "v2".getBytes(UTF_8)));
        triggerUntil(id, SyncState.UPDATE_AVAILABLE, this::checkNow);
        assertEquals(1, transfers.specs.size(), "手动模式下自动检查不得下载");
        assertEquals("v1", Files.readString(root.resolve("a.txt")));
    }

    @Test
    void manualSyncReusesUnchangedBlocks() throws Exception {
        boot();
        byte[] version1 = twoBlocks((byte) 1, (byte) 2);
        byte[] version2 = twoBlocks((byte) 1, (byte) 9);
        transfers.setRemote("rev-1", Map.of("big.bin", version1));
        Path root = temp.resolve("订阅目录");
        UUID id = service.subscribe(PEER, resource(), root, false).toCompletableFuture().get(15, TimeUnit.SECONDS);
        awaitState(id, SyncState.UP_TO_DATE);

        transfers.setRemote("rev-2", Map.of("big.bin", version2));
        triggerUntil(id, SyncState.UPDATE_AVAILABLE, this::checkNow);
        triggerUntil(id, SyncState.UP_TO_DATE, this::syncNow);

        assertEquals(2, transfers.specs.size());
        DownloadSpec spec = transfers.specs.get(1);
        assertEquals(1, spec.files().size());
        FilePlan plan = spec.files().get(0);
        assertEquals("big.bin", plan.remotePath());
        assertEquals(List.of(0), plan.reuseBlocks(), "只有第二个块变化，应复用块 0");
        assertEquals(ContractRules.sha256(version1), plan.baseSha256(), "base 必须等于当前本地内容");
        assertArrayEquals(version2, Files.readAllBytes(root.resolve("big.bin")));
        assertEquals(SyncState.UP_TO_DATE, stateOf(id));
    }

    @Test
    void localModificationBecomesConflictAndIsNeverOverwritten() throws Exception {
        boot();
        transfers.setRemote("rev-1", Map.of("note.txt", "v1".getBytes(UTF_8)));
        Path root = temp.resolve("订阅目录");
        UUID id = service.subscribe(PEER, resource(), root, false).toCompletableFuture().get(15, TimeUnit.SECONDS);
        awaitState(id, SyncState.UP_TO_DATE);

        Files.writeString(root.resolve("note.txt"), "我的本地修改", UTF_8);
        transfers.setRemote("rev-2", Map.of("note.txt", "v2".getBytes(UTF_8)));
        triggerUntil(id, SyncState.CONFLICT, this::checkNow);
        assertEquals(1, transfers.specs.size(), "冲突文件不得进入下载");
        assertEquals("我的本地修改", Files.readString(root.resolve("note.txt"), UTF_8));
        assertTrue(service.subscriptions().get(0).message().contains("note.txt"), "冲突提示应包含具体文件名");
        long firstCount = store.searchHistory("", 200, 0).stream().filter(h -> "CONFLICT".equals(h.state())).count();
        assertEquals(1, firstCount);
        // 连续重复检查同一版本、同一冲突文件时，应合并更新原记录而不是重复刷屏历史。
        checkNow(id);
        checkNow(id);
        assertEquals(1, store.searchHistory("", 200, 0).stream().filter(h -> "CONFLICT".equals(h.state())).count());
        // 冲突解除后若再次发生冲突，应记录新的历史条目。
        Files.delete(root.resolve("note.txt"));
        triggerUntil(id, SyncState.UP_TO_DATE, this::syncNow);
        Files.writeString(root.resolve("note.txt"), "二次本地修改", UTF_8);
        transfers.setRemote("rev-3", Map.of("note.txt", "v3".getBytes(UTF_8)));
        triggerUntil(id, SyncState.CONFLICT, this::checkNow);
        assertEquals(2, store.searchHistory("", 200, 0).stream().filter(h -> "CONFLICT".equals(h.state())).count());
    }

    @Test
    void offlinePeerMarksOfflineWithoutDownloading() throws Exception {
        boot();
        transfers.setRemote("rev-1", Map.of("a.txt", "v1".getBytes(UTF_8)));
        Path root = temp.resolve("订阅目录");
        UUID id = service.subscribe(PEER, resource(), root, false).toCompletableFuture().get(15, TimeUnit.SECONDS);
        awaitState(id, SyncState.UP_TO_DATE);

        devices.peer = null;
        triggerUntil(id, SyncState.OFFLINE, this::checkNow);
        assertEquals(1, transfers.specs.size());
    }

    @Test
    void unsubscribeRemovesRecordsButKeepsDownloadedFiles() throws Exception {
        boot();
        transfers.setRemote("rev-1", Map.of("a.txt", "v1".getBytes(UTF_8)));
        Path root = temp.resolve("订阅目录");
        UUID id = service.subscribe(PEER, resource(), root, false).toCompletableFuture().get(15, TimeUnit.SECONDS);
        awaitState(id, SyncState.UP_TO_DATE);

        service.setAutoUpdate(id, true).toCompletableFuture().get(15, TimeUnit.SECONDS);
        assertTrue(service.subscriptions().get(0).autoUpdate());
        service.unsubscribe(id).toCompletableFuture().get(15, TimeUnit.SECONDS);

        assertTrue(service.subscriptions().isEmpty());
        assertTrue(store.get("sync.subscriptions", id.toString()).isEmpty(), "取消订阅必须清除关系");
        assertTrue(store.get("sync.baselines", id.toString()).isEmpty(), "取消订阅必须清除基线");
        assertTrue(Files.isRegularFile(root.resolve("a.txt")), "取消订阅必须保留已落盘文件");
    }

    @Test
    void subscriptionRootsMustNotOverlapInEitherDirection() throws Exception {
        boot();
        transfers.setRemote("rev", Map.of("a.txt", "first".getBytes(UTF_8)));
        Path root = temp.resolve("parent").resolve("child");
        UUID id = service.subscribe(PEER, resource(), root, false).toCompletableFuture().get(15, TimeUnit.SECONDS);
        awaitState(id, SyncState.UP_TO_DATE);
        for (Path other : List.of(root, root.getParent(), root.resolve("nested"))) {
            var failure = assertThrows(java.util.concurrent.ExecutionException.class, () ->
                    service.subscribe(PEER, resource(), other, false).toCompletableFuture().get(15, TimeUnit.SECONDS));
            assertTrue(failure.getCause().getMessage().contains("重叠"));
        }
        assertEquals(1, service.subscriptions().size());
        assertEquals(1, transfers.specs.size());
    }

    @Test
    void restoredLiveTaskIsResumedWithoutStartingAnotherWriter() throws Exception {
        boot();
        UUID id = UUID.randomUUID(), task = UUID.randomUUID();
        Path root = temp.resolve("恢复");
        var record = new SubscriptionRecord(id, PEER_ID, RESOURCE_ID, "local-test", root.toString(),
                "资料", false, 0L, SyncState.SYNCING, task, "rev");
        store.put("sync.subscriptions", id.toString(), new GsonCodec().encode(record));
        transfers.setRemote("rev", Map.of("a.txt", "data".getBytes(UTF_8)));
        transfers.restored = new TransferView(task, TransferKind.SUBSCRIPTION, Direction.RECEIVE,
                PEER_ID, "资料", TransferState.INTERRUPTED, 0L, 4L, 0L, 0L, "");
        service.start();
        checkNow(id);
        assertTrue(transfers.controls.isEmpty());
        syncNow(id);
        assertEquals(List.of(Control.RESUME), transfers.controls);
        assertTrue(transfers.specs.isEmpty());
        assertEquals(task, new GsonCodec().decode(store.get("sync.subscriptions", id.toString()).orElseThrow(),
                SubscriptionRecord.class).activeTaskId());
    }

    @Test
    void subscriptionsSurviveRestart() throws Exception {
        boot();
        transfers.setRemote("rev-1", Map.of("a.txt", "v1".getBytes(UTF_8)));
        UUID id = service.subscribe(PEER, resource(), temp.resolve("订阅目录"), true).toCompletableFuture()
                .get(15, TimeUnit.SECONDS);
        awaitState(id, SyncState.UP_TO_DATE);

        service.close();
        SyncService restarted = SyncModule.create(devices, transfers, shares, new GsonCodec(), store);
        service = restarted;
        restarted.start();

        assertEquals(1, restarted.subscriptions().size(), "重启后订阅必须仍在");
        assertEquals(id, restarted.subscriptions().get(0).id());
        assertTrue(restarted.subscriptions().get(0).autoUpdate());
        assertEquals(SyncState.UP_TO_DATE, restarted.subscriptions().get(0).state());
    }

    @Test
    void unsubscribeCancelsRunningTaskAndDoesNotResurrectRecord() throws Exception {
        boot();
        transfers.setRemote("rev-1", Map.of("big.bin", twoBlocks((byte) 1, (byte) 2)));
        Path root = temp.resolve("订阅目录");
        UUID id = service.subscribe(PEER, resource(), root, false).toCompletableFuture().get(15, TimeUnit.SECONDS);
        awaitState(id, SyncState.UP_TO_DATE);

        // 让下一次下载卡在中途，制造"任务进行中"的真实窗口
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        transfers.gate(entered, release);
        transfers.setRemote("rev-2", Map.of("big.bin", twoBlocks((byte) 1, (byte) 3)));
        CompletableFuture<Void> running = startGatedSync(id, entered);

        service.unsubscribe(id).toCompletableFuture().get(15, TimeUnit.SECONDS);
        release.countDown();
        running.get(15, TimeUnit.SECONDS);

        assertTrue(transfers.controls.contains(Control.CANCEL), "取消订阅必须先取消运行中的任务");
        assertTrue(store.get("sync.subscriptions", id.toString()).isEmpty(), "后台线程不得把已删除的订阅写回");
        assertTrue(store.get("sync.baselines", id.toString()).isEmpty());
        assertTrue(service.subscriptions().isEmpty());
    }

    /** 取消失败且任务仍在运行时，必须保留订阅和任务关系，而不是静默清理。 */
    @Test
    void unsubscribeKeepsRelationshipWhenCancellationFails() throws Exception {
        boot();
        transfers.setRemote("rev-1", Map.of("big.bin", twoBlocks((byte) 1, (byte) 2)));
        Path root = temp.resolve("订阅目录");
        UUID id = service.subscribe(PEER, resource(), root, false).toCompletableFuture().get(15, TimeUnit.SECONDS);
        awaitState(id, SyncState.UP_TO_DATE);

        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        transfers.gate(entered, release);
        transfers.setRemote("rev-2", Map.of("big.bin", twoBlocks((byte) 1, (byte) 3)));
        CompletableFuture<Void> running = startGatedSync(id, entered);

        transfers.failControl = true;
        assertThrows(java.util.concurrent.ExecutionException.class,
                () -> service.unsubscribe(id).toCompletableFuture().get(10, TimeUnit.SECONDS));
        assertTrue(service.subscriptions().stream().anyMatch(v -> v.id().equals(id)),
                "取消失败时不得丢失订阅关系");
        assertTrue(store.get("sync.subscriptions", id.toString()).isPresent(), "取消失败时保留持久关系");
        assertTrue(store.get("sync.baselines", id.toString()).isPresent(), "取消失败时保留基线");

        transfers.failControl = false;
        release.countDown();
        running.get(15, TimeUnit.SECONDS);
        service.unsubscribe(id).toCompletableFuture().get(15, TimeUnit.SECONDS);
        assertTrue(service.subscriptions().isEmpty());
        assertTrue(store.get("sync.subscriptions", id.toString()).isEmpty());
        assertTrue(Files.isRegularFile(root.resolve("big.bin")), "取消订阅必须保留已落盘文件");
    }

    /**
     * 取消订阅必须压过"后台线程的迟到写回"：把 subscriptions 命名空间的 put 人为延迟，
     * 就会在"同步刚启动"和"用户点取消"之间制造一个写回窗口。若不处理，取消成功后
     * 记录会被写回，重启时出现幽灵订阅。
     */
    @Test
    void unsubscribeWinsAgainstLateBackgroundPersist() throws Exception {
        StateStore real = PersistenceModule.open(temp.resolve("slow").resolve("peerspace.db"));
        StateStore slow = new SlowPutStore(real);
        devices = new FakeDevices();
        transfers = new FakeTransfers();
        shares = new FakeShares();
        service = SyncModule.create(devices, transfers, shares, new GsonCodec(), slow);

        transfers.setRemote("rev-1", Map.of("big.bin", twoBlocks((byte) 1, (byte) 2)));
        Path root = temp.resolve("慢订阅");
        UUID id = service.subscribe(PEER, resource(), root, false).toCompletableFuture().get(15, TimeUnit.SECONDS);
        awaitState(id, SyncState.UP_TO_DATE);

        transfers.setRemote("rev-2", Map.of("big.bin", twoBlocks((byte) 1, (byte) 3)));
        service.sync(id);                       // 不等它结束
        Thread.sleep(120L);                     // 让收尾进入"延迟写回"
        service.unsubscribe(id).toCompletableFuture().get(15, TimeUnit.SECONDS);
        Thread.sleep(600L);                     // 等延迟的写回落地

        assertTrue(real.get("sync.subscriptions", id.toString()).isEmpty(),
                "取消订阅成功后，记录不得被后台线程写回（幽灵订阅）");
        assertTrue(real.get("sync.baselines", id.toString()).isEmpty(), "基线与订阅一起清除");
        assertTrue(service.subscriptions().isEmpty(), "内存快照也必须为空");
        real.close();
    }

    /** 只把 sync.subscriptions 的写入延迟 300ms，用来放大"删除 vs 写回"的竞态窗口。 */
    private static final class SlowPutStore implements StateStore {
        private final StateStore delegate;

        SlowPutStore(StateStore delegate) {
            this.delegate = delegate;
        }

        @Override
        public java.util.Optional<String> get(String namespace, String key) {
            return delegate.get(namespace, key);
        }

        @Override
        public java.util.List<com.peerspace.contract.Contracts.StoredEntry> list(String namespace) {
            return delegate.list(namespace);
        }

        @Override
        public void put(String namespace, String key, String json) {
            if ("sync.subscriptions".equals(namespace)) {
                try {
                    Thread.sleep(300L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            delegate.put(namespace, key, json);
        }

        @Override
        public void remove(String namespace, String key) {
            delegate.remove(namespace, key);
        }

        @Override
        public void upsertHistory(HistoryItem item) {
            delegate.upsertHistory(item);
        }

        @Override
        public List<HistoryItem> searchHistory(String query, int limit, int offset) {
            return delegate.searchHistory(query, limit, offset);
        }

        @Override
        public void close() {
            delegate.close();
        }
    }

    @Test
    void offlineSubscriptionRecoversWhenPublisherReturns() throws Exception {
        boot();
        transfers.setRemote("rev-1", Map.of("a.txt", "v1".getBytes(UTF_8)));
        Path root = temp.resolve("订阅目录");
        UUID id = service.subscribe(PEER, resource(), root, false).toCompletableFuture().get(15, TimeUnit.SECONDS);
        awaitState(id, SyncState.UP_TO_DATE);

        // 发布者离线：只标 OFFLINE，不重试风暴
        devices.peer = null;
        triggerUntil(id, SyncState.OFFLINE, this::checkNow);

        // 离线期间远端发生变化
        transfers.setRemote("rev-2", Map.of("a.txt", "v2".getBytes(UTF_8)));

        // 发布者恢复：重新发现同一 UUID 后应能继续检查与同步（F22）
        devices.peer = PEER;
        triggerUntil(id, SyncState.UPDATE_AVAILABLE, this::checkNow);
        triggerUntil(id, SyncState.UP_TO_DATE, this::syncNow);

        assertEquals("v2", Files.readString(root.resolve("a.txt")), "恢复后必须同步到最新内容");
    }

    @Test
    void manualPollingDetectsChangesAndReconnectsWithoutWriting() throws Exception {
        store = PersistenceModule.open(temp.resolve("db").resolve("peerspace.db"));
        devices = new FakeDevices();
        transfers = new FakeTransfers();
        shares = new FakeShares();
        service = new SyncServiceImpl(devices, transfers, shares, new GsonCodec(), store, 1L);
        transfers.setRemote("rev-1", Map.of("a.txt", "v1".getBytes(UTF_8)));
        Path root = temp.resolve("手动订阅");
        UUID id = service.subscribe(PEER, resource(), root, false).toCompletableFuture().get(15, TimeUnit.SECONDS);
        awaitState(id, SyncState.UP_TO_DATE);
        devices.peer = null;
        service.start();
        awaitState(id, SyncState.OFFLINE);
        transfers.setRemote("rev-2", Map.of("a.txt", "v2".getBytes(UTF_8)));
        devices.peer = PEER;
        awaitState(id, SyncState.UPDATE_AVAILABLE);
        assertEquals(1, transfers.specs.size());
        assertEquals("v1", Files.readString(root.resolve("a.txt")));
        triggerUntil(id, SyncState.UP_TO_DATE, this::syncNow);
        assertEquals("v2", Files.readString(root.resolve("a.txt")));
    }

    @Test
    void autoCheckDetectsRemoteChangeAndSyncsWithoutUserAction() throws Exception {
        store = PersistenceModule.open(temp.resolve("db").resolve("peerspace.db"));
        devices = new FakeDevices();
        transfers = new FakeTransfers();
        shares = new FakeShares();
        // 生产默认 7 秒；测试用 1 秒周期，验证 F18/F19 的定时检测与自动更新
        service = new SyncServiceImpl(devices, transfers, shares, new GsonCodec(), store, 1L);

        transfers.setRemote("rev-1", Map.of("a.txt", "v1".getBytes(UTF_8)));
        Path root = temp.resolve("订阅目录");
        UUID id = service.subscribe(PEER, resource(), root, true).toCompletableFuture().get(15, TimeUnit.SECONDS);
        awaitState(id, SyncState.UP_TO_DATE);
        service.start();

        transfers.setRemote("rev-2", Map.of("a.txt", "v2".getBytes(UTF_8)));
        long deadline = System.currentTimeMillis() + 15_000L;
        while (System.currentTimeMillis() < deadline && transfers.specs.size() < 2) {
            Thread.sleep(50L);
        }

        assertEquals(2, transfers.specs.size(), "自动模式应在检查周期内自行同步");
        assertEquals("v2", Files.readString(root.resolve("a.txt")));
        awaitState(id, SyncState.UP_TO_DATE);
    }

    @Test
    void unknownSubscriptionIsRejected() {
        boot();
        UUID unknown = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> service.check(unknown));
        assertThrows(IllegalArgumentException.class, () -> service.sync(unknown));
        assertThrows(IllegalArgumentException.class, () -> service.setAutoUpdate(unknown, true));
        assertTrue(service.subscriptions().isEmpty());
    }

    // ------------------------------------------------------------------ 测试替身

    /** 只实现同步需要的 Gson 编解码，配置与契约一致（serializeNulls）。 */
    private static final class GsonCodec implements Codec {
        private final Gson gson = new GsonBuilder().serializeNulls().create();

        @Override
        public String encode(Object value) {
            return gson.toJson(value);
        }

        @Override
        public <T> T decode(String json, Class<T> type) {
            return gson.fromJson(json, type);
        }
    }

    private static final class FakeDevices implements DeviceService {
        volatile Peer peer = PEER;

        @Override
        public UUID localId() {
            return LOCAL_ID;
        }

        @Override
        public List<Peer> peers() {
            Peer current = peer;
            return current == null ? List.of() : List.of(current);
        }

        @Override
        public Optional<Peer> find(UUID id) {
            Peer current = peer;
            return current != null && current.id().equals(id) ? Optional.of(current) : Optional.empty();
        }

        @Override
        public CompletionStage<Peer> connect(String host, int port) {
            return CompletableFuture.completedFuture(peer);
        }

        @Override
        public CompletionStage<Boolean> sendText(Peer target, String text) {
            return CompletableFuture.completedFuture(Boolean.TRUE);
        }

        @Override
        public Settings settings() {
            return new Settings("本机", Path.of("."), 2, false);
        }

        @Override
        public CompletionStage<Void> updateSettings(Settings settings) {
            return CompletableFuture.completedFuture(null);
        }
    }

    private static final class FakeShares implements ShareService {
        @Override
        public CompletionStage<ResourceInfo> publish(Path source) {
            throw new UnsupportedOperationException("不属于同步用例");
        }

        @Override
        public CompletionStage<Void> unpublish(UUID resourceId) {
            throw new UnsupportedOperationException("不属于同步用例");
        }

        @Override
        public List<ResourceInfo> localResources() {
            return List.of();
        }

        @Override
        public CompletionStage<List<ResourceInfo>> browse(Peer peer) {
            throw new UnsupportedOperationException("不属于同步用例");
        }

        @Override
        public CompletionStage<SourceRef> authorize(Peer peer, UUID resourceId, AccessPurpose purpose) {
            return CompletableFuture.completedFuture(new SourceRef(SourceKind.SHARE, resourceId, "token-test"));
        }

        @Override
        public void start() {
        }

        @Override
        public void close() {
        }
    }

    /** 模拟 B 的 receiver-pull：清单由 setRemote 提供，download 真的把内容写到目标目录。 */
    private static final class FakeTransfers implements TransferService {
        private final List<DownloadSpec> specs = new CopyOnWriteArrayList<>();
        private final List<Control> controls = new CopyOnWriteArrayList<>();
        private volatile CountDownLatch gateEntered;
        private volatile CountDownLatch gateRelease;
        private volatile Manifest manifest = new Manifest(RESOURCE_ID, "资料", true, "rev-0", List.of());
        private volatile boolean failControl;
        private volatile TransferView restored;
        private volatile Map<String, byte[]> content = Map.of();

        void gate(CountDownLatch entered, CountDownLatch release) {
            this.gateEntered = entered;
            this.gateRelease = release;
        }

        void setRemote(String revision, Map<String, byte[]> files) {
            Map<String, byte[]> copy = new LinkedHashMap<>();
            List<Entry> entries = new ArrayList<>();
            files.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e -> {
                copy.put(e.getKey(), e.getValue());
                entries.add(entryFor(e.getKey(), e.getValue()));
            });
            this.content = copy;
            this.manifest = new Manifest(RESOURCE_ID, "资料", true, revision, List.copyOf(entries));
        }

        private static Entry entryFor(String path, byte[] data) {
            List<String> blocks = new ArrayList<>();
            for (int offset = 0; offset < data.length; offset += BLOCK_BYTES) {
                int length = Math.min(BLOCK_BYTES, data.length - offset);
                blocks.add(ContractRules.sha256(java.util.Arrays.copyOfRange(data, offset, offset + length)));
            }
            return new Entry(path, EntryKind.FILE, data.length, 1_700_000_000_000L, ContractRules.sha256(data),
                    List.copyOf(blocks));
        }

        @Override
        public CompletionStage<Manifest> manifest(Peer peer, SourceRef source) {
            return CompletableFuture.completedFuture(manifest);
        }

        @Override
        public CompletionStage<UUID> download(DownloadSpec spec) {
            specs.add(spec);
            CountDownLatch entered = gateEntered;
            if (entered != null) {
                entered.countDown();
                try {
                    gateRelease.await(15, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            try {
                for (FilePlan plan : spec.files()) {
                    byte[] data = content.get(plan.remotePath());
                    if (data == null) {
                        throw new IllegalStateException("替身没有该文件内容: " + plan.remotePath());
                    }
                    Path target = spec.destinationRoot().resolve(plan.targetPath());
                    if (target.getParent() != null) {
                        Files.createDirectories(target.getParent());
                    }
                    Files.write(target, data);
                }
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            return CompletableFuture.completedFuture(spec.id());
        }

        @Override
        public CompletionStage<TransferView> await(UUID id) {
            return CompletableFuture.completedFuture(new TransferView(id, TransferKind.SUBSCRIPTION,
                    Direction.RECEIVE, PEER_ID, "资料", TransferState.COMPLETED, 0L, 0L, 1024L, 0L, ""));
        }

        @Override
        public CompletionStage<Void> control(UUID id, Control control) {
            controls.add(control);
            if (failControl) return CompletableFuture.failedFuture(new IllegalStateException("任务取消失败"));
            if (control == Control.CANCEL && gateRelease != null) {
                gateRelease.countDown();
            }
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public List<TransferView> transfers() {
            if (restored != null) return List.of(restored);
            if (!failControl || specs.isEmpty()) return List.of();
            DownloadSpec last = specs.getLast();
            return List.of(new TransferView(last.id(), TransferKind.SUBSCRIPTION, Direction.RECEIVE, PEER_ID,
                    "资料", TransferState.RUNNING, 0L, 0L, 0L, 0L, ""));
        }

        @Override
        public CompletionStage<UUID> send(Peer target, Path source) {
            throw new UnsupportedOperationException("不属于同步用例");
        }

        @Override
        public CompletionStage<Manifest> scan(UUID sourceId, Path source) {
            throw new UnsupportedOperationException("不属于同步用例");
        }

        @Override
        public void start() {
        }

        @Override
        public void close() {
        }
    }
}
