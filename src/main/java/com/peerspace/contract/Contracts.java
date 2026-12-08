package com.peerspace.contract;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionStage;

/** Shared contract v1.1.0; wire protocol remains v1. A owns changes; no module may fork these types. */
public final class Contracts {
    private Contracts() {}
    public static final int PROTOCOL_VERSION = 1;
    public static final int DISCOVERY_PORT = 45454;
    public static final int TCP_PORT = 45455;
    public static final int BLOCK_BYTES = 1_048_576;
    public static final int MAX_JSON_BYTES = 8 * BLOCK_BYTES;
    public static final int MAX_TEXT_BYTES = 65_536;
    public static final long MAX_PREVIEW_SOURCE_BYTES = 32L * BLOCK_BYTES;
    public static final int MAX_PREVIEW_SOURCE_EDGE = 8192;
    public static final long MAX_PREVIEW_SOURCE_PIXELS = 16_000_000L;
    public static final int MAX_PREVIEW_THUMB_EDGE = 1024;
    public static final int MAX_PREVIEW_PAYLOAD_BYTES = BLOCK_BYTES;
    public static final int MAX_ENTRIES = 10_000;
    public static final long MAX_FILE_BYTES = 16L * 1024 * BLOCK_BYTES;

    public enum Op { HELLO, TEXT_OFFER, TEXT_STATUS, OFFER, OFFER_STATUS, TRANSFER_CONTROL,
        GET_MANIFEST, GET_BLOCK, LIST_SHARES, ACCESS_REQUEST, ACCESS_STATUS, PREVIEW }
    public enum ErrorCode { BAD_REQUEST, VERSION_MISMATCH, NOT_FOUND, NOT_AUTHORIZED,
        STALE_SOURCE, LIMIT_EXCEEDED, CONFLICT, IO_ERROR, BUSY, INTERNAL_ERROR }
    public enum Decision { PENDING, ACCEPTED, REJECTED }
    public enum SourceKind { OFFER, SHARE }
    public enum EntryKind { FILE, DIRECTORY }
    public enum TransferKind { QUICK, RESOURCE, SUBSCRIPTION }
    public enum Direction { SEND, RECEIVE }
    public enum TransferState { WAITING_APPROVAL, QUEUED, RUNNING, PAUSED, INTERRUPTED,
        VERIFYING, COMPLETED, CANCELLED, REJECTED, FAILED, CONFLICT }
    public enum Control { PAUSE, RESUME, CANCEL }
    public enum AccessPurpose { DOWNLOAD, PREVIEW, SUBSCRIBE }
    public enum SyncState { WAITING, CHECKING, UPDATE_AVAILABLE, SYNCING, UP_TO_DATE,
        OFFLINE, CONFLICT, ERROR }
    public enum PreviewKind { IMAGE_PNG, TEXT_UTF8, METADATA_ONLY }
    public enum HistoryKind { FILE, TEXT, SYNC }

    // Wire DTOs: UUID as lowercase canonical string; enum as exact name; long sizes in bytes.
    public record Peer(UUID id, String name, String host, int port) {}
    public record Hello(UUID id, String name, int port) {}
    public record IdRequest(UUID id) {}
    public record Empty() {}
    public record DecisionReply(Decision decision) {}
    public record TextOffer(UUID id, String text) {}
    public record SourceRef(SourceKind kind, UUID id, String token) {}
    public record Entry(String path, EntryKind kind, long size, long modifiedAt,
                        String sha256, List<String> blockHashes) {}
    public record Manifest(UUID sourceId, String rootName, boolean directory,
                           String revision, List<Entry> entries) {}
    public record ManifestRequest(SourceRef source) {}
    public record BlockRequest(SourceRef source, String revision, String path, int index) {}
    public record BlockReply(int index, int size, String sha256) {}
    public record OfferInfo(UUID id, SourceRef source, String revision, String rootName,
                            boolean directory, int fileCount, long totalBytes) {}
    public record ControlRequest(UUID id, Control control) {}
    public record TransferView(UUID id, TransferKind kind, Direction direction, UUID peerId,
                               String name, TransferState state, long totalBytes, long doneBytes,
                               long networkBytes, long bytesPerSecond, String message) {}
    public record ResourceInfo(UUID id, String name, boolean directory, long size, long modifiedAt) {}
    public record ResourceList(List<ResourceInfo> resources) {}
    public record AccessRequest(UUID id, UUID resourceId, AccessPurpose purpose) {}
    public record AccessReply(Decision decision, SourceRef source) {}
    public record PreviewRequest(SourceRef source, String path) {}
    public record PreviewMeta(String name, String type, long size, long modifiedAt,
                              PreviewKind kind, boolean truncated) {}

    // Local-only DTOs: never encode Path or local absolute file names into wire messages.
    public record Settings(String deviceName, Path downloadDir, int parallelism, boolean autoSyncDefault) {}
    public record Approval(UUID peerId, String peerName, String title, String detail) {}
    public record SourcePath(Path path, String pinnedRevision) {}
    public record FilePlan(String remotePath, String targetPath, String baseSha256,
                           List<Integer> reuseBlocks) {}
    public record DownloadSpec(UUID id, Peer peer, SourceRef source, Manifest manifest,
                               Path destinationRoot, List<FilePlan> files,
                               boolean createDirectories, TransferKind kind) {}
    public record SubscriptionView(UUID id, UUID peerId, UUID resourceId, String name,
                                   Path localRoot, boolean autoUpdate, SyncState state,
                                   String message, long lastSyncAt) {}
    public record PreviewData(PreviewMeta meta, byte[] bytes) {}
    public record HistoryItem(UUID id, HistoryKind kind, Direction direction, UUID peerId,
                              String peerName, String title, String state, long time,
                              long totalBytes, long networkBytes, String text, String localPath) {}
    public record StoredEntry(String key, String json) {}
    public record RpcContext(UUID requestId, Peer remote) {}
    public record RpcReply(String bodyJson, byte[] payload) {}

    public static final class RpcFailure extends IOException {
        private final ErrorCode code;
        public RpcFailure(ErrorCode code, String message) { super(message); this.code = code; }
        public ErrorCode code() { return code; }
    }
    public static final class StoreFailure extends RuntimeException {
        public StoreFailure(String message, Throwable cause) { super(message, cause); }
    }
    public interface Codec {
        String encode(Object value);
        <T> T decode(String json, Class<T> type);
    }
    public interface RpcClient {
        RpcReply call(Peer peer, Op op, String bodyJson) throws IOException;
    }
    @FunctionalInterface public interface RpcHandler {
        RpcReply handle(RpcContext context, String bodyJson) throws IOException;
    }
    public interface RpcRouter { void register(Op op, RpcHandler handler); }
    @FunctionalInterface public interface SourceResolver {
        Optional<SourcePath> resolve(Peer remote, SourceRef ref) throws IOException;
    }
    public interface SourceRegistry {
        void register(SourceKind kind, SourceResolver resolver);
        Optional<SourcePath> resolve(Peer remote, SourceRef ref) throws IOException;
    }
    public interface ApprovalService { CompletionStage<Boolean> confirm(Approval approval); }
    public interface StateStore extends AutoCloseable {
        Optional<String> get(String namespace, String key);
        List<StoredEntry> list(String namespace);
        void put(String namespace, String key, String json);
        void remove(String namespace, String key);
        void upsertHistory(HistoryItem item);
        List<HistoryItem> searchHistory(String query, int limit, int offset);
        @Override void close();
    }
    public interface DeviceService {
        UUID localId();
        List<Peer> peers();
        Optional<Peer> find(UUID id);
        CompletionStage<Peer> connect(String host, int port);
        CompletionStage<Boolean> sendText(Peer target, String text);
        Settings settings();
        CompletionStage<Void> updateSettings(Settings settings);
    }
    public interface Network extends AutoCloseable {
        RpcClient rpc(); RpcRouter router(); Codec codec(); DeviceService devices();
        void start() throws IOException;
        @Override void close();
    }
    public interface TransferService extends AutoCloseable {
        CompletionStage<UUID> send(Peer target, Path source);
        CompletionStage<Manifest> scan(UUID sourceId, Path source);
        CompletionStage<Manifest> manifest(Peer peer, SourceRef source);
        CompletionStage<UUID> download(DownloadSpec spec);
        CompletionStage<TransferView> await(UUID id);
        CompletionStage<Void> control(UUID id, Control control);
        List<TransferView> transfers();
        void start();
        @Override void close();
    }
    public interface ShareService extends AutoCloseable {
        CompletionStage<ResourceInfo> publish(Path source);
        CompletionStage<Void> unpublish(UUID resourceId);
        List<ResourceInfo> localResources();
        CompletionStage<List<ResourceInfo>> browse(Peer peer);
        CompletionStage<SourceRef> authorize(Peer peer, UUID resourceId, AccessPurpose purpose);
        void start();
        @Override void close();
    }
    public interface SyncService extends AutoCloseable {
        CompletionStage<UUID> subscribe(Peer peer, ResourceInfo resource, Path localRoot, boolean autoUpdate);
        CompletionStage<Void> check(UUID id);
        CompletionStage<Void> sync(UUID id);
        CompletionStage<Void> setAutoUpdate(UUID id, boolean enabled);
        CompletionStage<Void> unsubscribe(UUID id);
        List<SubscriptionView> subscriptions();
        void start();
        @Override void close();
    }
    public interface PreviewService extends AutoCloseable {
        CompletionStage<PreviewData> local(Path file);
        CompletionStage<PreviewData> remote(Peer peer, SourceRef source, String relativePath);
        @Override void close();
    }
    public record AppContext(DeviceService devices, TransferService transfers, ShareService shares,
                             SyncService sync, PreviewService preview, StateStore store) {}
}
