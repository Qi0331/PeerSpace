package com.peerspace.resource;

import static com.peerspace.contract.Contracts.*;
import com.peerspace.contract.ContractRules;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;

final class ShareServiceImpl implements ShareService {
    private static final String RESOURCES = "share.resources", GRANTS = "share.grants";
    private final long approvalMillis;
    private final Object lock = new Object();
    private final Map<UUID, Published> resources = new LinkedHashMap<>();
    private final Map<UUID, Grant> grants = new LinkedHashMap<>();
    private final Map<Path, PublicationFence> publications = new HashMap<>();
    private static final class PublicationFence { int active; long version; }
    // Local JSON only. Paths never go through a network DTO.
    private record Published(UUID id, String path, ResourceInfo info, long publishedAt) {}
    private record Grant(UUID requestId, UUID resourceId, UUID peerId, AccessPurpose purpose,
                         Decision decision, String token, long createdAt) {}
    private final RpcClient rpc;
    private final Codec codec;
    private final DeviceService devices;
    private final TransferService transfers;
    private final StateStore store;
    private final ApprovalService approval;
    private final SecureRandom random = new SecureRandom();
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(4, 4, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(64), r -> daemon(r, "peerspace-share"), new ThreadPoolExecutor.AbortPolicy());
    private final ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1, r -> daemon(r, "peerspace-share-timer"));
    private final Set<CompletableFuture<?>> pending = ConcurrentHashMap.newKeySet();
    private volatile List<ResourceInfo> snapshot = List.of();
    private volatile boolean ready, closed;
    private volatile StoreFailure backgroundFailure;

    private static Thread daemon(Runnable r, String name) { var t = new Thread(r, name); t.setDaemon(true); return t; }

    ShareServiceImpl(RpcClient rpc, RpcRouter router, Codec codec, DeviceService devices,
            TransferService transfers, SourceRegistry sources, StateStore store, ApprovalService approval) {
        this(rpc, router, codec, devices, transfers, sources, store, approval, 60_000);
    }
    ShareServiceImpl(RpcClient rpc, RpcRouter router, Codec codec, DeviceService devices,
            TransferService transfers, SourceRegistry sources, StateStore store, ApprovalService approval, long approvalMillis) {
        if (approvalMillis < 1) throw new IllegalArgumentException("审批超时必须为正数");
        this.approvalMillis = approvalMillis;
        this.rpc = Objects.requireNonNull(rpc); this.codec = Objects.requireNonNull(codec);
        this.devices = Objects.requireNonNull(devices); this.transfers = Objects.requireNonNull(transfers);
        this.store = Objects.requireNonNull(store); this.approval = Objects.requireNonNull(approval);
        timer.setRemoveOnCancelPolicy(true);
        router.register(Op.LIST_SHARES, this::list);
        router.register(Op.ACCESS_REQUEST, this::access);
        router.register(Op.ACCESS_STATUS, this::status);
        sources.register(SourceKind.SHARE, this::resolve);
    }

    @FunctionalInterface private interface Work<T> { T run() throws Exception; }
    private <T> CompletableFuture<T> track() {
        var result = new CompletableFuture<T>(); pending.add(result);
        result.whenComplete((v, e) -> pending.remove(result));
        if (closed) result.completeExceptionally(new IOException("共享服务已关闭"));
        return result;
    }
    private <T> CompletionStage<T> async(Work<T> action) {
        var result = this.<T>track();
        execute(result, () -> { requireReady(); return action.run(); });
        return result;
    }
    private <T> void execute(CompletableFuture<T> result, Work<T> action) {
        if (result.isDone()) return;
        try { worker.execute(() -> {
            if (result.isDone()) return;
            try { result.complete(action.run()); } catch (Exception e) { result.completeExceptionally(e); }
        }); } catch (RejectedExecutionException e) { result.completeExceptionally(new RpcFailure(ErrorCode.BUSY, "共享服务繁忙或已关闭")); }
    }
    private void requireReady() throws RpcFailure {
        if (backgroundFailure != null) throw backgroundFailure;
        if (!ready || closed) throw new RpcFailure(ErrorCode.BUSY, "共享服务尚未就绪或已关闭");
    }

    @Override public void start() {
        synchronized (lock) {
            if (closed) throw new IllegalStateException("共享服务已关闭");
            if (ready) return;
            var loadedResources = new LinkedHashMap<UUID, Published>();
            var loadedGrants = new LinkedHashMap<UUID, Grant>();
            try {
                for (var entry : store.list(RESOURCES)) {
                    Published item = codec.decode(entry.json(), Published.class);
                    if (item == null || item.id() == null || !entry.key().equals(item.id().toString())
                            || item.path() == null || !Path.of(item.path()).isAbsolute() || item.info() == null
                            || !item.id().equals(item.info().id())) throw new IllegalArgumentException("损坏的共享资源记录");
                    validateInfo(item.info());
                    loadedResources.put(item.id(), item);
                }
                if (loadedResources.size() > MAX_ENTRIES) throw new IllegalArgumentException("资源记录超限");
                for (var entry : store.list(GRANTS)) {
                    Grant grant = codec.decode(entry.json(), Grant.class);
                    if (grant == null || grant.requestId() == null || !entry.key().equals(grant.requestId().toString())
                            || grant.resourceId() == null || grant.peerId() == null || grant.purpose() == null
                            || grant.decision() == null || grant.createdAt() < 0
                            || (grant.decision() == Decision.ACCEPTED && !validToken(grant.token())))
                        throw new IllegalArgumentException("损坏的共享授权记录");
                    if (grant.decision() == Decision.PENDING || !loadedResources.containsKey(grant.resourceId())) {
                        grant = decided(grant, Decision.REJECTED, null);
                        store.put(GRANTS, entry.key(), codec.encode(grant));
                    }
                    loadedGrants.put(grant.requestId(), grant);
                }
                if (loadedGrants.size() > MAX_ENTRIES) throw new IllegalArgumentException("授权记录超限");
            } catch (RuntimeException | IOException e) {
                throw new StoreFailure("恢复共享资源或授权失败", e);
            }
            resources.clear(); resources.putAll(loadedResources);
            grants.clear(); grants.putAll(loadedGrants);
            updateSnapshot(); ready = true;
        }
    }

    @Override public CompletionStage<ResourceInfo> publish(Path input) {
        return async(() -> {
            Path path = ResourcePaths.checked(Objects.requireNonNull(input));
            if (path.getFileName() == null) throw new IOException("不能发布磁盘根目录");
            ContractRules.requireRelativePath(path.getFileName().toString());
            UUID id;
            PublicationFence fence;
            long expectedVersion;
            synchronized (lock) {
                id = resources.values().stream().filter(p -> Path.of(p.path()).equals(path)).map(Published::id)
                        .findFirst().orElseGet(UUID::randomUUID);
                fence = publications.computeIfAbsent(path, ignored -> new PublicationFence());
                fence.active++; expectedVersion = fence.version;
            }
            try {
            // Hashing/recursion belong to B. This background worker waits on B's asynchronous scanner.
            Manifest manifest;
            try { manifest = transfers.scan(id, path).toCompletableFuture().get(120, TimeUnit.SECONDS); }
            catch (ExecutionException e) { throw new IOException("资源扫描失败", e.getCause()); }
            if (manifest == null || manifest.entries() == null || manifest.entries().size() > MAX_ENTRIES
                    || !id.equals(manifest.sourceId())) throw new IOException("扫描清单无效");
            long size = 0;
            for (var entry : manifest.entries()) {
                if (entry == null || entry.kind() == null || entry.size() < 0) throw new IOException("扫描清单条目无效");
                if (entry.kind() == EntryKind.FILE) size = Math.addExact(size, entry.size());
            }
            ResourcePaths.checked(path);
            var info = new ResourceInfo(id, path.getFileName().toString(), Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS),
                    size, Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toMillis());
            validateInfo(info);
            synchronized (lock) {
                requireReady();
                if (fence.version != expectedVersion)
                    throw new RpcFailure(ErrorCode.CONFLICT, "扫描期间资源已取消发布，请重新选择发布");
                // Concurrent publication of the same path must retain its original UUID.
                var existing = resources.values().stream().filter(p -> Path.of(p.path()).equals(path)).findFirst();
                if (existing.isPresent() && !existing.get().id().equals(id)) return existing.get().info();
                if (!resources.containsKey(id) && resources.size() >= MAX_ENTRIES) throw new IOException("共享资源数量已达上限");
                long publishedAt = resources.containsKey(id) ? resources.get(id).publishedAt() : System.currentTimeMillis();
                var value = new Published(id, path.toString(), info, publishedAt);
                var projected = new ArrayList<>(snapshot); projected.removeIf(i -> i.id().equals(id)); projected.add(info);
                if (codec.encode(new ResourceList(projected)).getBytes(StandardCharsets.UTF_8).length > MAX_JSON_BYTES - 1024)
                    throw new IOException("共享资源列表超限");
                synchronized (store) {
                    com.peerspace.internal.LocalRoots.check(store, codec, path, false);
                    store.put(RESOURCES, id.toString(), codec.encode(value));
                }
                resources.put(id, value); updateSnapshot();
            }
            return info;
            } finally {
                synchronized (lock) { if (--fence.active == 0) publications.remove(path, fence); }
            }
        });
    }

    @Override public CompletionStage<Void> unpublish(UUID id) {
        return async(() -> {
            Objects.requireNonNull(id);
            synchronized (lock) {
                requireReady();
                // Remove durable publication first. A crash or a later grant-write failure still revokes access.
                store.remove(RESOURCES, id.toString());
                Published removed = resources.remove(id);
                if (removed != null) {
                    PublicationFence fence = publications.get(Path.of(removed.path()));
                    if (fence != null) fence.version++;
                }
                updateSnapshot();
                for (var grant : List.copyOf(grants.values())) if (grant.resourceId().equals(id)) {
                    var revoked = decided(grant, Decision.REJECTED, null);
                    grants.put(grant.requestId(), revoked);
                    store.put(GRANTS, grant.requestId().toString(), codec.encode(revoked));
                }
            }
            return null;
        });
    }

    private void updateSnapshot() { snapshot = resources.values().stream().map(Published::info).toList(); }
    @Override public List<ResourceInfo> localResources() { return snapshot; }
    private RpcReply list(RpcContext context, String body) throws IOException {
        requireReady(); peer(context);
        decode(body, Empty.class);
        return reply(new ResourceList(snapshot));
    }
    private static Peer peer(RpcContext context) throws RpcFailure {
        if (context == null || context.remote() == null || context.remote().id() == null
                || context.remote().name() == null || context.remote().name().isBlank()
                || context.remote().name().getBytes(StandardCharsets.UTF_8).length > 2048
                || context.remote().name().chars().anyMatch(Character::isISOControl))
            throw new RpcFailure(ErrorCode.BAD_REQUEST, "缺少有效请求设备");
        return context.remote();
    }
    private <T> T decode(String json, Class<T> type) throws RpcFailure {
        try {
            T value = codec.decode(json, type);
            if (value == null) throw new IllegalArgumentException();
            return value;
        } catch (RuntimeException e) { throw new RpcFailure(ErrorCode.BAD_REQUEST, "共享请求格式错误"); }
    }
    private RpcReply reply(Object body) { return new RpcReply(codec.encode(body), new byte[0]); }
    private RpcReply access(RpcContext context, String body) throws IOException {
        requireReady(); Peer remote = peer(context);
        var request = decode(body, AccessRequest.class);
        if (request.id() == null || request.resourceId() == null || request.purpose() == null)
            throw new RpcFailure(ErrorCode.BAD_REQUEST, "访问请求字段不完整");
        Grant grant;
        Published resource;
        synchronized (lock) {
            requireReady();
            Grant old = grants.get(request.id());
            if (old != null) {
                if (!old.peerId().equals(remote.id()) || !old.resourceId().equals(request.resourceId()) || old.purpose() != request.purpose())
                    throw new RpcFailure(ErrorCode.BAD_REQUEST, "请求 ID 已被其他参数使用");
                return reply(accessReply(expire(old)));
            }
            resource = resources.get(request.resourceId());
            if (resource == null) throw new RpcFailure(ErrorCode.NOT_FOUND, "资源未发布");
            if (request.purpose() == AccessPurpose.SUBSCRIBE && !resource.info().directory())
                throw new RpcFailure(ErrorCode.BAD_REQUEST, "仅文件夹支持订阅");
            if (grants.size() >= MAX_ENTRIES) throw new RpcFailure(ErrorCode.BUSY, "授权记录已达上限");
            grant = new Grant(request.id(), request.resourceId(), remote.id(), request.purpose(), Decision.PENDING, null, System.currentTimeMillis());
            saveGrant(grant);
        }
        Grant captured = grant;
        try {
            String purpose = switch (request.purpose()) { case DOWNLOAD -> "下载"; case PREVIEW -> "预览"; case SUBSCRIBE -> "订阅文件夹"; };
            approval.confirm(new Approval(remote.id(), remote.name(), "共享资源访问确认",
                    "设备「" + remote.name() + "」申请" + purpose + "「" + resource.info().name()
                    + "」。允许后，该设备可持续访问此资源及后续更新，直到你取消发布。"))
                    .whenComplete((accepted, error) -> finishLater(captured, error == null && Boolean.TRUE.equals(accepted)));
            timer.schedule(() -> finishLater(captured, false), approvalMillis, TimeUnit.MILLISECONDS);
        } catch (RuntimeException e) {
            synchronized (lock) { finish(captured, false); }
            throw new IOException("无法发起审批", e);
        }
        // Even a synchronously answered dialog does not change the initial PENDING response.
        return reply(new AccessReply(Decision.PENDING, null));
    }
    private void finishLater(Grant grant, boolean accepted) {
        try { worker.execute(() -> { synchronized (lock) {
            try { finish(grant, accepted); }
            catch (RuntimeException e) { backgroundFailure = new StoreFailure("审批决定持久化失败，共享服务已停止接受访问", e); }
        } }); }
        catch (RejectedExecutionException e) {
            // Keep PENDING, never allow on overload; STATUS/resolve enforce the deadline.
        }
    }
    private void finish(Grant original, boolean accepted) {
        if (closed || !ready) return;
        Grant current = grants.get(original.requestId());
        if (current == null || current.decision() != Decision.PENDING) return;
        boolean allow = accepted && resources.containsKey(current.resourceId())
                && System.currentTimeMillis() - current.createdAt() < approvalMillis;
        byte[] bytes = new byte[32];
        if (allow) random.nextBytes(bytes);
        saveGrant(decided(current, allow ? Decision.ACCEPTED : Decision.REJECTED,
                allow ? Base64.getUrlEncoder().withoutPadding().encodeToString(bytes) : null));
    }
    private void saveGrant(Grant grant) {
        store.put(GRANTS, grant.requestId().toString(), codec.encode(grant));
        grants.put(grant.requestId(), grant);
    }
    private static Grant decided(Grant grant, Decision decision, String token) {
        return new Grant(grant.requestId(), grant.resourceId(), grant.peerId(), grant.purpose(), decision, token, grant.createdAt());
    }
    private Grant expire(Grant grant) {
        if (grant.decision() == Decision.PENDING && System.currentTimeMillis() - grant.createdAt() >= approvalMillis) {
            grant = decided(grant, Decision.REJECTED, null); saveGrant(grant);
        }
        return grant;
    }
    private AccessReply accessReply(Grant grant) {
        if (grant.decision() == Decision.ACCEPTED && resources.containsKey(grant.resourceId()))
            return new AccessReply(Decision.ACCEPTED, new SourceRef(SourceKind.SHARE, grant.resourceId(), grant.token()));
        return new AccessReply(grant.decision() == Decision.PENDING ? Decision.PENDING : Decision.REJECTED, null);
    }
    private RpcReply status(RpcContext context, String body) throws IOException {
        requireReady(); var remote = peer(context); var request = decode(body, IdRequest.class);
        if (request.id() == null) throw new RpcFailure(ErrorCode.BAD_REQUEST, "缺少请求 ID");
        synchronized (lock) {
            requireReady(); Grant grant = grants.get(request.id());
            if (grant == null || !grant.peerId().equals(remote.id())) throw new RpcFailure(ErrorCode.NOT_AUTHORIZED, "无权查询此请求");
            return reply(accessReply(expire(grant)));
        }
    }
    private Optional<SourcePath> resolve(Peer remote, SourceRef ref) throws IOException {
        requireReady();
        if (remote == null || remote.id() == null || ref == null || ref.kind() != SourceKind.SHARE
                || ref.id() == null || !validToken(ref.token())) return Optional.empty();
        synchronized (lock) {
            requireReady(); Published resource = resources.get(ref.id());
            if (resource == null) return Optional.empty();
            boolean allowed = grants.values().stream().anyMatch(g -> g.decision() == Decision.ACCEPTED
                    && g.peerId().equals(remote.id()) && g.resourceId().equals(ref.id())
                    && MessageDigest.isEqual(g.token().getBytes(StandardCharsets.US_ASCII), ref.token().getBytes(StandardCharsets.US_ASCII)));
            if (!allowed) return Optional.empty();
            try { return Optional.of(new SourcePath(ResourcePaths.checked(Path.of(resource.path())), null)); }
            catch (NoSuchFileException e) { return Optional.empty(); }
        }
    }
    private static boolean validToken(String token) { return token != null && token.matches("[A-Za-z0-9_-]{43}"); }
    private static void validateInfo(ResourceInfo info) throws IOException {
        if (info == null || info.id() == null || info.size() < 0 || info.name() == null || info.name().contains("/"))
            throw new IOException("非法资源信息");
        try { ContractRules.requireRelativePath(info.name()); } catch (IllegalArgumentException e) { throw new IOException("非法资源名称", e); }
    }
    private Peer online(UUID id) throws IOException {
        // Local disappearance is transient; a remote NOT_FOUND means that resource no longer exists.
        return devices.find(id).filter(p -> id.equals(p.id())).orElseThrow(() -> new IOException("设备已离线"));
    }
    private <T> T call(UUID peerId, Op op, Object body, Class<T> type) throws IOException {
        var response = rpc.call(online(peerId), op, codec.encode(body));
        if (response == null || response.payload() == null || response.payload().length != 0) throw new RpcFailure(ErrorCode.BAD_REQUEST, "共享响应含非法负载");
        try { T value = codec.decode(response.bodyJson(), type); if (value == null) throw new IllegalArgumentException(); return value; }
        catch (RuntimeException e) { throw new RpcFailure(ErrorCode.BAD_REQUEST, "共享响应格式错误"); }
    }
    @Override public CompletionStage<List<ResourceInfo>> browse(Peer peer) {
        return async(() -> {
            var list = call(Objects.requireNonNull(peer.id()), Op.LIST_SHARES, new Empty(), ResourceList.class);
            if (list.resources() == null || list.resources().size() > MAX_ENTRIES) throw new IOException("资源列表超限或缺失");
            var ids = new HashSet<UUID>();
            for (var info : list.resources()) { validateInfo(info); if (!ids.add(info.id())) throw new IOException("重复资源 ID"); }
            return List.copyOf(list.resources());
        });
    }
    @Override public CompletionStage<SourceRef> authorize(Peer peer, UUID resourceId, AccessPurpose purpose) {
        var result = this.<SourceRef>track();
        if (peer == null || peer.id() == null || resourceId == null || purpose == null) {
            result.completeExceptionally(new IllegalArgumentException("访问参数不完整")); return result;
        }
        var request = new AccessRequest(UUID.randomUUID(), resourceId, purpose);
        poll(result, peer.id(), request, false, System.nanoTime() + TimeUnit.SECONDS.toNanos(90));
        return result;
    }
    private void poll(CompletableFuture<SourceRef> result, UUID peerId, AccessRequest request, boolean submitted, long deadline) {
        if (result.isDone()) return;
        try { worker.execute(() -> {
            if (result.isDone()) return;
            boolean sent = submitted;
            try {
                requireReady();
                if (System.nanoTime() >= deadline) throw new RpcFailure(ErrorCode.NOT_AUTHORIZED, "访问确认超时");
                AccessReply response = sent ? call(peerId, Op.ACCESS_STATUS, new IdRequest(request.id()), AccessReply.class)
                        : call(peerId, Op.ACCESS_REQUEST, request, AccessReply.class);
                sent = true;
                if (response.decision() == null) throw new RpcFailure(ErrorCode.BAD_REQUEST, "缺少访问决定");
                if (response.decision() == Decision.ACCEPTED) {
                    SourceRef source = response.source();
                    if (source == null || source.kind() != SourceKind.SHARE || !request.resourceId().equals(source.id()) || !validToken(source.token()))
                        throw new RpcFailure(ErrorCode.BAD_REQUEST, "非法共享凭据");
                    result.complete(source); return;
                }
                if (response.source() != null) throw new RpcFailure(ErrorCode.BAD_REQUEST, "未批准响应泄露凭据");
                if (response.decision() == Decision.REJECTED) throw new RpcFailure(ErrorCode.NOT_AUTHORIZED, "发布者拒绝了访问请求");
            } catch (RpcFailure e) {
                if (e.code() != ErrorCode.BUSY && e.code() != ErrorCode.IO_ERROR) {
                    result.completeExceptionally(e); return;
                }
            } catch (IOException e) {
                // Retry transient transport failures using the same business request ID.
            } catch (RuntimeException e) { result.completeExceptionally(e); return; }
            if (System.nanoTime() >= deadline) { result.completeExceptionally(new IOException("访问确认超时或设备离线")); return; }
            boolean next = sent;
            try { timer.schedule(() -> poll(result, peerId, request, next, deadline), 1, TimeUnit.SECONDS); }
            catch (RejectedExecutionException e) { result.completeExceptionally(new IOException("共享服务已关闭", e)); }
        }); } catch (RejectedExecutionException e) { result.completeExceptionally(new RpcFailure(ErrorCode.BUSY, "共享服务繁忙或已关闭")); }
    }
    @Override public void close() {
        synchronized (lock) { if (closed) return; closed = true; ready = false; }
        timer.shutdownNow(); worker.shutdownNow();
        for (var result : pending) result.completeExceptionally(new IOException("共享服务已关闭"));
    }
}
