package com.peerspace.resource;

import static com.peerspace.contract.Contracts.*;
import com.peerspace.contract.ContractRules;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/** Test-only collaborators. They do not claim A/B/C integration or replace production modules. */
public final class TestFixtures {
    private TestFixtures() {}
    public static final Codec CODEC = new Codec() {
        final com.google.gson.Gson gson = new GsonBuilder().serializeNulls().create();
        public String encode(Object value) { return gson.toJson(value); }
        public <T> T decode(String json, Class<T> type) { return gson.fromJson(json, type); }
    };
    public static final Peer PEER = new Peer(UUID.randomUUID(), "测试设备", "127.0.0.1", 45455);
    public static final class Store implements StateStore {
        public final Map<String, Map<String, String>> data = new HashMap<>();
        public volatile Consumer<String> beforeWrite = s -> {};
        public synchronized Optional<String> get(String namespace, String key) { return Optional.ofNullable(data.getOrDefault(namespace, Map.of()).get(key)); }
        public synchronized List<StoredEntry> list(String namespace) { return data.getOrDefault(namespace, Map.of()).entrySet().stream().sorted(Map.Entry.comparingByKey()).map(e -> new StoredEntry(e.getKey(), e.getValue())).toList(); }
        public synchronized void put(String namespace, String key, String json) { beforeWrite.accept(namespace); data.computeIfAbsent(namespace, k -> new HashMap<>()).put(key, json); }
        public synchronized void remove(String namespace, String key) { beforeWrite.accept(namespace); data.computeIfAbsent(namespace, k -> new HashMap<>()).remove(key); }
        public void upsertHistory(HistoryItem item) { throw new UnsupportedOperationException("D does not write transfer history"); }
        public List<HistoryItem> searchHistory(String query, int limit, int offset) { return List.of(); }
        public void close() {}
    }
    public static final class Devices implements DeviceService {
        public volatile List<Peer> online = List.of(PEER);
        public volatile Settings config;
        private final UUID localId = UUID.randomUUID();
        public Devices(Path downloadDir) { config = new Settings("本机", downloadDir, 2, false); }
        public UUID localId() { return localId; }
        public List<Peer> peers() { return List.copyOf(online); }
        public Optional<Peer> find(UUID id) { return online.stream().filter(p -> p.id().equals(id)).findFirst(); }
        public CompletionStage<Peer> connect(String host, int port) { return CompletableFuture.failedFuture(new UnsupportedOperationException()); }
        public CompletionStage<Boolean> sendText(Peer peer, String text) { return CompletableFuture.failedFuture(new UnsupportedOperationException()); }
        public Settings settings() { return config; }
        public CompletionStage<Void> updateSettings(Settings settings) { config = settings; return CompletableFuture.completedFuture(null); }
    }
    public static class Transfers implements TransferService {
        public final List<DownloadSpec> downloads = new CopyOnWriteArrayList<>();
        public final ConcurrentMap<UUID, CompletableFuture<TransferView>> terminals = new ConcurrentHashMap<>();
        public volatile Manifest remoteManifest;
        public volatile boolean failDownloads;
        public CompletionStage<UUID> send(Peer peer, Path path) { return CompletableFuture.failedFuture(new UnsupportedOperationException()); }
        public CompletionStage<Manifest> scan(UUID id, Path source) {
            try {
                var entries = new ArrayList<Entry>(); boolean directory = Files.isDirectory(source);
                if (directory) {
                    try (var stream = Files.walk(source)) {
                        for (var file : stream.filter(p -> !p.equals(source)).toList()) entries.add(entry(source.relativize(file).toString().replace('\\', '/'), file));
                    }
                } else entries.add(entry(source.getFileName().toString(), source));
                var manifest = new Manifest(id, source.getFileName().toString(), directory, "", List.copyOf(entries));
                return CompletableFuture.completedFuture(new Manifest(id, manifest.rootName(), directory, ContractRules.revision(manifest), manifest.entries()));
            } catch (IOException e) { return CompletableFuture.failedFuture(e); }
        }
        private Entry entry(String relative, Path file) throws IOException {
            if (Files.isDirectory(file)) return new Entry(relative, EntryKind.DIRECTORY, 0, 0, null, List.of());
            byte[] bytes = Files.readAllBytes(file); var hashes = new ArrayList<String>();
            for (int offset = 0; offset < bytes.length; offset += BLOCK_BYTES) hashes.add(ContractRules.sha256(Arrays.copyOfRange(bytes, offset, Math.min(offset + BLOCK_BYTES, bytes.length))));
            return new Entry(relative, EntryKind.FILE, bytes.length, 0, ContractRules.sha256(bytes), List.copyOf(hashes));
        }
        public CompletionStage<Manifest> manifest(Peer peer, SourceRef source) { return CompletableFuture.completedFuture(remoteManifest); }
        public CompletionStage<UUID> download(DownloadSpec spec) {
            if (failDownloads) return CompletableFuture.failedFuture(new IOException("test download rejected"));
            downloads.add(spec); terminals.put(spec.id(), new CompletableFuture<>()); return CompletableFuture.completedFuture(spec.id());
        }
        public CompletionStage<TransferView> await(UUID id) { return terminals.getOrDefault(id, CompletableFuture.failedFuture(new IOException("unknown"))); }
        public CompletionStage<Void> control(UUID id, Control control) { return CompletableFuture.failedFuture(new UnsupportedOperationException()); }
        public List<TransferView> transfers() { return List.of(); }
        public void start() {}
        public void close() {}
    }
    public static final class Registry implements SourceRegistry {
        public final Map<SourceKind, SourceResolver> resolvers = new EnumMap<>(SourceKind.class);
        public void register(SourceKind kind, SourceResolver resolver) { if (resolvers.putIfAbsent(kind, resolver) != null) throw new IllegalStateException("duplicate"); }
        public Optional<SourcePath> resolve(Peer remote, SourceRef ref) throws IOException { return resolvers.get(ref.kind()).resolve(remote, ref); }
    }
    public static final class Node implements AutoCloseable {
        public final Map<Op, RpcHandler> handlers = new EnumMap<>(Op.class);
        public final Registry registry = new Registry();
        public final Store store;
        public final Devices devices;
        public final Transfers transfers;
        public final ShareService shares;
        public final AtomicInteger approvals = new AtomicInteger();
        public final Queue<CompletableFuture<Boolean>> answers = new ConcurrentLinkedQueue<>();
        public Node(Path downloadDir) { this(downloadDir, new Store(), new Transfers()); }
        public Node(Path downloadDir, Store store, Transfers transfers) {
            this(downloadDir, store, transfers, 60_000);
        }
        public Node(Path downloadDir, Store store, Transfers transfers, long approvalMillis) {
            this.store = store; this.transfers = transfers; devices = new Devices(downloadDir);
            shares = new ShareServiceImpl((peer, op, json) -> request(op, json, PEER),
                (op, handler) -> { if (handlers.putIfAbsent(op, handler) != null) throw new IllegalStateException("duplicate"); }, CODEC,
                devices, transfers, registry, store, approval -> { approvals.incrementAndGet(); var answer = new CompletableFuture<Boolean>(); answers.add(answer); return answer; }, approvalMillis);
        }
        public RpcReply request(Op op, Object body) throws IOException { return request(op, CODEC.encode(body), PEER); }
        public RpcReply request(Op op, String json, Peer peer) throws IOException { return handlers.get(op).handle(new RpcContext(UUID.randomUUID(), peer), json); }
        public AccessReply access(AccessRequest request) throws IOException { return CODEC.decode(request(Op.ACCESS_REQUEST, request).bodyJson(), AccessReply.class); }
        public AccessReply status(UUID id) throws IOException { return CODEC.decode(request(Op.ACCESS_STATUS, new IdRequest(id)).bodyJson(), AccessReply.class); }
        public AccessReply decision(UUID id) throws Exception {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (System.nanoTime() < deadline) { var reply = status(id); if (reply.decision() != Decision.PENDING) return reply; Thread.sleep(10); }
            throw new AssertionError("decision timed out");
        }
        public void close() { shares.close(); }
    }
    public static <T> T await(CompletionStage<T> stage) throws Exception { return stage.toCompletableFuture().get(8, TimeUnit.SECONDS); }
    public static SyncService sync() { return new SyncService() {
        public CompletionStage<UUID> subscribe(Peer peer, ResourceInfo resource, Path root, boolean auto) { return CompletableFuture.completedFuture(UUID.randomUUID()); }
        public CompletionStage<Void> check(UUID id) { return CompletableFuture.completedFuture(null); }
        public CompletionStage<Void> sync(UUID id) { return CompletableFuture.completedFuture(null); }
        public CompletionStage<Void> setAutoUpdate(UUID id, boolean auto) { return CompletableFuture.completedFuture(null); }
        public CompletionStage<Void> unsubscribe(UUID id) { return CompletableFuture.completedFuture(null); }
        public List<SubscriptionView> subscriptions() { return List.of(); }
        public void start() {} public void close() {}
    }; }
}
