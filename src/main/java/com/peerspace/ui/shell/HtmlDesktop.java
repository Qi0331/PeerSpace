package com.peerspace.ui.shell;

import com.google.gson.*;
import com.peerspace.contract.Contracts.*;
import com.peerspace.ui.resource.ResourceActions;
import javafx.application.Platform;
import javafx.concurrent.Worker;
import javafx.scene.Scene;
import javafx.scene.input.*;
import javafx.scene.web.WebView;
import javafx.stage.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;

/** Only the bundled document can issue commands. Never expose Java objects to script. */
public final class HtmlDesktop implements AutoCloseable {
    private final WebView view = new WebView();
    private final Stage stage;
    private final AppContext context;
    private final ResourceActions resources;
    private final Gson json = new GsonBuilder().registerTypeHierarchyAdapter(Path.class,
            (JsonSerializer<Path>) (value, type, ctx) -> new JsonPrimitive(value.toString())).create();
    private final Map<UUID, Path> files = new LinkedHashMap<>();
    private final ExecutorService database = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(8), r -> new Thread(r, "desktop-history"));
    private List<HistoryItem> history = List.of();
    private List<ResourceInfo> remote = List.of();
    private Peer owner;
    private SourceRef authorized;
    private List<String> previewPaths = List.of();
    private int browseVersion, previewVersion, historyVersion;
    private boolean ready, closed;

    private HtmlDesktop(Stage stage, AppContext context) {
        this.stage = stage;
        this.context = context;
        resources = new ResourceActions(context);
    }

    public static void show(Stage stage, AppContext context) {
        new HtmlDesktop(stage, context).open();
    }

    private static String asset(String name) {
        try (var stream = HtmlDesktop.class.getResourceAsStream("/web/" + name)) {
            return new String(Objects.requireNonNull(stream, name).readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void open() {
        var engine = view.getEngine();
        view.setContextMenuEnabled(false);
        engine.setCreatePopupHandler(request -> null);
        engine.setPromptHandler(request -> {
            if (ready && !closed && request.getMessage().equals("peerspace")) {
                // Return from WebKit before opening native dialogs or invoking JS callbacks.
                Platform.runLater(() -> dispatch(request.getDefaultValue()));
            }
            return "";
        });
        engine.getLoadWorker().stateProperty().addListener((obs, old, state) -> {
            if (state == Worker.State.SCHEDULED) ready = false;
            if (closed) return;
            if (state == Worker.State.FAILED) {
                showFailure(engine.getLoadWorker().getException());
            }
            if (state == Worker.State.SUCCEEDED && engine.getLocation().isEmpty()) {
                try {
                    ready = true;
                    engine.executeScript("boot()");
                    stage.setTitle("PeerSpace · 局域网文件共享");
                } catch (RuntimeException error) {
                    showFailure(error);
                }
            }
        });
        view.addEventFilter(DragEvent.DRAG_ENTERED, event -> {
            if (ready && event.getDragboard().hasFiles()) emit("drag", true);
        });
        view.addEventFilter(DragEvent.DRAG_EXITED, event -> emit("drag", false));
        view.addEventFilter(DragEvent.DRAG_OVER, event -> {
            if (event.getDragboard().hasFiles()) event.acceptTransferModes(TransferMode.COPY);
            event.consume();
        });
        view.addEventFilter(DragEvent.DRAG_DROPPED, event -> {
            emit("drag", false);
            boolean accepted = ready && event.getDragboard().hasFiles();
            if (accepted) {
                addFiles(event.getDragboard().getFiles());
                engine.executeScript("openPage('quick'); setMode('files')");
            }
            event.setDropCompleted(accepted);
            event.consume();
        });
        stage.setMinWidth(1000);
        stage.setMinHeight(650);
        stage.setScene(new Scene(view, 1180, 760));
        stage.addEventHandler(WindowEvent.WINDOW_HIDDEN, e -> close());
        stage.sizeToScene();
        stage.centerOnScreen();
        stage.show();
        engine.loadContent(asset("index.html").replace("/*CSS*/", asset("style.css"))
                .replace("/*JS*/", asset("app.js")));
    }

    private void showFailure(Throwable error) {
        ready = false;
        System.getLogger(getClass().getName()).log(System.Logger.Level.ERROR, "界面加载失败", error);
        stage.setTitle("PeerSpace · 加载失败");
        stage.setScene(new Scene(new javafx.scene.control.Label("无法加载本地页面，请检查安装文件后重启。")));
    }

    private void emit(String name, Object data) {
        if (ready && !closed) view.getEngine().executeScript("receive('" + name + "'," + json.toJson(data) + ")");
    }

    private void addFiles(List<File> selected) {
        if (selected != null) for (File file : selected) {
            Path path = file.toPath().toAbsolutePath().normalize();
            if (!files.containsValue(path)) files.put(UUID.randomUUID(), path);
        }
        emit("files", files.entrySet().stream().map(e -> {
            Path p = e.getValue();
            boolean dir = java.nio.file.Files.isDirectory(p);
            long size = 0;
            if (!dir) {
                try { size = java.nio.file.Files.size(p); } catch (IOException ignored) {}
            }
            return Map.of(
                    "id", e.getKey(),
                    "name", p.getFileName() == null ? p.toString() : p.getFileName().toString(),
                    "directory", dir,
                    "size", size);
        }).toList());
    }

    private Peer peer(String id) {
        return context.devices().find(UUID.fromString(id)).orElseThrow(() -> new IllegalStateException("设备已离线"));
    }

    private void dispatch(String raw) {
        if (closed || !ready) return;
        int serial = 0;
        try {
            var request = JsonParser.parseString(raw).getAsJsonObject();
            serial = request.get("serial").getAsInt();
            int ticket = serial;
            run(request.get("action").getAsString(), request.getAsJsonObject("args"))
                    .whenComplete((value, error) -> Platform.runLater(() -> reply(ticket, value, error)));
        } catch (RuntimeException error) {
            reply(serial, null, error);
        }
    }

    private void reply(int ticket, Object result, Throwable error) {
        if (error != null) while (error.getCause() != null) error = error.getCause();
        emit("reply", new Object[]{ticket, result, error == null ? null :
                Objects.toString(error.getMessage(), "操作失败，请重试")});
    }

    private static CompletionStage<?> done(Object value) {
        return CompletableFuture.completedFuture(value);
    }

    private static String historyKey(HistoryItem item) {
        return item.id() + "-" + item.kind() + "-" + item.direction();
    }

    private JsonObject historyRow(HistoryItem item) {
        var row = json.toJsonTree(item).getAsJsonObject();
        row.addProperty("key", historyKey(item));
        if (item.localPath() != null && !item.localPath().isBlank()) {
            try {
                Path path = Path.of(item.localPath());
                row.addProperty("previewable", java.nio.file.Files.isRegularFile(path));
                row.addProperty("missing", java.nio.file.Files.notExists(path));
            } catch (java.nio.file.InvalidPathException invalid) {
                row.addProperty("missing", true);
            }
        }
        return row;
    }

    private CompletionStage<?> run(String action, JsonObject args) {
        String id = args.has("id") ? args.get("id").getAsString() : "";
        var devices = context.devices();
        var transfers = context.transfers();
        var sync = context.sync();
        var shares = context.shares();
        return switch (action) {
            case "state" -> done(Map.of("localId", devices.localId().toString(), "peers", devices.peers(),
                    "settings", devices.settings(), "tasks", transfers.transfers(),
                    "subscriptions", sync.subscriptions(), "mine", shares.localResources()));
            case "connect" -> devices.connect(args.get("host").getAsString(), args.get("port").getAsInt());
            case "files" -> {
                addFiles(new FileChooser().showOpenMultipleDialog(stage));
                yield done(null);
            }
            case "folder", "directory" -> {
                var file = new DirectoryChooser().showDialog(stage);
                if (file != null && action.equals("folder")) addFiles(List.of(file));
                yield done(file == null ? null : file.toString());
            }
            case "remove" -> {
                files.remove(UUID.fromString(id));
                addFiles(null);
                yield done(null);
            }
            case "clearFiles" -> {
                files.clear();
                addFiles(null);
                yield done(null);
            }
            case "send" -> transfers.send(peer(id), Objects.requireNonNull(files.get(
                    UUID.fromString(args.get("file").getAsString())), "文件已移除"));
            case "text" -> devices.sendText(peer(id), args.get("text").getAsString());
            case "control" -> transfers.control(UUID.fromString(id), Control.valueOf(args.get("control").getAsString()));
            case "settings" -> devices.updateSettings(new Settings(args.get("name").getAsString().strip(),
                    Path.of(args.get("path").getAsString().strip()).normalize(), args.get("count").getAsInt(),
                    args.get("auto").getAsBoolean()));
            case "history" -> {
                int version = ++historyVersion;
                yield CompletableFuture.supplyAsync(() -> {
                    var items = context.store().searchHistory(
                            args.get("query").getAsString(), 21, args.get("offset").getAsInt());
                    return Map.entry(items, items.stream().map(this::historyRow).toList());
                }, database)
                        .thenApplyAsync(result -> {
                            if (version == historyVersion) history = result.getKey();
                            return result.getValue();
                        }, Platform::runLater);
            }
            case "copy", "past" -> {
                var item = history.stream().filter(h -> historyKey(h).equals(id)).findFirst().orElseThrow();
                if (action.equals("past")) yield preview(context.preview().local(Path.of(item.localPath())));
                var content = new ClipboardContent();
                content.putString(Objects.requireNonNull(item.text()));
                yield done(Clipboard.getSystemClipboard().setContent(content));
            }
            case "check" -> sync.check(UUID.fromString(id));
            case "sync" -> sync.sync(UUID.fromString(id));
            case "auto" -> sync.setAutoUpdate(UUID.fromString(id), args.get("enabled").getAsBoolean());
            case "unsubscribe" -> sync.unsubscribe(UUID.fromString(id));
            case "openSubDir" -> {
                var sub = sync.subscriptions().stream().filter(s -> s.id().toString().equals(id)).findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("订阅不存在"));
                yield openDirectory(sub.localRoot());
            }
            case "openHistoryDir" -> {
                var item = history.stream().filter(h -> historyKey(h).equals(id)).findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("历史记录不存在"));
                if (item.localPath() == null || item.localPath().isBlank()) {
                    throw new IllegalStateException("该记录没有关联的本地路径");
                }
                yield openDirectory(Path.of(item.localPath()));
            }
            case "publish", "publishFolder", "local" -> {
                File file = action.equals("publishFolder") ? new DirectoryChooser().showDialog(stage)
                        : new FileChooser().showOpenDialog(stage);
                if (file == null) yield done(null);
                if (action.equals("local")) yield preview(context.preview().local(file.toPath()));
                yield shares.publish(file.toPath());
            }
            case "revoke" -> shares.unpublish(UUID.fromString(id));
            case "browse" -> {
                int version = ++browseVersion;
                previewVersion++;
                authorized = null;
                remote = List.of();
                owner = peer(id);
                yield shares.browse(owner).thenApplyAsync(list -> {
                    if (version == browseVersion) remote = list;
                    return list;
                }, Platform::runLater);
            }
            case "download", "subscribe", "inspect" -> {
                var resource = remote.stream().filter(r -> r.id().toString().equals(id)).findFirst().orElseThrow();
                var target = owner;
                if (action.equals("download")) yield resources.download(target, resource.id());
                if (action.equals("subscribe")) {
                    File dir = new DirectoryChooser().showDialog(stage);
                    if (dir == null) yield done(null);
                    yield sync.subscribe(target, resource, dir.toPath(), devices.settings().autoSyncDefault());
                }
                int version = ++previewVersion;
                authorized = null;
                yield shares.authorize(target, resource.id(), AccessPurpose.PREVIEW).thenCompose(source ->
                        transfers.manifest(target, source).thenApplyAsync(manifest -> {
                            if (version != previewVersion) throw new CancellationException("预览已切换");
                            authorized = source;
                            previewPaths = manifest.entries().stream().filter(e -> e.kind() == EntryKind.FILE)
                                    .map(Entry::path).toList();
                            return previewPaths;
                        }, Platform::runLater));
            }
            case "remote" -> preview(context.preview().remote(owner, Objects.requireNonNull(authorized),
                    previewPaths.get(Integer.parseInt(id))));
            default -> throw new IllegalArgumentException("未知操作");
        };
    }

    private CompletionStage<?> openDirectory(Path raw) {
        return CompletableFuture.runAsync(() -> {
            Path target = raw.toAbsolutePath().normalize();
            Path dir = java.nio.file.Files.isDirectory(target) ? target
                    : (java.nio.file.Files.exists(target) ? target.getParent() : null);
            if (dir == null || !java.nio.file.Files.isDirectory(dir)) {
                throw new IllegalStateException("本地路径已不存在或已被移动");
            }
            try {
                if (java.awt.Desktop.isDesktopSupported()) {
                    java.awt.Desktop.getDesktop().open(dir.toFile());
                } else {
                    throw new IllegalStateException("当前桌面环境不支持打开文件管理器");
                }
            } catch (IOException e) {
                throw new UncheckedIOException("无法打开目录：" + e.getMessage(), e);
            }
        }, database);
    }

    private CompletionStage<?> preview(CompletionStage<PreviewData> data) {
        return data.thenApply(result -> Map.of("meta", result.meta(), "content",
                result.meta().kind() == PreviewKind.IMAGE_PNG ? Base64.getEncoder().encodeToString(result.bytes())
                        : new String(result.bytes(), StandardCharsets.UTF_8)));
    }

    @Override public void close() {
        closed = true;
        database.shutdownNow();
        resources.close();
        ApprovalModule.closeAll();
        view.getEngine().load(null);
    }
}
