package com.peerspace.preview;

import static com.peerspace.contract.Contracts.*;
import com.peerspace.contract.ContractRules;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** All preview work, including incoming requests, shares one bounded decoding executor. */
final class PreviewServiceImpl implements PreviewService {
    private static final Set<String> IMAGE_TYPES = Set.of("png", "jpg", "jpeg", "gif", "bmp");
    private static final Set<String> REMOTE_IMAGE_TYPES = Set.of("png", "jpg", "jpeg", "gif", "bmp", "pdf");
    private static final Set<String> DOCUMENT_TYPES = Set.of("docx", "pptx", "xlsx", "zip", "jar");
    private static final Set<String> TEXT_TYPES = Set.of("txt", "md", "java", "json", "xml", "css", "fxml",
            "html", "htm", "js", "ts", "py", "c", "cpp", "h", "sql", "yaml", "yml", "properties", "csv", "log",
            "sh", "bat", "ps1", "ini", "toml", "gradle", "kt", "go", "rs", "vue", "tex");
    private final RpcClient rpc;
    private final Codec codec;
    private final SourceRegistry sources;
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(8), runnable -> {
                Thread thread = new Thread(runnable, "peerspace-preview");
                thread.setDaemon(true);
                return thread;
            }, new ThreadPoolExecutor.AbortPolicy());
    private final Set<CompletableFuture<?>> pending = ConcurrentHashMap.newKeySet();
    private final AbstractPreviewHandler image = new ImagePreviewHandler();
    private final AbstractPreviewHandler pdf = new PdfPreviewHandler();
    private final AbstractPreviewHandler document = new DocumentPreviewHandler();
    private final AbstractPreviewHandler text = new TextPreviewHandler();
    private final AbstractPreviewHandler metadata = new AbstractPreviewHandler() {
        @Override PreviewData decode(Path file, PreviewMeta meta) { return new PreviewData(meta, new byte[0]); }
    };
    private volatile boolean closed;

    PreviewServiceImpl(RpcClient rpc, RpcRouter router, Codec codec, SourceRegistry sources) {
        this.rpc = Objects.requireNonNull(rpc);
        this.codec = Objects.requireNonNull(codec);
        this.sources = Objects.requireNonNull(sources);
        Objects.requireNonNull(router).register(Op.PREVIEW, this::handle);
    }

    @FunctionalInterface private interface Job { PreviewData run() throws IOException; }

    private CompletionStage<PreviewData> submit(Job job) {
        var result = new CompletableFuture<PreviewData>();
        pending.add(result);
        result.whenComplete((value, error) -> pending.remove(result));
        if (closed) result.completeExceptionally(new IOException("预览服务已关闭"));
        else try {
            worker.execute(() -> {
                if (result.isDone()) return;
                try { result.complete(job.run()); }
                catch (Exception error) { result.completeExceptionally(error); }
            });
        } catch (RejectedExecutionException error) {
            result.completeExceptionally(new RpcFailure(ErrorCode.BUSY, "预览队列已满或服务已关闭"));
        }
        return result;
    }

    @Override public CompletionStage<PreviewData> local(Path file) {
        return submit(() -> read(checkedPath(Objects.requireNonNull(file))));
    }

    @Override public CompletionStage<PreviewData> remote(Peer peer, SourceRef source, String relativePath) {
        return submit(() -> {
            requireRequest(new PreviewRequest(source, relativePath));
            if (peer == null || peer.id() == null) throw new RpcFailure(ErrorCode.BAD_REQUEST, "缺少设备");
            var reply = rpc.call(peer, Op.PREVIEW, codec.encode(new PreviewRequest(source, relativePath)));
            if (reply == null || reply.payload() == null) throw new IOException("预览响应缺少负载");
            if (reply.payload().length > MAX_PREVIEW_PAYLOAD_BYTES) throw new IOException("预览负载超限");
            PreviewMeta meta;
            try { meta = codec.decode(reply.bodyJson(), PreviewMeta.class); }
            catch (RuntimeException error) { throw new IOException("预览响应格式错误", error); }
            // Copy before validation/publication: remote buffers may be reused by their owner.
            byte[] bytes = reply.payload().clone();
            validateRemote(meta, bytes);
            return new PreviewData(meta, bytes);
        });
    }

    private RpcReply handle(RpcContext context, String body) throws IOException {
        PreviewRequest request;
        try { request = codec.decode(body, PreviewRequest.class); }
        catch (RuntimeException error) { throw new RpcFailure(ErrorCode.BAD_REQUEST, "预览请求格式错误"); }
        requireRequest(request);
        if (context == null || context.remote() == null || context.remote().id() == null)
            throw new RpcFailure(ErrorCode.BAD_REQUEST, "缺少请求设备");
        var future = submit(() -> {
            var source = sources.resolve(context.remote(), request.source())
                    .orElseThrow(() -> new RpcFailure(ErrorCode.NOT_AUTHORIZED, "未获共享访问授权"));
            Path root = checkedPath(source.path());
            Path file;
            if (Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
                file = checkedPath(ContractRules.resolveInside(root, request.path()));
                if (!file.startsWith(root)) throw new RpcFailure(ErrorCode.NOT_AUTHORIZED, "路径超出共享根");
            } else {
                if (!root.getFileName().toString().equals(request.path()))
                    throw new RpcFailure(ErrorCode.NOT_FOUND, "共享文件路径不匹配");
                file = root;
            }
            return read(file);
        }).toCompletableFuture();
        try {
            var data = future.get(15, TimeUnit.SECONDS);
            return new RpcReply(codec.encode(data.meta()), data.bytes());
        } catch (InterruptedException error) {
            future.cancel(false);
            Thread.currentThread().interrupt();
            throw new IOException("预览请求被中断", error);
        } catch (TimeoutException error) {
            future.cancel(false);
            throw new RpcFailure(ErrorCode.BUSY, "预览繁忙，请重试");
        } catch (ExecutionException error) {
            if (error.getCause() instanceof IOException io) throw io;
            throw new IOException("预览失败", error.getCause());
        }
    }

    private static void requireRequest(PreviewRequest request) throws RpcFailure {
        if (request == null || request.source() == null || request.source().kind() != SourceKind.SHARE
                || request.source().id() == null || request.source().token() == null
                || !request.source().token().matches("[A-Za-z0-9_-]{43}"))
            throw new RpcFailure(ErrorCode.BAD_REQUEST, "预览必须使用有效的共享凭据");
        try { ContractRules.requireRelativePath(request.path()); }
        catch (IllegalArgumentException error) { throw new RpcFailure(ErrorCode.BAD_REQUEST, "非法预览路径"); }
    }

    /** Check each ancestor, including Windows junctions (isOther), and resolve real paths. */
    private static Path checkedPath(Path input) throws IOException {
        Path absolute = input.toAbsolutePath().normalize();
        Path cursor = absolute.getRoot();
        for (Path part : absolute) {
            cursor = cursor.resolve(part);
            var attrs = Files.readAttributes(cursor, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (attrs.isSymbolicLink() || attrs.isOther()) throw new IOException("不允许链接或重解析点");
        }
        // Canonicalize (8.3 short names, case) after the no-follow checks above; equality with
        // the lexical path is not a valid redirect test on Windows CI runners.
        return absolute.toRealPath();
    }

    private PreviewData read(Path file) throws IOException {
        file = checkedPath(file);
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String extension = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        AbstractPreviewHandler handler = IMAGE_TYPES.contains(extension) ? image
                : "pdf".equals(extension) ? pdf
                : DOCUMENT_TYPES.contains(extension) ? document
                : TEXT_TYPES.contains(extension) ? text : metadata;
        PreviewData result = handler.preview(file);
        checkedPath(file);
        return result;
    }

    static void validateRemote(PreviewMeta meta, byte[] bytes) throws IOException {
        if (meta == null || meta.kind() == null || meta.name() == null || meta.type() == null
                || meta.type().length() > 255 || meta.type().chars().anyMatch(Character::isISOControl)
                || meta.size() < 0 || bytes.length > MAX_PREVIEW_PAYLOAD_BYTES)
            throw new IOException("非法预览元数据或负载");
        try {
            ContractRules.requireRelativePath(meta.name());
            if (meta.name().contains("/")) throw new IllegalArgumentException();
        } catch (IllegalArgumentException error) { throw new IOException("非法预览文件名", error); }
        switch (meta.kind()) {
            case METADATA_ONLY -> {
                if (bytes.length != 0 || meta.truncated()) throw new IOException("文件信息响应含非法内容");
            }
            case TEXT_UTF8 -> {
                if (bytes.length > MAX_TEXT_BYTES) throw new IOException("文本长度超限");
                if (!DOCUMENT_TYPES.contains(meta.type())) {
                    if (bytes.length > meta.size() || (!meta.truncated() && bytes.length != meta.size()))
                        throw new IOException("文本长度不匹配");
                }
                StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes));
            }
            case IMAGE_PNG -> {
                if (meta.truncated() || meta.size() <= 0 || meta.size() > MAX_PREVIEW_SOURCE_BYTES
                        || !REMOTE_IMAGE_TYPES.contains(meta.type()))
                    throw new IOException("非法图片元数据");
                try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
                    var readers = ImageIO.getImageReaders(stream);
                    if (!readers.hasNext()) throw new IOException("无效 PNG 缩略图");
                    var reader = readers.next();
                    try {
                        reader.setInput(stream, true, true);
                        int width = reader.getWidth(0), height = reader.getHeight(0);
                        if (!reader.getFormatName().equalsIgnoreCase("png") || width <= 0 || height <= 0
                                || width > MAX_PREVIEW_THUMB_EDGE || height > MAX_PREVIEW_THUMB_EDGE)
                            throw new IOException("缩略图格式或尺寸超限");
                        var decoded = reader.read(0); // At most 1024 x 1024 after header checks.
                        if (decoded == null) throw new IOException("缩略图损坏");
                        decoded.flush();
                    } finally { reader.dispose(); }
                }
            }
        }
    }

    @Override public void close() {
        closed = true;
        worker.shutdownNow();
        for (var future : pending) future.completeExceptionally(new IOException("预览服务已关闭"));
    }
}
