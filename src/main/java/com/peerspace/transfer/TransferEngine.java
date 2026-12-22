package com.peerspace.transfer;

import com.peerspace.contract.ContractRules;
import com.peerspace.contract.Contracts.*;
import java.io.IOException;
import java.io.EOFException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.HexFormat;
import static com.peerspace.contract.Contracts.*;

/** Receiver-pull transfer engine. All blocking work runs outside the FX thread. */
final class TransferEngine implements TransferService {
    private static final String TASK_NS = "transfer.tasks";
    private static final String OFFER_NS = "transfer.offers";
    private final RpcClient rpc;
    private final Codec codec;
    private final DeviceService devices;
    private final SourceRegistry sources;
    private final StateStore store;
    private final ApprovalService approval;
    private final Path dataDir;
    private final Map<UUID, AbstractTransferTask> tasks = new ConcurrentHashMap<>();
    private final Map<UUID, IncomingOffer> incoming = new ConcurrentHashMap<>();
    private final Map<UUID, ManifestCache> cache = new ConcurrentHashMap<>();
    private final ExecutorService io = new ThreadPoolExecutor(4, 4, 30, TimeUnit.SECONDS,
        new LinkedBlockingQueue<>(128), new ThreadPoolExecutor.AbortPolicy());
    private final ThreadPoolExecutor downloads = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS,
        new LinkedBlockingQueue<>(128), new ThreadPoolExecutor.AbortPolicy());
    private final ScheduledExecutorService timer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
    private final SecureRandom random = new SecureRandom();
    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();

    TransferEngine(RpcClient rpc, RpcRouter router, Codec codec, DeviceService devices,
            SourceRegistry sources, StateStore store, ApprovalService approval, Path dataDir) {
        this.rpc = java.util.Objects.requireNonNull(rpc);
        this.codec = java.util.Objects.requireNonNull(codec);
        this.devices = java.util.Objects.requireNonNull(devices);
        this.sources = java.util.Objects.requireNonNull(sources);
        this.store = java.util.Objects.requireNonNull(store);
        this.approval = java.util.Objects.requireNonNull(approval);
        this.dataDir = java.util.Objects.requireNonNull(dataDir).toAbsolutePath().normalize();
        sources.register(SourceKind.OFFER, this::resolveOffer);
        router.register(Op.OFFER, this::onOffer);
        router.register(Op.OFFER_STATUS, this::onOfferStatus);
        router.register(Op.TRANSFER_CONTROL, this::onControl);
        router.register(Op.GET_MANIFEST, this::onManifest);
        router.register(Op.GET_BLOCK, this::onBlock);
    }

    @Override public void start() {
        if (!started.compareAndSet(false, true)) return;
        for (StoredEntry entry : store.list(TASK_NS)) {
            Saved saved = codec.decode(entry.json(), Saved.class);
            AbstractTransferTask task = saved.direction() == Direction.SEND
                ? new SendTask(saved) : new ReceiveTask(saved);
            if (!ContractRules.terminal(task.state)) {
                task.state = TransferState.INTERRUPTED;
                task.message = "Interrupted by restart; resume when the peer is available";
                persist(task);
            }
            tasks.put(task.id, task);
        }
        for (StoredEntry entry : store.list(OFFER_NS)) {
            OfferSaved saved = codec.decode(entry.json(), OfferSaved.class);
            if (saved.incoming()) {
                IncomingOffer offer = new IncomingOffer(saved.peerId(), saved.info(), saved.decision());
                offer.cancelled = saved.cancelled();
                if (offer.decision == Decision.PENDING) {
                    offer.decision = Decision.REJECTED;
                    saveOffer(offer);
                }
                incoming.put(offer.info.id(), offer);
            }
        }
        refreshLimit();
        timer.scheduleAtFixedRate(this::refreshLimit, 1, 1, TimeUnit.SECONDS);
        timer.scheduleAtFixedRate(this::pollSenders, 1, 1, TimeUnit.SECONDS);
        timer.scheduleAtFixedRate(this::retryAcceptedOffers, 5, 5, TimeUnit.SECONDS);
    }

    @Override public CompletionStage<UUID> send(Peer target, Path source) {
        return async(() -> {
            requireStarted();
            if (target == null || target.id() == null || target.id().equals(devices.localId()) || source == null)
                throw new IllegalArgumentException("target/source");
            UUID id = UUID.randomUUID();
            Manifest manifest = TransferFiles.scan(id, source);
            Path absolute = source.toAbsolutePath().normalize();
            String token = token();
            SourceRef ref = new SourceRef(SourceKind.OFFER, id, token);
            OfferInfo info = new OfferInfo(id, ref, manifest.revision(), manifest.rootName(),
                manifest.directory(), (int) manifest.entries().stream().filter(e -> e.kind() == EntryKind.FILE).count(),
                manifest.entries().stream().filter(e -> e.kind() == EntryKind.FILE).mapToLong(Entry::size).sum());
            SendTask task = new SendTask(target, absolute, manifest, token);
            task.state = TransferState.WAITING_APPROVAL;
            synchronized (tasks) {
                if (tasks.containsKey(id)) throw new IllegalStateException("duplicate task");
                persist(task);
                try {
                    saveOutgoingOffer(task, info);
                    tasks.put(id, task);
                    io.execute(() -> submitOffer(task, info));
                } catch (RuntimeException failure) {
                    discardRegistration(task, failure, OFFER_NS, TASK_NS);
                    throw failure;
                }
            }
            return id;
        });
    }

    @Override public CompletionStage<Manifest> scan(UUID sourceId, Path source) {
        return async(() -> TransferFiles.scan(sourceId, source));
    }

    @Override public CompletionStage<Manifest> manifest(Peer peer, SourceRef source) {
        return async(() -> fetchManifest(peer, source));
    }

    private Manifest fetchManifest(Peer peer, SourceRef source) throws IOException {
        requireStarted();
        if (peer == null || source == null) throw new IllegalArgumentException("peer/source");
        RpcReply reply = rpc.call(peer, Op.GET_MANIFEST, codec.encode(new ManifestRequest(source)));
        if (reply.payload() == null || reply.payload().length != 0)
            throw new IntegrityFailure("Unexpected manifest payload");
        Manifest result = codec.decode(reply.bodyJson(), Manifest.class);
        TransferFiles.validate(result);
        if (!result.sourceId().equals(source.id())) throw new IntegrityFailure("Wrong manifest source");
        if (codec.encode(result).getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_JSON_BYTES)
            throw new IntegrityFailure("Manifest JSON exceeds limit");
        return result;
    }

    @Override public CompletionStage<UUID> download(DownloadSpec spec) {
        return async(() -> {
            requireStarted();
            validateSpec(spec);
            if (codec.encode(spec.manifest()).getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_JSON_BYTES)
                throw new IllegalArgumentException("Manifest exceeds wire limit");
            synchronized (tasks) {
                AbstractTransferTask existing = tasks.get(spec.id());
                if (existing != null) {
                    if (existing instanceof ReceiveTask receive && receive.sameSpec(spec)) return spec.id();
                    throw new IllegalArgumentException("Task ID already used with different specification");
                }
                ReceiveTask task = new ReceiveTask(spec);
                task.state = TransferState.QUEUED;
                persist(task);
                tasks.put(task.id, task);
                try {
                    downloads.execute(task::run);
                } catch (RuntimeException failure) {
                    discardRegistration(task, failure, TASK_NS);
                    throw failure;
                }
                return task.id;
            }
        });
    }

    @Override public CompletionStage<TransferView> await(UUID id) {
        AbstractTransferTask task = tasks.get(id);
        if (task == null) return CompletableFuture.failedFuture(new IllegalArgumentException("Unknown transfer"));
        return task.terminal;
    }

    @Override public CompletionStage<Void> control(UUID id, Control control) {
        return async(() -> {
            requireStarted();
            AbstractTransferTask task = tasks.get(id);
            if (task == null || control == null) throw new IllegalArgumentException("Unknown task/control");
            if (task instanceof SendTask send) {
                Peer peer = currentPeer(send.peer);
                RpcReply reply = rpc.call(peer, Op.TRANSFER_CONTROL,
                    codec.encode(new ControlRequest(id, control)));
                if (reply.payload() == null || reply.payload().length != 0)
                    throw new IOException("Unexpected control payload");
                updateSender(send, codec.decode(reply.bodyJson(), TransferView.class));
            } else {
                localControl((ReceiveTask) task, control);
            }
            return null;
        });
    }

    @Override public List<TransferView> transfers() {
        return tasks.values().stream().map(AbstractTransferTask::view)
            .sorted(Comparator.comparing(TransferView::name).thenComparing(TransferView::id))
            .toList();
    }

    @Override public void close() {
        if (!closed.compareAndSet(false, true)) return;
        timer.shutdownNow();
        downloads.shutdownNow();
        io.shutdownNow();
        for (AbstractTransferTask task : tasks.values()) {
            if (!ContractRules.terminal(task.state) && task.state != TransferState.PAUSED) {
                task.state = TransferState.INTERRUPTED;
                task.message = "Application closed";
                persist(task);
            }
        }
        try {
            timer.awaitTermination(5, TimeUnit.SECONDS);
            downloads.awaitTermination(5, TimeUnit.SECONDS);
            io.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
    }

    private <T> CompletionStage<T> async(CheckedSupplier<T> action) {
        if (closed.get()) return CompletableFuture.failedFuture(new IllegalStateException("Transfer service closed"));
        return CompletableFuture.supplyAsync(() -> {
            try { return action.get(); }
            catch (Exception ex) { throw new java.util.concurrent.CompletionException(ex); }
        }, io);
    }

    @FunctionalInterface private interface CheckedSupplier<T> { T get() throws Exception; }

    private void requireStarted() {
        if (!started.get() || closed.get()) throw new IllegalStateException("Transfer service is not running");
    }

    private String token() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    // Only for a new task whose worker was never accepted by its executor.
    private void discardRegistration(AbstractTransferTask task, RuntimeException failure, String... namespaces) {
        tasks.remove(task.id, task);
        task.terminal.completeExceptionally(failure);
        for (String namespace : namespaces) {
            try { store.remove(namespace, task.id.toString()); }
            catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
        }
    }

    private void persist(AbstractTransferTask task) {
        store.put(TASK_NS, task.id.toString(), codec.encode(task.saved()));
    }

    private void saveOutgoingOffer(SendTask task, OfferInfo info) {
        store.put(OFFER_NS, info.id().toString(), codec.encode(new OfferSaved(false,
            task.peer.id(), info, Decision.PENDING, false)));
    }

    private void saveOffer(IncomingOffer offer) {
        store.put(OFFER_NS, offer.info.id().toString(), codec.encode(new OfferSaved(true,
            offer.peerId, offer.info, offer.decision, offer.cancelled)));
    }

    private void refreshLimit() {
        int desired = devices.settings().parallelism();
        if (desired < 1 || desired > 4) throw new IllegalStateException("Invalid transfer parallelism");
        int current = downloads.getCorePoolSize();
        if (desired > current) {
            downloads.setMaximumPoolSize(desired);
            downloads.setCorePoolSize(desired);
        } else if (desired < current) {
            downloads.setCorePoolSize(desired);
            downloads.setMaximumPoolSize(desired);
        }
    }

    private void queue(ReceiveTask task) {
        synchronized (task) {
            if (task.state == TransferState.CANCELLED) return;
            task.state = TransferState.QUEUED;
            persist(task);
        }
        if (!task.workerActive.get()) downloads.execute(task::run);
    }

    private Peer currentPeer(Peer original) throws IOException {
        return devices.find(original.id()).orElseThrow(() -> new IOException("Peer is offline"));
    }

    private static void validateSpec(DownloadSpec spec) {
        if (spec == null || spec.id() == null || spec.peer() == null || spec.source() == null
            || spec.destinationRoot() == null || spec.files() == null || spec.kind() == null)
            throw new IllegalArgumentException("download spec");
        TransferFiles.validate(spec.manifest());
        if (!spec.manifest().sourceId().equals(spec.source().id())) throw new IllegalArgumentException("source ID");
        Set<String> names = new java.util.HashSet<>();
        Set<String> remoteNames = new java.util.HashSet<>();
        Map<String, Entry> entries = new HashMap<>();
        spec.manifest().entries().forEach(e -> entries.put(e.path(), e));
        for (FilePlan plan : spec.files()) {
            if (plan == null || plan.remotePath() == null || plan.targetPath() == null
                || plan.reuseBlocks() == null || !names.add(plan.targetPath())
                || !remoteNames.add(plan.remotePath()))
                throw new IllegalArgumentException("file plan");
            Entry entry = entries.get(plan.remotePath());
            if (entry == null || entry.kind() != EntryKind.FILE)
                throw new IllegalArgumentException("Plan references missing file");
            ContractRules.requireRelativePath(plan.targetPath());
            if (plan.baseSha256() != null && !ContractRules.isSha256(plan.baseSha256()))
                throw new IllegalArgumentException("base hash");
            int last = -1;
            for (Integer index : plan.reuseBlocks()) {
                if (index == null || index <= last || index >= ContractRules.blockCount(entry.size()))
                    throw new IllegalArgumentException("reuse block list");
                last = index;
            }
            if (!plan.reuseBlocks().isEmpty() && plan.baseSha256() == null)
                throw new IllegalArgumentException("reuse requires base hash");
        }
    }

    private Optional<SourcePath> resolveOffer(Peer remote, SourceRef ref) {
        if (remote == null || ref == null || ref.kind() != SourceKind.OFFER || ref.id() == null
            || ref.token() == null) return Optional.empty();
        AbstractTransferTask candidate = tasks.get(ref.id());
        if (!(candidate instanceof SendTask task)
            || !task.peer.id().equals(remote.id())
            || !constantTimeEquals(task.token, ref.token())
            || ContractRules.terminal(task.state))
            return Optional.empty();
        return Optional.of(new SourcePath(task.source, task.manifest.revision()));
    }

    private static boolean constantTimeEquals(String left, String right) {
        return java.security.MessageDigest.isEqual(
            left.getBytes(java.nio.charset.StandardCharsets.US_ASCII),
            right.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }

    private RpcReply onOffer(RpcContext context, String body) throws IOException {
        requireStarted();
        OfferInfo info = decode(body, OfferInfo.class);
        if (context == null || context.remote() == null || info == null || info.id() == null
            || info.source() == null || info.source().kind() != SourceKind.OFFER
            || !info.id().equals(info.source().id()) || !ContractRules.isSha256(info.revision())
            || info.source().token() == null || info.source().token().length() != 43
            || info.source().token().matches("[A-Za-z0-9_-]{43}") == false
            || info.rootName() == null || !info.directory() && info.fileCount() != 1
            || info.fileCount() < 0 || info.totalBytes() < 0
            || info.totalBytes() > MAX_FILE_BYTES * MAX_ENTRIES)
            throw new RpcFailure(ErrorCode.BAD_REQUEST, "Invalid offer");
        try {
            ContractRules.requireRelativePath(info.rootName());
            if (info.rootName().contains("/")) throw new IllegalArgumentException("root name");
        } catch (IllegalArgumentException ex) {
            throw new RpcFailure(ErrorCode.BAD_REQUEST, "Invalid offer name");
        }
        IncomingOffer existing = incoming.get(info.id());
        if (existing != null) {
            if (!existing.peerId.equals(context.remote().id()) || !existing.info.equals(info))
                throw new RpcFailure(ErrorCode.CONFLICT, "Offer ID already used");
            return body(new DecisionReply(existing.decision));
        }
        IncomingOffer offer = new IncomingOffer(context.remote().id(), info, Decision.PENDING);
        if (incoming.putIfAbsent(info.id(), offer) != null) return onOffer(context, body);
        saveOffer(offer);
        Approval request = new Approval(context.remote().id(), context.remote().name(),
            "Accept file transfer?", info.rootName() + " (" + info.totalBytes() + " bytes)");
        try {
            approval.confirm(request).whenComplete((accepted, failure) -> {
                synchronized (offer) {
                    if (offer.decision != Decision.PENDING || offer.cancelled || closed.get()) return;
                    offer.decision = failure == null && Boolean.TRUE.equals(accepted)
                        ? Decision.ACCEPTED : Decision.REJECTED;
                    saveOffer(offer);
                }
                if (offer.decision == Decision.ACCEPTED)
                    beginApprovedOffer(context.remote(), offer);
            });
        } catch (RuntimeException ex) {
            offer.decision = Decision.REJECTED;
            saveOffer(offer);
        }
        return body(new DecisionReply(offer.decision));
    }

    private void beginApprovedOffer(Peer peer, IncomingOffer offer) {
        if (!offer.fetching.compareAndSet(false, true)) return;
        manifest(peer, offer.info.source()).whenComplete((manifest, error) -> {
            if (offer.decision != Decision.ACCEPTED || offer.cancelled || closed.get()) {
                offer.fetching.set(false);
                return;
            }
            if (error != null) {
                offer.failure = "Manifest request failed: " + error.getMessage();
                offer.fetching.set(false);
                return;
            }
            if (!manifest.revision().equals(offer.info.revision())
                || !manifest.rootName().equals(offer.info.rootName())
                || manifest.directory() != offer.info.directory()
                || manifest.entries().stream().filter(e -> e.kind() == EntryKind.FILE).count()
                    != offer.info.fileCount()
                || manifest.entries().stream().filter(e -> e.kind() == EntryKind.FILE)
                    .mapToLong(Entry::size).sum() != offer.info.totalBytes()) {
                offer.failure = "Offered source changed";
                offer.permanentFailure = true;
                offer.fetching.set(false);
                return;
            }
            try {
                Path base = devices.settings().downloadDir().toAbsolutePath().normalize();
                prepareRoot(base);
                Path destination = manifest.directory()
                    ? uniqueDirectory(base, manifest.rootName()) : base;
                String quickFileTarget = manifest.directory() ? null
                    : uniqueFileName(base, manifest.rootName());
                List<FilePlan> plans = manifest.entries().stream()
                    .filter(e -> e.kind() == EntryKind.FILE)
                    .map(e -> new FilePlan(e.path(),
                        quickFileTarget == null ? e.path() : quickFileTarget,
                        null, List.<Integer>of())).toList();
                DownloadSpec spec = new DownloadSpec(offer.info.id(), peer, offer.info.source(),
                    manifest, destination, plans, manifest.directory(), TransferKind.QUICK);
                if (offer.cancelled) {
                    offer.fetching.set(false);
                    return;
                }
                download(spec).whenComplete((id, queueError) -> {
                    if (queueError != null) {
                        offer.failure = "Could not queue transfer: " + queueError.getMessage();
                        offer.permanentFailure = true;
                    } else {
                        offer.failure = null;
                        if (offer.cancelled) control(id, Control.CANCEL);
                    }
                    offer.fetching.set(false);
                });
            } catch (Exception ex) {
                offer.failure = "Could not queue transfer: " + ex.getMessage();
                offer.permanentFailure = true;
                offer.fetching.set(false);
            }
        });
    }

    private void retryAcceptedOffers() {
        for (IncomingOffer offer : incoming.values()) {
            if (offer.decision != Decision.ACCEPTED || offer.cancelled || offer.permanentFailure
                || tasks.containsKey(offer.info.id()) || offer.fetching.get()) continue;
            devices.find(offer.peerId).ifPresent(peer -> beginApprovedOffer(peer, offer));
        }
    }

    private static Path uniqueDirectory(Path base, String name) throws IOException {
        for (int i = 0; i < 10_000; i++) {
            String candidate = i == 0 ? name : name + " (" + i + ")";
            Path result = TransferFiles.resolve(base, candidate);
            if (!Files.exists(result, LinkOption.NOFOLLOW_LINKS)) {
                Files.createDirectory(result);
                return result;
            }
        }
        throw new IOException("No free download directory");
    }

    private static String uniqueFileName(Path base, String name) throws IOException {
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        for (int i = 0; i < 10_000; i++) {
            String candidate = i == 0 ? name : stem + " (" + i + ")" + extension;
            ContractRules.requireRelativePath(candidate);
            if (!Files.exists(TransferFiles.resolve(base, candidate), LinkOption.NOFOLLOW_LINKS))
                return candidate;
        }
        throw new IOException("No free download filename");
    }

    private RpcReply onOfferStatus(RpcContext context, String body) throws IOException {
        requireStarted();
        IdRequest request = decode(body, IdRequest.class);
        if (request == null || request.id() == null || context == null || context.remote() == null)
            throw new RpcFailure(ErrorCode.BAD_REQUEST, "Invalid status request");
        IncomingOffer offer = incoming.get(request.id());
        if (offer == null) throw new RpcFailure(ErrorCode.NOT_FOUND, "Unknown offer");
        if (!offer.peerId.equals(context.remote().id()))
            throw new RpcFailure(ErrorCode.NOT_AUTHORIZED, "Offer belongs to another peer");
        AbstractTransferTask task = tasks.get(request.id());
        if (task != null) return body(task.view());
        TransferState state = offer.cancelled ? TransferState.CANCELLED
            : offer.decision == Decision.REJECTED ? TransferState.REJECTED
            : offer.failure != null
                ? (offer.permanentFailure ? TransferState.FAILED : TransferState.INTERRUPTED)
                : TransferState.WAITING_APPROVAL;
        return body(new TransferView(request.id(), TransferKind.QUICK, Direction.RECEIVE,
            offer.peerId, offer.info.rootName(), state, offer.info.totalBytes(),
            0, 0, 0, offer.failure == null ? offer.decision.name() : offer.failure));
    }

    private RpcReply onControl(RpcContext context, String body) throws IOException {
        requireStarted();
        ControlRequest request = decode(body, ControlRequest.class);
        if (request == null || request.id() == null || request.control() == null
            || context == null || context.remote() == null)
            throw new RpcFailure(ErrorCode.BAD_REQUEST, "Invalid control request");
        IncomingOffer offer = incoming.get(request.id());
        if (offer == null) throw new RpcFailure(ErrorCode.NOT_FOUND, "Unknown offer");
        if (!offer.peerId.equals(context.remote().id()))
            throw new RpcFailure(ErrorCode.NOT_AUTHORIZED, "Offer belongs to another peer");
        AbstractTransferTask task = tasks.get(request.id());
        if (!(task instanceof ReceiveTask receive)) {
            if (request.control() == Control.CANCEL && offer.decision != Decision.REJECTED) {
                offer.cancelled = true;
                offer.decision = Decision.REJECTED;
                saveOffer(offer);
                return body(new TransferView(request.id(), TransferKind.QUICK, Direction.RECEIVE,
                    offer.peerId, offer.info.rootName(), TransferState.CANCELLED,
                    offer.info.totalBytes(), 0, 0, 0, "Cancelled before approval"));
            }
            throw new RpcFailure(ErrorCode.BUSY, "Receiving task is not ready");
        }
        try { localControl(receive, request.control()); }
        catch (IllegalStateException ex) { throw new RpcFailure(ErrorCode.CONFLICT, ex.getMessage()); }
        return body(receive.view());
    }

    private RpcReply onManifest(RpcContext context, String body) throws IOException {
        requireStarted();
        ManifestRequest request = decode(body, ManifestRequest.class);
        if (request == null || request.source() == null)
            throw new RpcFailure(ErrorCode.BAD_REQUEST, "Invalid manifest request");
        SourcePath source = authorized(context, request.source());
        Manifest manifest;
        try { manifest = TransferFiles.scan(request.source().id(), source.path()); }
        catch (IOException ex) { throw new RpcFailure(ErrorCode.STALE_SOURCE, ex.getMessage()); }
        if (source.pinnedRevision() != null && !source.pinnedRevision().equals(manifest.revision()))
            throw new RpcFailure(ErrorCode.STALE_SOURCE,
                "Offered source changed (" + source.pinnedRevision() + " -> " + manifest.revision() + ")");
        if (codec.encode(manifest).getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_JSON_BYTES)
            throw new RpcFailure(ErrorCode.LIMIT_EXCEEDED, "Manifest exceeds wire limit");
        if (cache.size() >= 64) cache.keySet().stream().findFirst().ifPresent(cache::remove);
        cache.put(request.source().id(), new ManifestCache(source.path(), manifest));
        return body(manifest);
    }

    private RpcReply onBlock(RpcContext context, String body) throws IOException {
        requireStarted();
        BlockRequest request = decode(body, BlockRequest.class);
        if (request == null || request.source() == null || request.revision() == null
            || request.path() == null || request.index() < 0)
            throw new RpcFailure(ErrorCode.BAD_REQUEST, "Invalid block request");
        SourcePath source = authorized(context, request.source());
        ManifestCache cached = cache.get(request.source().id());
        if (cached == null || !cached.manifest.revision().equals(request.revision())
            || !cached.path.equals(source.path()))
            throw new RpcFailure(ErrorCode.STALE_SOURCE, "Request manifest again");
        Entry entry = cached.manifest.entries().stream()
            .filter(e -> e.kind() == EntryKind.FILE && e.path().equals(request.path()))
            .findFirst().orElseThrow(() -> new RpcFailure(ErrorCode.NOT_FOUND, "Unknown file"));
        if (request.index() >= ContractRules.blockCount(entry.size()))
            throw new RpcFailure(ErrorCode.BAD_REQUEST, "Invalid block index");
        Path file = cached.manifest.directory()
            ? TransferFiles.resolve(cached.path, entry.path()) : cached.path;
        TransferFiles.rejectLink(file);
        long modified = Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS).toMillis();
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
            || Files.size(file) != entry.size() || modified != entry.modifiedAt())
            throw new RpcFailure(ErrorCode.STALE_SOURCE, "Source changed");
        int length = ContractRules.blockSize(entry.size(), request.index());
        byte[] bytes = new byte[length];
        try (SeekableByteChannel input = Files.newByteChannel(file,
                Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS))) {
            input.position((long) request.index() * BLOCK_BYTES);
            readFully(input, bytes);
        }
        String hash = ContractRules.sha256(bytes);
        if (!hash.equals(entry.blockHashes().get(request.index()))
            || Files.size(file) != entry.size()
            || Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS).toMillis() != modified)
            throw new RpcFailure(ErrorCode.STALE_SOURCE, "Source changed during block read");
        return new RpcReply(codec.encode(new BlockReply(request.index(), length, hash)), bytes);
    }

    private SourcePath authorized(RpcContext context, SourceRef ref) throws IOException {
        if (context == null || context.remote() == null || ref == null || ref.kind() == null
            || ref.id() == null || ref.token() == null)
            throw new RpcFailure(ErrorCode.BAD_REQUEST, "Invalid source reference");
        return sources.resolve(context.remote(), ref)
            .orElseThrow(() -> new RpcFailure(ErrorCode.NOT_AUTHORIZED, "Source access denied"));
    }

    private <T> T decode(String json, Class<T> type) throws RpcFailure {
        try { return codec.decode(json, type); }
        catch (RuntimeException ex) { throw new RpcFailure(ErrorCode.BAD_REQUEST, "Invalid request JSON"); }
    }

    private RpcReply body(Object value) {
        return new RpcReply(codec.encode(value), new byte[0]);
    }

    private static void readFully(SeekableByteChannel input, byte[] bytes) throws IOException {
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        while (buffer.hasRemaining()) {
            if (input.read(buffer) <= 0) throw new EOFException("Source was truncated");
        }
    }

    private void submitOffer(SendTask task, OfferInfo info) {
        try {
            RpcReply reply = rpc.call(task.peer, Op.OFFER, codec.encode(info));
            if (reply.payload() == null || reply.payload().length != 0)
                throw new IOException("Unexpected offer payload");
            DecisionReply decision = codec.decode(reply.bodyJson(), DecisionReply.class);
            if (decision == null || decision.decision() == null) throw new IOException("Invalid offer reply");
            if (decision.decision() == Decision.REJECTED) finish(task, TransferState.REJECTED, "Peer rejected offer");
            else {
                task.state = TransferState.WAITING_APPROVAL;
                persist(task);
            }
        } catch (Exception ex) {
            task.state = TransferState.INTERRUPTED;
            task.message = "Offer failed: " + ex.getMessage();
            persist(task);
        }
    }

    private void pollSenders() {
        for (AbstractTransferTask candidate : tasks.values()) {
            if (!(candidate instanceof SendTask task) || ContractRules.terminal(task.state)
                || !task.polling.compareAndSet(false, true)) continue;
            try {
                io.execute(() -> {
                    try {
                        Peer peer = currentPeer(task.peer);
                        RpcReply reply = rpc.call(peer, Op.OFFER_STATUS, codec.encode(new IdRequest(task.id)));
                        if (reply.payload() == null || reply.payload().length != 0)
                            throw new IOException("Unexpected status payload");
                        updateSender(task, codec.decode(reply.bodyJson(), TransferView.class));
                    } catch (RpcFailure ex) {
                        if (ex.code() == ErrorCode.NOT_FOUND) submitOffer(task, task.info());
                        else markSenderInterrupted(task, ex);
                    } catch (Exception ex) {
                        markSenderInterrupted(task, ex);
                    } finally { task.polling.set(false); }
                });
            } catch (RuntimeException ex) { task.polling.set(false); }
        }
    }

    private void updateSender(SendTask task, TransferView remote) throws IOException {
        if (remote == null || !task.id.equals(remote.id()) || remote.direction() != Direction.RECEIVE
            || remote.kind() != TransferKind.QUICK || !devices.localId().equals(remote.peerId())
            || remote.state() == null || remote.totalBytes() != task.totalBytes
            || remote.doneBytes() < 0 || remote.doneBytes() > task.totalBytes
            || remote.networkBytes() < 0 || remote.bytesPerSecond() < 0)
            throw new IOException("Invalid remote status");
        synchronized (task) {
            if (ContractRules.terminal(task.state)) return;
            task.state = remote.state();
            task.doneBytes = remote.doneBytes();
            task.networkBytes = remote.networkBytes();
            task.bytesPerSecond = remote.bytesPerSecond();
            task.message = remote.message();
            persist(task);
            if (ContractRules.terminal(task.state)) {
                task.terminal.complete(task.view());
                history(task);
            }
        }
    }

    private void markSenderInterrupted(SendTask task, Exception error) {
        synchronized (task) {
            if (ContractRules.terminal(task.state)) return;
            task.state = TransferState.INTERRUPTED;
            task.message = "Peer unavailable: " + error.getMessage();
            persist(task);
        }
    }

    private record ManifestCache(Path path, Manifest manifest) {}
    private record OfferSaved(boolean incoming, UUID peerId, OfferInfo info, Decision decision,
            boolean cancelled) {}
    private static final class IncomingOffer {
        final UUID peerId;
        final OfferInfo info;
        volatile Decision decision;
        volatile boolean cancelled;
        volatile String failure;
        volatile boolean permanentFailure;
        final AtomicBoolean fetching = new AtomicBoolean();
        IncomingOffer(UUID peerId, OfferInfo info, Decision decision) {
            this.peerId = peerId; this.info = info; this.decision = decision;
        }
    }

    private record Saved(UUID id, TransferKind kind, Direction direction, Peer peer, String name,
            TransferState state, long totalBytes, long doneBytes, long networkBytes,
            long bytesPerSecond, String message, Manifest manifest, SourceRef source,
            String destinationRoot, List<FilePlan> files, boolean createDirectories,
            String sourcePath, String token, Map<String, List<Integer>> verified,
            Map<String, String> tempPaths, List<String> committed) {}

    /** Shared state, persistence and lifecycle for outgoing and incoming tasks. */
    private abstract class AbstractTransferTask {
        final UUID id;
        final TransferKind kind;
        final Direction direction;
        final Peer peer;
        final String name;
        final Manifest manifest;
        volatile TransferState state;
        volatile long totalBytes;
        volatile long doneBytes;
        volatile long networkBytes;
        volatile long bytesPerSecond;
        volatile String message;
        final CompletableFuture<TransferView> terminal = new CompletableFuture<>();

        AbstractTransferTask(UUID id, TransferKind kind, Direction direction, Peer peer,
                String name, Manifest manifest, long totalBytes) {
            this.id = id; this.kind = kind; this.direction = direction; this.peer = peer;
            this.name = name; this.manifest = manifest; this.totalBytes = totalBytes;
            this.state = TransferState.QUEUED; this.message = "";
        }
        AbstractTransferTask(Saved saved) {
            this(saved.id(), saved.kind(), saved.direction(), saved.peer(), saved.name(),
                saved.manifest(), saved.totalBytes());
            state = saved.state(); doneBytes = saved.doneBytes();
            networkBytes = saved.networkBytes(); bytesPerSecond = saved.bytesPerSecond();
            message = saved.message();
            if (ContractRules.terminal(state)) terminal.complete(view());
        }
        TransferView view() {
            return new TransferView(id, kind, direction, peer.id(), name, state,
                totalBytes, doneBytes, networkBytes, bytesPerSecond, message);
        }
        abstract Saved saved();
    }

    private final class SendTask extends AbstractTransferTask {
        final Path source;
        final String token;
        final AtomicBoolean polling = new AtomicBoolean();
        SendTask(Peer peer, Path source, Manifest manifest, String token) {
            super(manifest.sourceId(), TransferKind.QUICK, Direction.SEND, peer,
                manifest.rootName(), manifest,
                manifest.entries().stream().filter(e -> e.kind() == EntryKind.FILE).mapToLong(Entry::size).sum());
            this.source = source; this.token = token;
        }
        SendTask(Saved saved) {
            super(saved);
            source = Path.of(saved.sourcePath());
            token = saved.token();
        }
        OfferInfo info() {
            return new OfferInfo(id, new SourceRef(SourceKind.OFFER, id, token),
                manifest.revision(), manifest.rootName(), manifest.directory(),
                (int) manifest.entries().stream().filter(e -> e.kind() == EntryKind.FILE).count(),
                totalBytes);
        }
        @Override Saved saved() {
            return new Saved(id, kind, direction, peer, name, state, totalBytes, doneBytes,
                networkBytes, bytesPerSecond, message, manifest,
                new SourceRef(SourceKind.OFFER, id, token), null, List.of(), false,
                source.toString(), token, Map.of(), Map.of(), List.of());
        }
    }

    /** Receiver executes every block in order and records verified blocks before progress. */
    private final class ReceiveTask extends AbstractTransferTask {
        final DownloadSpec spec;
        final Map<String, List<Integer>> verified = new ConcurrentHashMap<>();
        final Map<String, String> tempPaths = new ConcurrentHashMap<>();
        final Set<String> committed = ConcurrentHashMap.newKeySet();
        final AtomicBoolean workerActive = new AtomicBoolean();
        boolean refreshOnResume;
        volatile long speedSampleAt;
        volatile long speedSampleBytes;

        ReceiveTask(DownloadSpec spec) {
            super(spec.id(), spec.kind(), Direction.RECEIVE, spec.peer(),
                spec.manifest().rootName(), spec.manifest(),
                spec.files().stream().mapToLong(p -> spec.manifest().entries().stream()
                    .filter(e -> e.path().equals(p.remotePath())).findFirst().orElseThrow().size()).sum());
            this.spec = spec;
        }
        ReceiveTask(Saved saved) {
            super(saved);
            spec = new DownloadSpec(id, peer, saved.source(), manifest,
                Path.of(saved.destinationRoot()), saved.files(), saved.createDirectories(), kind);
            if (saved.verified() != null) verified.putAll(saved.verified());
            if (saved.tempPaths() != null) tempPaths.putAll(saved.tempPaths());
            if (saved.committed() != null) committed.addAll(saved.committed());
        }
        boolean sameSpec(DownloadSpec other) {
            return spec.id().equals(other.id()) && spec.peer().id().equals(other.peer().id())
                && spec.source().equals(other.source()) && spec.manifest().equals(other.manifest())
                && spec.destinationRoot().toAbsolutePath().normalize()
                    .equals(other.destinationRoot().toAbsolutePath().normalize())
                && spec.files().equals(other.files())
                && spec.createDirectories() == other.createDirectories() && kind == other.kind();
        }
        @Override Saved saved() {
            Map<String, List<Integer>> copy = new HashMap<>();
            verified.forEach((path, indices) -> copy.put(path, List.copyOf(indices)));
            return new Saved(id, kind, direction, peer, name, state, totalBytes, doneBytes,
                networkBytes, bytesPerSecond, message, manifest, spec.source(),
                spec.destinationRoot().toString(), List.copyOf(spec.files()), spec.createDirectories(),
                null, null, copy, Map.copyOf(tempPaths), List.copyOf(committed));
        }
        @Override TransferView view() {
            if (state == TransferState.RUNNING && speedSampleAt != 0
                && System.nanoTime() - speedSampleAt > TimeUnit.SECONDS.toNanos(2))
                bytesPerSecond = 0;
            return super.view();
        }
        void sampleSpeed() {
            long now = System.nanoTime();
            if (speedSampleAt == 0) {
                speedSampleAt = now;
                speedSampleBytes = networkBytes;
                return;
            }
            long elapsed = now - speedSampleAt;
            if (elapsed >= TimeUnit.MILLISECONDS.toNanos(100)) {
                bytesPerSecond = (long) (((double) (networkBytes - speedSampleBytes)
                    * 1_000_000_000d) / elapsed);
                speedSampleAt = now;
                speedSampleBytes = networkBytes;
            }
        }
        private RpcReply requestBlock(String request) throws IOException {
            try {
                return rpc.call(currentPeer(peer), Op.GET_BLOCK, request);
            } catch (RpcFailure ex) {
                throw ex;
            } catch (IOException ex) {
                throw new NetworkFailure("Peer unavailable", ex);
            }
        }

        private void refreshManifest() throws IOException {
            Manifest current;
            try {
                current = fetchManifest(currentPeer(peer), spec.source());
            } catch (RpcFailure | IntegrityFailure ex) {
                throw ex;
            } catch (IOException ex) {
                throw new NetworkFailure("Cannot refresh manifest: " + ex.getMessage(), ex);
            }
            if (!manifest.revision().equals(current.revision()))
                throw new IntegrityFailure("Source changed since transfer started");
        }

        void run() {
            if (!workerActive.compareAndSet(false, true)) return;
            try {
                boolean resuming;
                synchronized (this) {
                    if (state != TransferState.QUEUED) return;
                    resuming = refreshOnResume;
                    refreshOnResume = false;
                    state = TransferState.RUNNING;
                    message = "";
                    speedSampleAt = System.nanoTime();
                    speedSampleBytes = networkBytes;
                    bytesPerSecond = 0;
                    persist(this);
                }
                if (resuming) {
                    refreshManifest();
                    if (state != TransferState.RUNNING) return;
                }
                prepareRoot(spec.destinationRoot());
                if (spec.createDirectories()) createManifestDirectories(this);
                for (FilePlan plan : spec.files()) {
                    if (state != TransferState.RUNNING) break;
                    Entry entry = manifest.entries().stream()
                        .filter(e -> e.path().equals(plan.remotePath())).findFirst().orElseThrow();
                    Path finished = TransferFiles.resolve(spec.destinationRoot(), plan.targetPath());
                    if (!committed.contains(plan.remotePath())
                        && tempPaths.containsKey(plan.remotePath())
                        && Files.isRegularFile(finished, LinkOption.NOFOLLOW_LINKS)
                        && TransferFiles.sha256(finished).equals(entry.sha256())) {
                        cleanupSavedTemp(this, plan, finished);
                        committed.add(plan.remotePath());
                        verified.remove(plan.remotePath());
                        recomputeDone(this);
                        persist(this);
                    }
                    if (committed.contains(plan.remotePath())) {
                        if (!Files.isRegularFile(finished, LinkOption.NOFOLLOW_LINKS)
                            || !TransferFiles.sha256(finished).equals(entry.sha256()))
                            throw new ConflictFailure("Completed target changed: " + plan.targetPath());
                        continue;
                    }
                    receiveFile(this, plan, entry);
                }
                if (state == TransferState.RUNNING) {
                    state = TransferState.VERIFYING;
                    persist(this);
                    finish(this, TransferState.COMPLETED, "Transfer complete");
                }
            } catch (ConflictFailure ex) {
                finish(this, TransferState.CONFLICT, ex.getMessage());
            } catch (IntegrityFailure ex) {
                finish(this, TransferState.FAILED, ex.getMessage());
            } catch (NetworkFailure ex) {
                interrupt(this, ex);
            } catch (RpcFailure ex) {
                if (ex.code() == ErrorCode.STALE_SOURCE) finish(this, TransferState.FAILED, ex.getMessage());
                else if (ex.code() == ErrorCode.NOT_AUTHORIZED) finish(this, TransferState.FAILED, ex.getMessage());
                else interrupt(this, ex);
            } catch (IOException ex) {
                finish(this, TransferState.FAILED, ex.getMessage());
            } catch (RuntimeException ex) {
                finish(this, TransferState.FAILED, ex.getMessage());
            } finally {
                workerActive.set(false);
                if (state == TransferState.CANCELLED) deleteTemps(this);
                else if (state == TransferState.QUEUED && !closed.get())
                    downloads.execute(this::run);
            }
        }
    }

    private static final class ConflictFailure extends IOException {
        ConflictFailure(String message) { super(message); }
    }
    private static final class IntegrityFailure extends IOException {
        IntegrityFailure(String message) { super(message); }
    }
    private static final class NetworkFailure extends IOException {
        NetworkFailure(String message, IOException cause) { super(message, cause); }
    }

    private void prepareRoot(Path root) throws IOException {
        Path absolute = root.toAbsolutePath().normalize();
        Path cursor = absolute.getRoot();
        for (Path part : absolute) {
            cursor = cursor.resolve(part);
            if (Files.exists(cursor, LinkOption.NOFOLLOW_LINKS)) TransferFiles.rejectLink(cursor);
        }
        Files.createDirectories(absolute);
        TransferFiles.rejectLink(absolute);
    }

    private void createManifestDirectories(ReceiveTask task) throws IOException {
        List<Entry> dirs = task.manifest.entries().stream()
            .filter(e -> e.kind() == EntryKind.DIRECTORY)
            .sorted(Comparator.comparingInt(e -> e.path().split("/").length)).toList();
        for (Entry entry : dirs) {
            if (task.state != TransferState.RUNNING) return;
            Path path = TransferFiles.resolve(task.spec.destinationRoot(), entry.path());
            if (Files.exists(path, LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))
                throw new ConflictFailure("Directory conflicts with file: " + entry.path());
            Files.createDirectories(path);
            TransferFiles.rejectLink(path);
        }
    }

    private void receiveFile(ReceiveTask task, FilePlan plan, Entry entry) throws IOException {
        Path root = task.spec.destinationRoot();
        Path target = TransferFiles.resolve(root, plan.targetPath());
        Path parent = target.getParent();
        if (parent == null) throw new IOException("Invalid target path");
        Files.createDirectories(parent);
        TransferFiles.rejectLink(parent);
        verifyBase(target, plan.baseSha256());
        Path temp = tempFor(task, plan, parent);
        List<Integer> old = task.verified.getOrDefault(plan.remotePath(), List.of());
        BitSet completed = verifySavedBlocks(temp, entry, old);
        task.verified.put(plan.remotePath(), bitList(completed));
        recomputeDone(task);
        persist(task);
        try (RandomAccessFile output = new RandomAccessFile(temp.toFile(), "rw")) {
            output.setLength(entry.size());
            for (int index = 0; index < ContractRules.blockCount(entry.size()); index++) {
                if (task.state != TransferState.RUNNING) return;
                if (completed.get(index)) continue;
                byte[] bytes;
                int length = ContractRules.blockSize(entry.size(), index);
                if (plan.reuseBlocks().contains(index)) {
                    try (SeekableByteChannel base = Files.newByteChannel(target,
                            Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS))) {
                        base.position((long) index * BLOCK_BYTES);
                        bytes = new byte[length];
                        readFully(base, bytes);
                    }
                } else {
                    RpcReply reply;
                    String request = codec.encode(new BlockRequest(task.spec.source(),
                        task.manifest.revision(), plan.remotePath(), index));
                    try {
                        reply = task.requestBlock(request);
                    } catch (RpcFailure stale) {
                        if (stale.code() != ErrorCode.STALE_SOURCE) throw stale;
                        if (task.state != TransferState.RUNNING) return;
                        task.refreshManifest();
                        if (task.state != TransferState.RUNNING) return;
                        // A second stale response propagates without another refresh.
                        reply = task.requestBlock(request);
                    }
                    if (reply.payload() != null) task.networkBytes += reply.payload().length;
                    BlockReply block = codec.decode(reply.bodyJson(), BlockReply.class);
                    bytes = reply.payload();
                    if (block == null || block.index() != index || block.size() != length
                        || bytes == null || bytes.length != length || !ContractRules.isSha256(block.sha256())
                        || !block.sha256().equals(entry.blockHashes().get(index)))
                        throw new IntegrityFailure("Invalid block response");
                }
                if (!ContractRules.sha256(bytes).equals(entry.blockHashes().get(index)))
                    throw new IntegrityFailure("Block SHA-256 mismatch");
                if (task.state != TransferState.RUNNING) return;
                output.seek((long) index * BLOCK_BYTES);
                output.write(bytes);
                output.getFD().sync();
                completed.set(index);
                task.verified.put(plan.remotePath(), bitList(completed));
                recomputeDone(task);
                task.sampleSpeed();
                persist(task);
            }
        }
        if (task.state != TransferState.RUNNING) return;
        if (!TransferFiles.sha256(temp).equals(entry.sha256()))
            throw new IntegrityFailure("Whole-file SHA-256 mismatch");
        verifyBase(target, plan.baseSha256());
        TransferFiles.resolve(root, plan.targetPath());
        synchronized (task) {
            if (task.state != TransferState.RUNNING) return;
            try {
                if (plan.baseSha256() == null)
                    Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
                else
                    Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                throw new IOException("Atomic file commit is unavailable", ex);
            }
            task.tempPaths.remove(plan.remotePath());
            task.verified.remove(plan.remotePath());
            task.committed.add(plan.remotePath());
            recomputeDone(task);
            persist(task);
        }
    }

    private static void verifyBase(Path target, String baseHash) throws IOException {
        if (baseHash == null) {
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS))
                throw new ConflictFailure("Target already exists: " + target);
        } else {
            if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)
                || !TransferFiles.sha256(target).equals(baseHash))
                throw new ConflictFailure("Target changed locally: " + target);
        }
    }

    private Path tempFor(ReceiveTask task, FilePlan plan, Path parent) throws IOException {
        String stored = task.tempPaths.get(plan.remotePath());
        if (stored != null) {
            Path candidate = Path.of(stored).toAbsolutePath().normalize();
            if (!candidate.getParent().equals(parent) || !candidate.getFileName().toString()
                .startsWith(".peerspace-" + task.id + "-")
                || !candidate.getFileName().toString().endsWith(".part"))
                throw new IOException("Invalid saved temp path");
            TransferFiles.rejectLink(candidate);
            if (!Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Saved temp file is missing");
            return candidate;
        }
        Path created = Files.createTempFile(parent, ".peerspace-" + task.id + "-", ".part");
        task.tempPaths.put(plan.remotePath(), created.toString());
        persist(task);
        return created;
    }

    private static BitSet verifySavedBlocks(Path temp, Entry entry, List<Integer> saved) throws IOException {
        BitSet valid = new BitSet();
        long length = Files.size(temp);
        try (RandomAccessFile input = new RandomAccessFile(temp.toFile(), "r")) {
            for (Integer index : saved) {
                if (index == null || index < 0 || index >= ContractRules.blockCount(entry.size())) continue;
                int size = ContractRules.blockSize(entry.size(), index);
                long offset = (long) index * BLOCK_BYTES;
                if (offset + size > length) continue;
                byte[] bytes = new byte[size];
                input.seek(offset);
                input.readFully(bytes);
                if (ContractRules.sha256(bytes).equals(entry.blockHashes().get(index))) valid.set(index);
            }
        }
        return valid;
    }

    private static List<Integer> bitList(BitSet bits) {
        List<Integer> result = new ArrayList<>();
        for (int index = bits.nextSetBit(0); index >= 0; index = bits.nextSetBit(index + 1))
            result.add(index);
        return List.copyOf(result);
    }

    private void recomputeDone(ReceiveTask task) {
        long sum = 0;
        Map<String, Entry> entries = new HashMap<>();
        task.manifest.entries().forEach(e -> entries.put(e.path(), e));
        for (FilePlan plan : task.spec.files()) {
            Entry entry = entries.get(plan.remotePath());
            if (task.committed.contains(plan.remotePath())) {
                sum += entry.size();
                continue;
            }
            for (Integer index : task.verified.getOrDefault(plan.remotePath(), List.of()))
                sum += ContractRules.blockSize(entry.size(), index);
        }
        task.doneBytes = sum;
    }

    private void localControl(ReceiveTask task, Control control) {
        synchronized (task) {
            if (ContractRules.terminal(task.state)) throw new IllegalStateException("Task is finished");
            switch (control) {
                case PAUSE -> {
                    if (task.state != TransferState.QUEUED && task.state != TransferState.RUNNING)
                        throw new IllegalStateException("Task cannot be paused");
                    task.state = TransferState.PAUSED;
                    task.message = "Paused";
                    persist(task);
                }
                case RESUME -> {
                    if (task.state != TransferState.PAUSED && task.state != TransferState.INTERRUPTED)
                        throw new IllegalStateException("Task cannot be resumed");
                    task.refreshOnResume = true;
                    queue(task);
                }
                case CANCEL -> {
                    task.state = TransferState.CANCELLED;
                    task.message = "Cancelled";
                    persist(task);
                    task.terminal.complete(task.view());
                    history(task);
                    if (!task.workerActive.get()) deleteTemps(task);
                }
            }
        }
    }

    private void deleteTemps(ReceiveTask task) {
        for (FilePlan plan : task.spec.files()) {
            String stored = task.tempPaths.get(plan.remotePath());
            if (stored == null) continue;
            try {
                Path target = TransferFiles.resolve(task.spec.destinationRoot(), plan.targetPath());
                Path candidate = Path.of(stored).toAbsolutePath().normalize();
                if (candidate.getParent().equals(target.getParent())
                    && candidate.getFileName().toString().startsWith(".peerspace-" + task.id + "-")
                    && candidate.getFileName().toString().endsWith(".part")) {
                    TransferFiles.rejectLink(candidate);
                    Files.deleteIfExists(candidate);
                    task.tempPaths.remove(plan.remotePath());
                }
            } catch (IOException ex) {
                task.message = "Cancelled; temp cleanup needs attention: " + ex.getMessage();
                history(task);
            }
        }
        persist(task);
    }

    private void cleanupSavedTemp(ReceiveTask task, FilePlan plan, Path target) throws IOException {
        String saved = task.tempPaths.get(plan.remotePath());
        if (saved == null) return;
        Path candidate = Path.of(saved).toAbsolutePath().normalize();
        if (!candidate.getParent().equals(target.getParent())
            || !candidate.getFileName().toString().startsWith(".peerspace-" + task.id + "-")
            || !candidate.getFileName().toString().endsWith(".part"))
            throw new IOException("Invalid saved temp path");
        TransferFiles.rejectLink(candidate);
        Files.deleteIfExists(candidate);
        task.tempPaths.remove(plan.remotePath());
    }

    private void interrupt(ReceiveTask task, IOException error) {
        synchronized (task) {
            if (task.state == TransferState.CANCELLED || task.state == TransferState.PAUSED) return;
            task.state = TransferState.INTERRUPTED;
            task.message = error.getMessage();
            persist(task);
        }
    }

    private void finish(AbstractTransferTask task, TransferState result, String message) {
        synchronized (task) {
            if (task.state == TransferState.CANCELLED) return;
            task.state = result;
            task.message = message;
            task.bytesPerSecond = 0;
            persist(task);
            task.terminal.complete(task.view());
            history(task);
        }
    }

    private String historyPath(AbstractTransferTask task) {
        if (task instanceof SendTask send) return send.source.toString();
        if (!(task instanceof ReceiveTask receive) || task.state != TransferState.COMPLETED) return null;
        DownloadSpec spec = receive.spec;
        if (spec.manifest().directory()) return spec.destinationRoot().toString();
        if (spec.files().size() != 1) return null;
        return spec.destinationRoot().resolve(spec.files().getFirst().targetPath()).normalize().toString();
    }

    private void history(AbstractTransferTask task) {
        store.upsertHistory(new HistoryItem(task.id, HistoryKind.FILE, task.direction, task.peer.id(),
            task.peer.name(), task.name, task.state.name(), Instant.now().toEpochMilli(),
            task.totalBytes, task.networkBytes, null,
            historyPath(task)));
    }
}
