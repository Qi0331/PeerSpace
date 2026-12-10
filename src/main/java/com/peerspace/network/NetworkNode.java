package com.peerspace.network;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.peerspace.contract.Contracts.*;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/** Owns the local identity, snapshots and bounded network services. */
final class NetworkNode implements Network, DeviceService {
    private record Identity(UUID id) {}
    private record SavedSettings(String deviceName, String downloadDir, int parallelism, boolean autoSyncDefault) {}
    private final Gson localJson = new GsonBuilder().serializeNulls().create();
    private final StateStore store;
    private final Object settingsLock = new Object();
    private final int port;
    private final boolean discover;
    private final UUID id;
    private volatile Settings settings;
    private final PeerDirectory directory;
    private final JsonCodec codec = new JsonCodec();
    private final Router router = new Router();
    private final TcpTransport transport;
    private final Discovery discovery;
    private final TextService texts;
    private final ConcurrentMap<UUID, Peer> manual = new ConcurrentHashMap<>();
    private final Set<UUID> probing = ConcurrentHashMap.newKeySet();
    private final Set<CompletableFuture<?>> outstanding = ConcurrentHashMap.newKeySet();
    private final ThreadPoolExecutor tasks = new ThreadPoolExecutor(4, 4, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(64), r -> {
        Thread t = new Thread(r, "peerspace-device-task"); t.setDaemon(true); return t;
    });
    private final ThreadPoolExecutor textTasks = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(32), r -> {
        Thread t = new Thread(r, "peerspace-text-task"); t.setDaemon(true); return t;
    });
    private final ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1, r -> {
        Thread t = new Thread(r, "peerspace-device-timer"); t.setDaemon(true); return t;
    });
    private final AtomicBoolean closed = new AtomicBoolean();
    private boolean started;

    NetworkNode(StateStore store, ApprovalService approval, int port, boolean discover) {
        this.store = store; this.port = port; this.discover = discover;
        timer.setRemoveOnCancelPolicy(true);
        Identity identity = store.get("net.identity", "self").map(s -> localJson.fromJson(s, Identity.class)).orElse(null);
        if (identity == null) { identity = new Identity(UUID.randomUUID()); store.put("net.identity", "self", localJson.toJson(identity)); }
        this.id = Objects.requireNonNull(identity.id(), "Stored device identity");
        SavedSettings saved = store.get("net.settings", "self").map(s -> localJson.fromJson(s, SavedSettings.class)).orElse(null);
        this.settings = saved == null ? new Settings(System.getProperty("user.name", "PeerSpace"), Path.of(System.getProperty("user.home"), "Downloads", "PeerSpace").toAbsolutePath(), 2, false)
                : new Settings(saved.deviceName(), Path.of(saved.downloadDir()), saved.parallelism(), saved.autoSyncDefault());
        validateSettings(this.settings);
        directory = new PeerDirectory(id, System::nanoTime);
        transport = new TcpTransport(port, router, this::self, directory::observe);
        discovery = new Discovery(this::self, directory::observe);
        for (StoredEntry entry : store.list("net.manual")) {
            Peer peer = localJson.fromJson(entry.json(), Peer.class);
            if (peer != null && peer.id() != null && peer.id().toString().equals(entry.key())) manual.put(peer.id(), peer);
        }
        router.register(Op.HELLO, (ctx, body) -> {
            if (!JsonCodec.object(body).keySet().isEmpty()) throw new RpcFailure(ErrorCode.BAD_REQUEST, "Expected empty body");
            return new RpcReply(codec.encode(new Hello(id, settings.deviceName(), port)), new byte[0]);
        });
        texts = new TextService(store, approval, codec, transport, timer);
        router.register(Op.TEXT_OFFER, texts::offer); router.register(Op.TEXT_STATUS, texts::status);
    }
    private Peer self() { return new Peer(id, settings.deviceName(), "", port); }
    @Override public RpcClient rpc() { return transport; }
    @Override public RpcRouter router() { return router; }
    @Override public Codec codec() { return codec; }
    @Override public DeviceService devices() { return this; }
    @Override public synchronized void start() throws IOException {
        if (closed.get() || started) throw new IllegalStateException("Network already started or closed");
        Files.createDirectories(settings.downloadDir());
        if (!Files.isDirectory(settings.downloadDir()) || !Files.isWritable(settings.downloadDir())) throw new IOException("Download directory is not writable");
        transport.start();
        try { if (discover) discovery.start(); }
        catch (IOException | RuntimeException e) { transport.close(); throw e; }
        started = true;
        timer.scheduleWithFixedDelay(this::probeManual, 0, 2, TimeUnit.SECONDS);
    }
    private void probeManual() {
        for (Peer peer : manual.values()) {
            if (!probing.add(peer.id())) continue;
            submit(() -> hello(peer.host(), peer.port(), peer.id())).whenComplete((value, error) -> {
                probing.remove(peer.id());
                if (error != null && !closed.get()) System.getLogger(getClass().getName()).log(System.Logger.Level.DEBUG, "Manual peer unavailable", error);
            });
        }
    }
    private Peer hello(String host, int port, UUID expected) throws IOException {
        InetAddress address = InetAddress.getByName(host);
        if (!(address instanceof Inet4Address)) throw new IOException("IPv4 address required");
        Peer endpoint = new Peer(expected, "", address.getHostAddress(), port);
        Hello hello;
        try {
            var json = JsonCodec.object(transport.call(endpoint, Op.HELLO, "{}").bodyJson());
            if (!json.keySet().equals(Set.of("id", "name", "port"))
                    || !json.get("id").isJsonPrimitive() || !json.get("id").getAsJsonPrimitive().isString()
                    || !json.get("name").isJsonPrimitive() || !json.get("name").getAsJsonPrimitive().isString()
                    || !json.get("port").isJsonPrimitive() || !json.get("port").getAsJsonPrimitive().isNumber()
                    || !json.get("port").toString().matches("[1-9][0-9]*")) throw new IllegalArgumentException("Invalid HELLO fields");
            hello = new Hello(JsonCodec.uuid(json.get("id").getAsString()), json.get("name").getAsString(), Integer.parseInt(json.get("port").toString()));
        }
        catch (RuntimeException e) { throw new IOException("Invalid HELLO response", e); }
        if (hello == null || hello.id() == null || hello.id().equals(id) || hello.name() == null || hello.name().isBlank()
                || hello.name().chars().anyMatch(Character::isISOControl)
                || hello.port() < 1 || hello.port() > 65535 || (expected != null && !expected.equals(hello.id())))
            throw new IOException("Unexpected HELLO identity");
        Peer result = new Peer(hello.id(), hello.name(), address.getHostAddress(), hello.port());
        directory.observe(result); return result;
    }
    @Override public CompletionStage<Peer> connect(String host, int port) {
        return submit(() -> {
            if (!validIpv4(host) || port < 1 || port > 65535) throw new IllegalArgumentException("Invalid IPv4 endpoint");
            Peer peer = hello(host, port, null);
            store.put("net.manual", peer.id().toString(), localJson.toJson(peer)); manual.put(peer.id(), peer); return peer;
        });
    }
    private <T> CompletableFuture<T> submit(Callable<T> action) {
        return submitTo(tasks, action);
    }
    private <T> CompletableFuture<T> submitText(Callable<T> action) {
        return submitTo(textTasks, action);
    }
    private <T> CompletableFuture<T> submitTo(ThreadPoolExecutor executor, Callable<T> action) {
        CompletableFuture<T> result = new CompletableFuture<>();
        outstanding.add(result);
        result.whenComplete((value, error) -> outstanding.remove(result));
        try { executor.execute(() -> { try { if (closed.get()) throw new IllegalStateException("Network closed"); result.complete(action.call()); }
            catch (Exception e) { result.completeExceptionally(e); } }); }
        catch (RejectedExecutionException e) { result.completeExceptionally(e); }
        return result;
    }
    @Override public UUID localId() { return id; }
    @Override public List<Peer> peers() { return directory.snapshot(); }
    @Override public Optional<Peer> find(UUID id) { return directory.find(id); }
    @Override public Settings settings() { return settings; }
    @Override public CompletionStage<Void> updateSettings(Settings next) {
        return submit(() -> {
            validateSettings(next); Files.createDirectories(next.downloadDir());
            if (!Files.isDirectory(next.downloadDir()) || !Files.isWritable(next.downloadDir())) throw new IOException("Download directory is not writable");
            synchronized (settingsLock) {
                store.put("net.settings", "self", localJson.toJson(new SavedSettings(next.deviceName(), next.downloadDir().toString(), next.parallelism(), next.autoSyncDefault())));
                settings = next;
            }
            return null;
        });
    }
    private static void validateSettings(Settings s) {
        if (s == null || s.deviceName() == null || s.deviceName().isBlank() || s.deviceName().chars().anyMatch(Character::isISOControl)
                || s.downloadDir() == null || !s.downloadDir().isAbsolute() || s.parallelism() < 1 || s.parallelism() > 4)
            throw new IllegalArgumentException("Invalid settings");
        var discovery = new com.google.gson.JsonObject();
        discovery.addProperty("v", 1); discovery.addProperty("type", "DISCOVERY");
        discovery.addProperty("id", "00000000-0000-0000-0000-000000000000");
        discovery.addProperty("name", s.deviceName()); discovery.addProperty("port", 65535);
        if (discovery.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 2048)
            throw new IllegalArgumentException("Device name exceeds discovery limit");
    }
    private static boolean validIpv4(String host) {
        if (host == null) return false;
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4) return false;
        for (String part : parts) {
            if (!part.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(part) > 255) return false;
        }
        return true;
    }
    @Override public CompletionStage<Boolean> sendText(Peer target, String text) {
        return submitText(() -> {
            Objects.requireNonNull(target); Objects.requireNonNull(target.id());
            TextService.validateText(text);
            return texts.send(target, text, () -> hello(target.host(), target.port(), target.id()));
        });
    }
    @Override public void close() {
        synchronized (this) { if (!closed.compareAndSet(false, true)) return; }
        timer.shutdownNow(); discovery.close(); transport.close(); tasks.shutdownNow(); textTasks.shutdownNow();
        outstanding.forEach(future -> future.completeExceptionally(new CancellationException("Network closed")));
        try { tasks.awaitTermination(2, TimeUnit.SECONDS); textTasks.awaitTermination(2, TimeUnit.SECONDS); timer.awaitTermination(2, TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
