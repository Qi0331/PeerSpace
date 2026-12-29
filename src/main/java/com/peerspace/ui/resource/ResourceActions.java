package com.peerspace.ui.resource;

import static com.peerspace.contract.Contracts.*;
import com.peerspace.contract.ContractRules;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** D's download orchestration. B owns all transfer execution and history. */
public final class ResourceActions implements AutoCloseable {
    private final AppContext context;
    private final ThreadPoolExecutor files = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(16), r -> { var t = new Thread(r, "peerspace-resource-files"); t.setDaemon(true); return t; });
    private final Set<Path> reserved = new HashSet<>();
    private final Set<CompletableFuture<?>> pending = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    public ResourceActions(AppContext context) { this.context = Objects.requireNonNull(context); }

    public CompletionStage<UUID> download(Peer peer, UUID resourceId) {
        var result = new CompletableFuture<UUID>(); pending.add(result);
        result.whenComplete((v, e) -> pending.remove(result));
        if (closed) { result.completeExceptionally(new IOException("资源页面已关闭")); return result; }
        context.shares().authorize(peer, resourceId, AccessPurpose.DOWNLOAD).thenCompose(source ->
            context.transfers().manifest(peer, source).thenCompose(manifest -> plan(peer, source, manifest, null)))
            .whenComplete((id, error) -> { if (error != null) result.completeExceptionally(error); else result.complete(id); });
        return result;
    }

    /** Downloads all files (when selectedPaths is null) or only the selected subset using an authorized manifest. */
    public CompletionStage<UUID> downloadAuthorized(Peer peer, SourceRef source, Manifest manifest, Set<String> selectedPaths) {
        var result = new CompletableFuture<UUID>(); pending.add(result);
        result.whenComplete((v, e) -> pending.remove(result));
        if (closed) { result.completeExceptionally(new IOException("资源页面已关闭")); return result; }
        plan(peer, source, manifest, selectedPaths)
            .whenComplete((id, error) -> { if (error != null) result.completeExceptionally(error); else result.complete(id); });
        return result;
    }

    private CompletionStage<UUID> plan(Peer peer, SourceRef source, Manifest manifest, Set<String> selectedPaths) {
        var result = new CompletableFuture<UUID>();
        if (closed) { result.completeExceptionally(new IOException("资源页面已关闭")); return result; }
        try { files.execute(() -> {
            Path reservation = null;
            try {
                if (closed) throw new IOException("资源页面已关闭");
                if (manifest == null || source == null || !source.id().equals(manifest.sourceId()) || manifest.entries() == null
                        || manifest.entries().size() > MAX_ENTRIES || !ContractRules.revision(manifest).equals(manifest.revision()))
                    throw new IOException("下载清单无效，请重新获取");
                boolean partial = selectedPaths != null;
                if (partial && selectedPaths.isEmpty()) throw new IOException("请至少勾选一个要下载的文件");

                List<Entry> targetFiles = new ArrayList<>();
                for (var entry : manifest.entries()) {
                    if (entry.kind() == EntryKind.FILE && (!partial || selectedPaths.contains(entry.path()))) {
                        ContractRules.requireRelativePath(entry.path());
                        targetFiles.add(entry);
                    }
                }
                if (partial && targetFiles.isEmpty()) throw new IOException("未找到勾选的文件，请重新浏览后再试");

                Path directory = context.devices().settings().downloadDir().toAbsolutePath().normalize();
                createDirectory(directory); checkDirectory(directory);

                boolean singleExtractedFile = partial && manifest.directory() && targetFiles.size() == 1;
                boolean destIsDirectory = manifest.directory() && !singleExtractedFile;
                String baseName = singleExtractedFile ? leafName(targetFiles.getFirst().path()) : manifest.rootName();

                Path selected = null;
                for (int i = 0; i < 10_000; i++) {
                    String name = i == 0 ? baseName : renamed(baseName, i, destIsDirectory);
                    ContractRules.requireRelativePath(name);
                    var candidate = directory.resolve(name);
                    if (!Files.exists(candidate, LinkOption.NOFOLLOW_LINKS) && !reserved.contains(candidate)) { selected = candidate; break; }
                }
                if (selected == null) throw new IOException("无法选择无冲突下载名称");
                reservation = selected; reserved.add(selected);

                var plans = new ArrayList<FilePlan>(targetFiles.size());
                for (var entry : targetFiles) {
                    String targetPath = destIsDirectory ? entry.path() : selected.getFileName().toString();
                    plans.add(new FilePlan(entry.path(), targetPath, null, List.of()));
                }
                var spec = new DownloadSpec(UUID.randomUUID(), peer, source, manifest,
                        destIsDirectory ? selected : directory, List.copyOf(plans), !partial, TransferKind.RESOURCE);
                Path held = reservation;
                context.transfers().download(spec).whenComplete((id, error) -> {
                    if (error != null) { release(held); result.completeExceptionally(error); }
                    else {
                        // Keep the name reserved until B reports a terminal state, not just queue acceptance.
                        context.transfers().await(id).whenComplete((state, failure) -> release(held));
                        result.complete(id);
                    }
                });
            } catch (Exception e) { if (reservation != null) reserved.remove(reservation); result.completeExceptionally(e); }
        }); } catch (RejectedExecutionException e) { result.completeExceptionally(new IOException("下载准备队列已满或已关闭", e)); }
        return result;
    }

    private static String leafName(String relativePath) {
        int slash = relativePath.lastIndexOf('/');
        return slash >= 0 ? relativePath.substring(slash + 1) : relativePath;
    }

    private void release(Path path) {
        try { files.execute(() -> reserved.remove(path)); }
        catch (RejectedExecutionException ignored) { /* Page is closed; reservations are no longer used. */ }
    }

    private static String renamed(String name, int index, boolean directory) {
        int dot = directory ? -1 : name.lastIndexOf('.');
        String suffix = " (" + index + ")";
        String extension = dot > 0 ? name.substring(dot) : "";
        String stem = dot > 0 ? name.substring(0, dot) : name;
        int available = 255 - suffix.length() - extension.length();
        if (available < 1) throw new IllegalArgumentException("文件扩展名过长");
        if (stem.length() > available) {
            int end = available;
            if (Character.isHighSurrogate(stem.charAt(end - 1))) end--;
            stem = stem.substring(0, end);
        }
        return stem + suffix + extension;
    }

    private static void checkDirectory(Path directory) throws IOException {
        Path cursor = directory.getRoot();
        for (var part : directory) {
            cursor = cursor.resolve(part);
            var attrs = Files.readAttributes(cursor, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attrs.isDirectory() || attrs.isSymbolicLink() || attrs.isOther()) throw new IOException("下载目录包含链接或不是目录");
        }
        // toRealPath expands Windows 8.3 short names (RUNNER~1); the per-component checks
        // above already reject symlinks and junctions, so equality is not a redirect test.
        directory.toRealPath();
    }

    private static void createDirectory(Path directory) throws IOException {
        Path cursor = directory.getRoot();
        for (var part : directory) {
            cursor = cursor.resolve(part);
            if (!Files.exists(cursor, LinkOption.NOFOLLOW_LINKS)) {
                try { Files.createDirectory(cursor); } catch (FileAlreadyExistsException concurrentCreation) { /* Rechecked below. */ }
            }
            var attrs = Files.readAttributes(cursor, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attrs.isDirectory() || attrs.isSymbolicLink() || attrs.isOther()) throw new IOException("下载目录包含链接或不是目录");
        }
    }

    @Override public void close() {
        closed = true; files.shutdownNow();
        for (var future : pending) future.completeExceptionally(new IOException("资源页面已关闭"));
    }
}
