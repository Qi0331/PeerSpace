package com.peerspace.resource;

import static com.peerspace.contract.Contracts.*;
import com.peerspace.contract.ContractRules;
import com.peerspace.preview.PreviewModule;
import com.peerspace.ui.resource.ResourceActions;
import java.net.ServerSocket;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Optional real A+B+D loopback harness; production classes are loaded reflectively, never copied into D's source tree. */
public final class RealModulesSmoke {
    private RealModulesSmoke() {}
    private static final class MemoryStore implements StateStore {
        final Map<String, Map<String, String>> state = new HashMap<>();
        final Map<UUID, HistoryItem> history = new HashMap<>();
        public synchronized Optional<String> get(String ns, String key) { return Optional.ofNullable(state.getOrDefault(ns, Map.of()).get(key)); }
        public synchronized List<StoredEntry> list(String ns) { return state.getOrDefault(ns, Map.of()).entrySet().stream().sorted(Map.Entry.comparingByKey()).map(e -> new StoredEntry(e.getKey(), e.getValue())).toList(); }
        public synchronized void put(String ns, String key, String json) { state.computeIfAbsent(ns, k -> new HashMap<>()).put(key, json); }
        public synchronized void remove(String ns, String key) { state.computeIfAbsent(ns, k -> new HashMap<>()).remove(key); }
        public synchronized void upsertHistory(HistoryItem item) { history.put(item.id(), item); }
        public synchronized List<HistoryItem> searchHistory(String query, int limit, int offset) { return history.values().stream().toList(); }
        public void close() {}
    }
    private static final class Endpoint implements AutoCloseable {
        final MemoryStore store = new MemoryStore();
        Network network;
        TransferService transfers;
        ShareService shares;
        PreviewService preview;
        ResourceActions actions;
        final int port;
        Endpoint(Path root) throws Exception {
            ApprovalService approval = request -> CompletableFuture.completedFuture(true); // Test harness only.
            try (var socket = new ServerSocket(0)) { port = socket.getLocalPort(); }
            network = (Network)Class.forName("com.peerspace.network.NetworkModule")
                    .getMethod("create", StateStore.class, ApprovalService.class, Path.class, int.class, boolean.class)
                    .invoke(null, store, approval, root.toAbsolutePath(), port, false);
            await(network.devices().updateSettings(new Settings(root.getFileName().toString(), root.resolve("downloads").toAbsolutePath(), 2, false)));
            var sources = (SourceRegistry)Class.forName("com.peerspace.network.SourceRegistryImpl").getConstructor().newInstance();
            transfers = (TransferService)Class.forName("com.peerspace.transfer.TransferModule")
                    .getMethod("create", RpcClient.class, RpcRouter.class, Codec.class, DeviceService.class, SourceRegistry.class, StateStore.class, ApprovalService.class, Path.class)
                    .invoke(null, network.rpc(), network.router(), network.codec(), network.devices(), sources, store, approval, root.toAbsolutePath());
            shares = ShareModule.create(network.rpc(), network.router(), network.codec(), network.devices(), transfers, sources, store, approval);
            preview = PreviewModule.create(network.rpc(), network.router(), network.codec(), sources);
            shares.start(); transfers.start(); network.start();
            actions = new ResourceActions(new AppContext(network.devices(), transfers, shares, null, preview, store));
        }
        public void close() {
            if (actions != null) actions.close(); if (preview != null) preview.close(); if (shares != null) shares.close();
            if (transfers != null) transfers.close(); if (network != null) network.close(); store.close();
        }
    }
    static <T> T await(CompletionStage<T> stage) throws Exception { return stage.toCompletableFuture().get(30, TimeUnit.SECONDS); }
    static void check(boolean passed, String description) { if (!passed) throw new AssertionError(description); System.out.println("PASS " + description); }
    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Supply an isolated scratch directory");
        Path root = Path.of(args[0]).toAbsolutePath();
        if (Files.exists(root, LinkOption.NOFOLLOW_LINKS)) throw new IllegalArgumentException("Scratch directory must not already exist");
        Files.createDirectories(root);
        try (var publisher = new Endpoint(root.resolve("publisher")); var receiver = new Endpoint(root.resolve("receiver"))) {
            Peer target = await(receiver.network.devices().connect("127.0.0.1", publisher.port));
            Path source = Files.writeString(root.resolve("中文资料.txt"), "真实 TCP · PeerSpace 中文内容\nclass Test {}\n");
            var resource = await(publisher.shares.publish(source));
            check(await(receiver.shares.browse(target)).stream().anyMatch(i -> i.id().equals(resource.id())), "real TCP resource browsing");
            var authorization = await(receiver.shares.authorize(target, resource.id(), AccessPurpose.PREVIEW));
            var preview = await(receiver.preview.remote(target, authorization, source.getFileName().toString()));
            check(preview.meta().kind() == PreviewKind.TEXT_UTF8 && Arrays.equals(Files.readAllBytes(source), preview.bytes()), "real TCP authorized UTF-8 preview");
            UUID download = await(receiver.actions.download(target, resource.id()));
            check(await(receiver.transfers.await(download)).state() == TransferState.COMPLETED, "real B file transfer completion");
            Path destination = receiver.network.devices().settings().downloadDir().resolve(source.getFileName());
            check(ContractRules.sha256(Files.readAllBytes(source)).equals(ContractRules.sha256(Files.readAllBytes(destination))), "download SHA-256 equality");
            // Download again: preserve the existing file and choose a new name.
            UUID duplicate = await(receiver.actions.download(target, resource.id()));
            check(await(receiver.transfers.await(duplicate)).state() == TransferState.COMPLETED
                    && Files.exists(destination.resolveSibling("中文资料 (1).txt")), "real B non-overwriting repeated download");
            Path folder = Files.createDirectories(root.resolve("共享目录/子目录/空目录")).getParent().getParent();
            Files.writeString(folder.resolve("子目录/a.txt"), "folder payload");
            var folderResource = await(publisher.shares.publish(folder));
            UUID folderDownload = await(receiver.actions.download(target, folderResource.id()));
            check(await(receiver.transfers.await(folderDownload)).state() == TransferState.COMPLETED
                    && Files.isDirectory(receiver.network.devices().settings().downloadDir().resolve("共享目录/子目录/空目录")), "real B folder download with empty directories");
            await(publisher.shares.unpublish(resource.id()));
            try { await(receiver.preview.remote(target, authorization, source.getFileName().toString())); throw new AssertionError("old credential accepted"); }
            catch (ExecutionException expected) { check(expected.getCause() instanceof java.io.IOException, "real TCP revoked credential rejected"); }
        }
    }
}
