package com.peerspace.sync;

import static com.peerspace.contract.Contracts.AccessPurpose;
import static com.peerspace.contract.Contracts.Control;
import static com.peerspace.contract.Contracts.Direction;
import static com.peerspace.contract.Contracts.DownloadSpec;
import static com.peerspace.contract.Contracts.EntryKind;
import static com.peerspace.contract.Contracts.HistoryItem;
import static com.peerspace.contract.Contracts.HistoryKind;
import static com.peerspace.contract.Contracts.Manifest;
import static com.peerspace.contract.Contracts.Peer;
import static com.peerspace.contract.Contracts.ResourceInfo;
import static com.peerspace.contract.Contracts.SourceKind;
import static com.peerspace.contract.Contracts.SourceRef;
import static com.peerspace.contract.Contracts.StateStore;
import static com.peerspace.contract.Contracts.SubscriptionView;
import static com.peerspace.contract.Contracts.SyncState;
import static com.peerspace.contract.Contracts.TransferKind;
import static com.peerspace.contract.Contracts.TransferState;
import static com.peerspace.contract.Contracts.TransferView;

import com.peerspace.contract.ContractRules;
import com.peerspace.contract.Contracts.Codec;
import com.peerspace.contract.Contracts.DeviceService;
import com.peerspace.contract.Contracts.ShareService;
import com.peerspace.contract.Contracts.SyncService;
import com.peerspace.contract.Contracts.TransferService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 单向文件夹订阅的实现（F17–F22，成员 C）。
 *
 * <p>职责边界（AGENTS.md 3.1）：C 只做"比较与编排"，真正的文件传输一律调用 B 的
 * {@code TransferService.download}（receiver pull），授权一律调用 D 的
 * {@code ShareService.authorize}，设备在线状态一律来自 A 的 {@code DeviceService.find}。
 * 本类不自行实现任何 TCP/UDP 协议，也不直接操作其他模块的数据库命名空间。
 *
 * <p>并发约定：
 * <ul>
 *   <li>所有耗时操作在自己的有界线程池执行，方法立即返回 {@link CompletionStage}，不阻塞 JavaFX 线程；</li>
 *   <li>同一订阅同一时刻最多一个运行任务，重复触发直接合并（返回已完成阶段）；</li>
 *   <li>自动检查每 7 秒一轮（契约要求 5–10 秒），网络断开只标 OFFLINE，不循环弹窗。</li>
 * </ul>
 */
final class SyncServiceImpl implements SyncService {

    static final String SUBSCRIPTIONS = "sync.subscriptions";
    static final String BASELINES = "sync.baselines";

    /** 自动检查周期，契约要求 5–10 秒。 */
    private static final long DEFAULT_POLL_SECONDS = 7L;
    /** 单个远端 RPC（清单/下载等待）的上限，避免线程被永久占用。 */
    private static final long OPERATION_TIMEOUT_SECONDS = 300L;
    /** 取消订阅时等待在飞任务退出临界区的上限；超时后仍会删除（detached 已阻止新写入）。 */
    private static final long QUIESCE_TIMEOUT_MILLIS = 5_000L;
    private static final int WORKER_THREADS = 2;

    private final DeviceService devices;
    private final TransferService transfers;
    private final ShareService shares;
    private final Codec codec;
    private final StateStore store;
    private final long pollSeconds;

    private final Map<UUID, Subscription> subscriptions = new ConcurrentHashMap<>();
    private final Set<UUID> running = ConcurrentHashMap.newKeySet();
    private final ExecutorService workers;
    private final ScheduledExecutorService scheduler;
    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();

    SyncServiceImpl(DeviceService devices, TransferService transfers, ShareService shares, Codec codec,
            StateStore store) {
        this(devices, transfers, shares, codec, store, DEFAULT_POLL_SECONDS);
    }

    /** 包内可见，供测试用更短的检查周期验证自动检测；生产走上面的默认构造。 */
    SyncServiceImpl(DeviceService devices, TransferService transfers, ShareService shares, Codec codec,
            StateStore store, long pollSeconds) {
        if (pollSeconds < 1) {
            throw new IllegalArgumentException("pollSeconds 必须为正数");
        }
        this.devices = requireNonNull(devices, "devices");
        this.transfers = requireNonNull(transfers, "transfers");
        this.shares = requireNonNull(shares, "shares");
        this.codec = requireNonNull(codec, "codec");
        this.store = requireNonNull(store, "store");
        this.pollSeconds = pollSeconds;
        this.workers = new java.util.concurrent.ThreadPoolExecutor(WORKER_THREADS, WORKER_THREADS,
                0L, TimeUnit.MILLISECONDS, new java.util.concurrent.ArrayBlockingQueue<>(128),
                daemonFactory("peerspace-sync"));
        this.scheduler = Executors.newSingleThreadScheduledExecutor(daemonFactory("peerspace-sync-timer"));
    }

    // ------------------------------------------------------------------ 生命周期

    @Override
    public void start() {
        if (closed.get()) {
            throw new IllegalStateException("sync 服务已关闭");
        }
        if (!started.compareAndSet(false, true)) {
            return;
        }
        loadSubscriptions();
        scheduler.scheduleWithFixedDelay(this::pollSafely, pollSeconds, pollSeconds, TimeUnit.SECONDS);
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        scheduler.shutdownNow();
        workers.shutdownNow();
        try {
            workers.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------------ SyncService

    @Override
    public CompletionStage<UUID> subscribe(Peer peer, ResourceInfo resource, Path localRoot, boolean autoUpdate) {
        requireNonNull(peer, "peer");
        requireNonNull(resource, "resource");
        requireNonNull(localRoot, "localRoot");
        Path root = localRoot.toAbsolutePath().normalize();
        return supply(() -> {
            SourceRef source = await(shares.authorize(peer, resource.id(), AccessPurpose.SUBSCRIBE));
            if (source == null || source.token() == null || source.id() == null) {
                throw new IllegalStateException("授权结果缺少 source 信息");
            }
            Manifest manifest = await(transfers.manifest(peer, source));
            Subscription subscription = new Subscription(UUID.randomUUID(), peer.id(), resource.id(),
                    source.token(), root.toString(), manifest.rootName(), autoUpdate);
            synchronized (store) {
                com.peerspace.internal.LocalRoots.check(store, codec, root, true);
                saveBaselines(subscription.id, new BaselineDocument(manifest.revision(), List.of()));
                try {
                    store.put(SUBSCRIPTIONS, subscription.id.toString(), codec.encode(subscription.toRecord()));
                } catch (RuntimeException failure) {
                    try { store.remove(BASELINES, subscription.id.toString()); }
                    catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
                    throw failure;
                }
                subscriptions.put(subscription.id, subscription);
            }
            // 首次同步是订阅的强制行为（F17），必须真的执行，不受 autoUpdate 影响。
            checkAsync(subscription.id, true);
            return subscription.id;
        });
    }

    @Override
    public CompletionStage<Void> check(UUID id) {
        requireNonNull(id, "id");
        requireSubscription(id);
        return supply(() -> {
            checkInternal(id, false);
            return null;
        });
    }

    @Override
    public CompletionStage<Void> sync(UUID id) {
        requireNonNull(id, "id");
        requireSubscription(id);
        return supply(() -> {
            checkInternal(id, true);
            return null;
        });
    }

    @Override
    public CompletionStage<Void> setAutoUpdate(UUID id, boolean enabled) {
        requireNonNull(id, "id");
        requireSubscription(id);
        return supply(() -> {
            Subscription subscription = requireSubscription(id);
            subscription.autoUpdate = enabled;
            persist(subscription);
            return null;
        });
    }

    @Override
    public CompletionStage<Void> unsubscribe(UUID id) {
        requireNonNull(id, "id");
        return supply(() -> {
            Subscription subscription = subscriptions.get(id);
            if (subscription == null) {
                return null;
            }
            // 先摘除：此后该订阅的新写入（persist/writeHistory/基线）一律跳过，
            // 否则"取消成功 + 同步刚启动"时，后台线程会把记录写回，重启后出现幽灵订阅。
            subscription.detached = true;
            UUID active = subscription.activeTaskId;
            if (active != null) {
                try {
                    await(transfers.control(active, Control.CANCEL));
                } catch (RuntimeException failure) {
                    // 任务已经终态或对端已离线时可以继续清理；但取消失败且任务仍在运行时，
                    // 必须先保留订阅与任务关系，否则会丢失对活动任务的管理入口（AGENTS.md 5.4.6）。
                    if (taskStillRunning(active)) {
                        subscription.detached = false;
                        throw failure;
                    }
                }
            }
            // 等在飞的工作退出临界区，再做删除：否则一个已经开始的事务写回会落在删除之后。
            awaitQuiescent(id);
            // 先删除持久关系，再移除内存记录：存储失败时保留订阅供用户重试。
            store.remove(SUBSCRIPTIONS, id.toString());
            store.remove(BASELINES, id.toString());
            subscriptions.remove(id, subscription);
            running.remove(id);
            return null;
        });
    }

    /**
     * 快照里查不到该任务并不代表它已终态（`TransferService.transfers()` 不必加载全部历史），
     * 因此按保守默认视为"仍在运行"，宁可保留订阅也不丢掉管理入口。
     */
    private boolean taskStillRunning(UUID taskId) {
        return transfers.transfers().stream()
                .filter(view -> taskId.equals(view.id()))
                .findFirst()
                .map(view -> !ContractRules.terminal(view.state()))
                .orElse(true);
    }

    /** 有界等待该订阅的后台任务离开临界区；超时则继续，但 detached 已保证不会再发起新的写入。 */
    private void awaitQuiescent(UUID id) {
        long deadline = System.currentTimeMillis() + QUIESCE_TIMEOUT_MILLIS;
        while (running.contains(id) && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(20L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    @Override
    public List<SubscriptionView> subscriptions() {
        return subscriptions.values().stream()
                .map(s -> new SubscriptionView(s.id, s.peerId, s.resourceId, s.name, Path.of(s.localRoot),
                        s.autoUpdate, s.state, s.message, s.lastSyncAt))
                .sorted(Comparator.comparing(SubscriptionView::name).thenComparing(v -> v.id().toString()))
                .toList();
    }

    // ------------------------------------------------------------------ 比较与同步

    /** 同一订阅同一时刻只允许一个运行任务；已有一个在跑时直接合并本次触发。 */
    private void checkInternal(UUID id, boolean forceDownload) {
        Subscription subscription = requireSubscription(id);
        if (!running.add(id)) {
            return;
        }
        try {
            Optional<Peer> found = devices.find(subscription.peerId);
            if (found.isEmpty()) {
                transition(subscription, SyncState.OFFLINE, "对方设备当前离线，稍后自动重试");
                persist(subscription);
                return;
            }
            Peer peer = found.get();
            SourceRef source = new SourceRef(SourceKind.SHARE, subscription.resourceId, subscription.token);
            Manifest manifest;
            try {
                manifest = await(transfers.manifest(peer, source));
                subscription.authorizationLost = false;
            } catch (RuntimeException failure) {
                Throwable cause = failure;
                while (cause.getCause() != null && !(cause instanceof com.peerspace.contract.Contracts.RpcFailure)) {
                    cause = cause.getCause();
                }
                if (cause instanceof com.peerspace.contract.Contracts.RpcFailure rpc
                        && rpc.code() == com.peerspace.contract.Contracts.ErrorCode.NOT_AUTHORIZED) {
                    subscription.authorizationLost = true;
                    transition(subscription, SyncState.ERROR, "授权已失效，请确认发布状态后重新订阅");
                    persist(subscription);
                    writeHistory(subscription, peer.name(), SyncState.ERROR, 0L, 0L);
                    return;
                }
                throw failure;
            }
            if (!isActive(subscription)) {
                return;
            }
            // An interrupted task can survive the app or the bounded wait below.
            // Never start a second writer while the original task is live.
            UUID active = subscription.activeTaskId;
            if (active != null) {
                TransferView previous = transfers.transfers().stream()
                        .filter(t -> active.equals(t.id())).findFirst().orElse(null);
                boolean sameVersion = manifest.revision().equals(subscription.remoteRevision);
                if (previous != null && !ContractRules.terminal(previous.state())) {
                    if (!sameVersion) {
                        await(transfers.control(active, Control.CANCEL));
                        if (taskStillRunning(active)) return;
                    } else {
                        if (previous.state() == TransferState.INTERRUPTED && (forceDownload || subscription.autoUpdate)) {
                            await(transfers.control(active, Control.RESUME));
                        }
                        transition(subscription, SyncState.SYNCING, "传输中心：" + previous.state());
                        persist(subscription);
                        return;
                    }
                }
                if (previous != null && sameVersion) {
                    updateBaselines(subscription, manifest);
                    if (previous.state() == TransferState.COMPLETED) subscription.lastSyncAt = System.currentTimeMillis();
                }
                subscription.activeTaskId = null;
            }
            SyncPlan plan = SyncPlanner.plan(manifest, Path.of(subscription.localRoot), loadBaselines(id));
            subscription.remoteRevision = plan.revision();

            if (!plan.conflicts().isEmpty()) {
                String signature = conflictSignature(plan);
                SyncConflict first = plan.conflicts().get(0);
                String filesHint = plan.conflicts().size() == 1
                        ? first.path()
                        : first.path() + " 等 " + plan.conflicts().size() + " 个文件";
                transition(subscription, SyncState.CONFLICT,
                        "冲突文件（" + filesHint + "），已保留本地副本：" + first.detail());
                persist(subscription);
                UUID historyId;
                if (signature.equals(subscription.lastConflictSignature)
                        && subscription.lastConflictHistoryId != null) {
                    historyId = subscription.lastConflictHistoryId;
                } else {
                    historyId = UUID.randomUUID();
                    subscription.lastConflictSignature = signature;
                    subscription.lastConflictHistoryId = historyId;
                }
                writeHistory(historyId, subscription, peer.name(), SyncState.CONFLICT, 0L, 0L);
                return;
            }
            if (!plan.hasWork()) {
                subscription.lastConflictSignature = "";
                subscription.lastConflictHistoryId = null;
                updateBaselines(subscription, manifest);
                transition(subscription, plan.state(), deletionHint(plan));
                persist(subscription);
                return;
            }
            if (!forceDownload && !subscription.autoUpdate) {
                transition(subscription, SyncState.UPDATE_AVAILABLE, "有可用更新，点击同步或开启自动更新");
                persist(subscription);
                return;
            }
            download(subscription, peer, source, manifest, plan);
        } finally {
            running.remove(id);
        }
    }

    private void download(Subscription subscription, Peer peer, SourceRef source, Manifest manifest, SyncPlan plan) {
        Path root = Path.of(subscription.localRoot);
        long expectedBytes = plannedBytes(manifest, plan);
        UUID taskId = UUID.randomUUID();
        transition(subscription, SyncState.SYNCING, "同步中");
        subscription.activeTaskId = taskId;
        persist(subscription);
        try {
            DownloadSpec spec = new DownloadSpec(taskId, peer, source, manifest, root, plan.downloads(), true,
                    TransferKind.SUBSCRIPTION);
            UUID created = await(transfers.download(spec));
            TransferView view = await(transfers.await(created));
            subscription.activeTaskId = null;
            if (!isActive(subscription)) {
                // 传输期间订阅已被取消：不得把记录重新写回，也不写历史。
                return;
            }
            if (view.state() == TransferState.COMPLETED) {
                subscription.lastConflictSignature = "";
                subscription.lastConflictHistoryId = null;
                updateBaselines(subscription, manifest);
                subscription.lastSyncAt = System.currentTimeMillis();
                transition(subscription, SyncState.UP_TO_DATE, deletionHint(plan));
                persist(subscription);
                writeHistory(subscription, peer.name(), SyncState.UP_TO_DATE, expectedBytes, view.networkBytes());
                return;
            }
            // Preserve the baseline of files already committed before a later file failed.
            updateBaselines(subscription, manifest);
            SyncState mapped = switch (view.state()) {
                case CONFLICT -> SyncState.CONFLICT;
                case INTERRUPTED, PAUSED -> SyncState.OFFLINE;
                case CANCELLED, REJECTED -> SyncState.ERROR;
                default -> SyncState.ERROR;
            };
            transition(subscription, mapped, view.message());
            persist(subscription);
            writeHistory(subscription, peer.name(), mapped, expectedBytes, view.networkBytes());
        } catch (RuntimeException e) {
            if (subscription.activeTaskId != null && transfers.transfers().stream()
                    .noneMatch(t -> taskId.equals(t.id()) && !ContractRules.terminal(t.state()))) {
                subscription.activeTaskId = null;
            }
            transition(subscription, SyncState.ERROR, messageOf(e));
            persist(subscription);
            writeHistory(subscription, peer.name(), SyncState.ERROR, expectedBytes, 0L);
            throw e;
        }
    }

    private static String deletionHint(SyncPlan plan) {
        return plan.remoteDeleted().isEmpty()
                ? ""
                : "远端已删除 " + plan.remoteDeleted().size() + " 个文件，本地副本已保留";
    }

    private static long plannedBytes(Manifest manifest, SyncPlan plan) {
        Map<String, Long> sizes = new HashMap<>();
        manifest.entries().stream().filter(e -> e.kind() == EntryKind.FILE)
                .forEach(e -> sizes.put(e.path(), e.size()));
        return plan.downloads().stream().mapToLong(p -> sizes.getOrDefault(p.remotePath(), 0L)).sum();
    }

    // ------------------------------------------------------------------ 基线

    /**
     * 只有在文件确实与清单哈希一致时才写入/刷新基线（AGENTS.md 5.4.7）。
     * 远端已删除的旧基线保留，用于同一路径重新发布时区分"本地修改"与"远端恢复"。
     */
    private Map<String, SyncBaseline> updateBaselines(Subscription subscription, Manifest manifest) {
        Map<String, SyncBaseline> baselines = new LinkedHashMap<>(loadBaselines(subscription.id));
        if (!isActive(subscription)) {
            return baselines; // 已取消：不再刷新基线，避免把关系写回
        }
        Path root = Path.of(subscription.localRoot);
        for (var entry : manifest.entries()) {
            if (entry.kind() != EntryKind.FILE) {
                continue;
            }
            SyncBaseline previous = baselines.get(entry.path());
            if (previous != null && previous.sha256().equals(entry.sha256())) {
                continue;
            }
            Path local = root.resolve(entry.path());
            if (!Files.isRegularFile(local)) {
                continue;
            }
            String actual = hashFile(local);
            if (actual != null && actual.equals(entry.sha256())) {
                baselines.put(entry.path(), new SyncBaseline(entry.path(), actual, entry.size(), entry.blockHashes()));
            }
        }
        saveBaselines(subscription.id, new BaselineDocument(manifest.revision(), new ArrayList<>(baselines.values())));
        return baselines;
    }

    private Map<String, SyncBaseline> loadBaselines(UUID id) {
        Optional<String> json = store.get(BASELINES, id.toString());
        if (json.isEmpty()) {
            return new LinkedHashMap<>();
        }
        BaselineDocument document = codec.decode(json.get(), BaselineDocument.class);
        Map<String, SyncBaseline> baselines = new LinkedHashMap<>();
        for (SyncBaseline baseline : document.files()) {
            baselines.put(baseline.path(), baseline);
        }
        return baselines;
    }

    private void saveBaselines(UUID id, BaselineDocument document) {
        store.put(BASELINES, id.toString(), codec.encode(document));
    }

    // ------------------------------------------------------------------ 持久化与状态

    private void persist(Subscription subscription) {
        if (!isActive(subscription)) {
            return; // 取消订阅已开始：不再写回，否则重启后出现幽灵订阅
        }
        store.put(SUBSCRIPTIONS, subscription.id.toString(), codec.encode(subscription.toRecord()));
    }

    private static String conflictSignature(SyncPlan plan) {
        StringBuilder sb = new StringBuilder(plan.revision() == null ? "" : plan.revision());
        for (SyncConflict c : plan.conflicts()) {
            sb.append('|').append(c.path()).append(':').append(c.reason());
        }
        return sb.toString();
    }

    private void writeHistory(Subscription subscription, String peerName, SyncState state, long totalBytes,
            long networkBytes) {
        writeHistory(UUID.randomUUID(), subscription, peerName, state, totalBytes, networkBytes);
    }

    private void writeHistory(UUID historyId, Subscription subscription, String peerName, SyncState state,
            long totalBytes, long networkBytes) {
        if (!isActive(subscription)) {
            return; // 订阅已取消，这一轮结果不再记入历史
        }
        store.upsertHistory(new HistoryItem(historyId, HistoryKind.SYNC, Direction.RECEIVE,
                subscription.peerId, peerName == null || peerName.isBlank() ? "未知设备" : peerName,
                subscription.name, state.name(), System.currentTimeMillis(), totalBytes, networkBytes, null,
                subscription.localRoot));
    }

    private static void transition(Subscription subscription, SyncState state, String message) {
        subscription.state = state;
        subscription.message = message == null ? "" : message;
    }

    private void loadSubscriptions() {
        for (var stored : store.list(SUBSCRIPTIONS)) {
            SubscriptionRecord record;
            try {
                record = codec.decode(stored.json(), SubscriptionRecord.class);
            } catch (RuntimeException e) {
                throw new IllegalStateException("无法解析订阅记录 " + stored.key(), e);
            }
            subscriptions.putIfAbsent(record.id(), Subscription.from(record));
        }
    }

    // ------------------------------------------------------------------ 自动检查

    private void pollSafely() {
        if (closed.get()) {
            return;
        }
        for (Subscription subscription : List.copyOf(subscriptions.values())) {
            // Manual subscriptions still detect changes. Leave the initial forced
            // sync to checkAsync so polling cannot claim its running slot.
            if (subscription.authorizationLost || subscription.state == SyncState.WAITING) {
                continue;
            }
            try {
                checkInternal(subscription.id, false);
            } catch (RuntimeException e) {
                // 单个订阅失败不能终止整个巡检；错误落到状态与历史里，用户可以看到。
                if (subscriptions.containsKey(subscription.id)) {
                    transition(subscription, SyncState.ERROR, messageOf(e));
                    try {
                        persist(subscription);
                        writeHistory(subscription, null, SyncState.ERROR, 0L, 0L);
                    } catch (RuntimeException persistFailure) {
                        e.addSuppressed(persistFailure);
                    }
                }
            }
        }
    }

    private void checkAsync(UUID id, boolean forceDownload) {
        supply(() -> {
            checkInternal(id, forceDownload);
            return null;
        }).exceptionally(failure -> {
            // 排队失败（例如首传时对端离线）必须落到状态与历史，不能只留在未观察的 Future 里。
            subscriptions.computeIfPresent(id, (key, subscription) -> {
                transition(subscription, SyncState.ERROR, messageOf(failure));
                try {
                    persist(subscription);
                    writeHistory(subscription, null, SyncState.ERROR, 0L, 0L);
                } catch (RuntimeException persistFailure) {
                    failure.addSuppressed(persistFailure);
                }
                return subscription;
            });
            return null;
        });
    }

    // ------------------------------------------------------------------ 异步与工具

    private <T> CompletionStage<T> supply(AsyncCall<T> call) {
        CompletableFuture<T> future = new CompletableFuture<>();
        if (closed.get()) {
            future.completeExceptionally(new IllegalStateException("sync 服务已关闭"));
            return future;
        }
        try {
            workers.execute(() -> {
                try {
                    future.complete(call.run());
                } catch (Throwable failure) {
                    future.completeExceptionally(unwrap(failure));
                }
            });
        } catch (RejectedExecutionException e) {
            future.completeExceptionally(new IllegalStateException("同步服务繁忙或正在关闭", e));
        }
        return future;
    }

    private static <T> T await(CompletionStage<T> stage) {
        try {
            return stage.toCompletableFuture().get(OPERATION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CancellationException("同步等待被中断");
        } catch (ExecutionException e) {
            throw unwrap(e.getCause());
        } catch (TimeoutException e) {
            throw new IllegalStateException("等待对方响应超时（" + OPERATION_TIMEOUT_SECONDS + " 秒）", e);
        }
    }

    private static RuntimeException unwrap(Throwable failure) {
        if (failure instanceof RuntimeException runtime) {
            return runtime;
        }
        if (failure instanceof Error error) {
            throw error;
        }
        return new IllegalStateException(failure.getMessage(), failure);
    }

    private static String messageOf(Throwable failure) {
        String message = failure.getMessage();
        return message == null || message.isBlank() ? failure.getClass().getSimpleName() : message;
    }

    /** 订阅是否仍属于本服务；取消订阅后为 false，用来避免后台线程把已删除的记录写回去。 */
    private boolean isActive(Subscription subscription) {
        return !subscription.detached && subscriptions.get(subscription.id) == subscription;
    }

    private Subscription requireSubscription(UUID id) {
        Subscription subscription = subscriptions.get(id);
        if (subscription == null) {
            throw new IllegalArgumentException("未知订阅: " + id);
        }
        return subscription;
    }

    private static String hashFile(Path file) {
        try (var in = Files.newInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[256 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) {
                digest.update(buffer, 0, read);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (java.io.IOException e) {
            return null;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 缺少 SHA-256", e);
        }
    }

    private static ThreadFactory daemonFactory(String prefix) {
        return new ThreadFactory() {
            private int counter;

            @Override
            public Thread newThread(Runnable task) {
                Thread thread = new Thread(task, prefix + "-" + (++counter));
                thread.setDaemon(true);
                return thread;
            }
        };
    }

    private static <T> T requireNonNull(T value, String name) {
        if (value == null) {
            throw new IllegalArgumentException(name + " 不能为 null");
        }
        return value;
    }

    @FunctionalInterface
    private interface AsyncCall<T> {
        T run() throws Exception;
    }

    /** 内存中的订阅状态；持久化时转成不可变的 {@link SubscriptionRecord}。 */
    private static final class Subscription {
        final UUID id;
        final UUID peerId;
        final UUID resourceId;
        final String token;
        final String localRoot;
        final String name;

        volatile boolean authorizationLost;
        volatile boolean autoUpdate;
        volatile long lastSyncAt;
        volatile SyncState state = SyncState.WAITING;
        volatile UUID activeTaskId;
        volatile String remoteRevision = "";
        volatile String message = "";
        volatile String lastConflictSignature = "";
        volatile UUID lastConflictHistoryId;
        /** 取消订阅已开始：禁止一切新的持久写入，避免把记录写回。 */
        volatile boolean detached;

        Subscription(UUID id, UUID peerId, UUID resourceId, String token, String localRoot, String name,
                boolean autoUpdate) {
            this.id = id;
            this.peerId = peerId;
            this.resourceId = resourceId;
            this.token = token;
            this.localRoot = localRoot;
            this.name = name;
            this.autoUpdate = autoUpdate;
        }

        static Subscription from(SubscriptionRecord record) {
            Subscription subscription = new Subscription(record.id(), record.peerId(), record.resourceId(),
                    record.sourceToken(), record.localRoot(), record.name(), record.autoUpdate());
            subscription.lastSyncAt = record.lastSyncAt();
            subscription.state = record.state() == null ? SyncState.WAITING : record.state();
            if (subscription.state == SyncState.WAITING) {
                subscription.state = SyncState.UPDATE_AVAILABLE; // initial worker did not survive restart
            }
            subscription.activeTaskId = record.activeTaskId();
            subscription.remoteRevision = record.remoteRevision() == null ? "" : record.remoteRevision();
            return subscription;
        }

        SubscriptionRecord toRecord() {
            return new SubscriptionRecord(id, peerId, resourceId, token, localRoot, name, autoUpdate, lastSyncAt,
                    state, activeTaskId, remoteRevision);
        }
    }
}
