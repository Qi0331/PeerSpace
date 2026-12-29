package com.peerspace.ui.shell;

import com.google.gson.*;
import com.peerspace.contract.Contracts;
import com.peerspace.contract.Contracts.*;
import com.peerspace.ui.resource.ResourceActions;
import javafx.application.Platform;
import javafx.concurrent.Worker;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.input.*;
import javafx.scene.web.WebView;
import javafx.stage.*;
import java.io.*;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;

/** Only the bundled document can issue commands. Never expose Java objects to script. */
public final class HtmlDesktop implements AutoCloseable {
    private static final String DELETED_TASKS_NS = "ui.deletedTasks";
    private static final String DELETED_HISTORY_NS = "ui.deletedHistory";
    private static final EnumSet<TransferState> ACTIVE_CLOSE_STATES = EnumSet.of(
            TransferState.WAITING_APPROVAL, TransferState.QUEUED, TransferState.RUNNING,
            TransferState.VERIFYING, TransferState.PAUSED);
    private static final EnumSet<TransferState> DELETABLE_TASK_STATES = EnumSet.of(
            TransferState.COMPLETED, TransferState.CANCELLED, TransferState.REJECTED,
            TransferState.FAILED, TransferState.CONFLICT);
    private static final List<String> VIRTUAL_NIC_KEYWORDS = List.of(
            "hyper-v", "virtual", "vethernet", "wsl", "vmware", "vbox", "virtualbox",
            "docker", "tailscale", "wireguard", "zerotier", "tap-", "tun", "tunnel",
            "vpn", "bluetooth", "npcap", "loopback", "teredo", "isatap", "clash", "mihomo");

    private final WebView view = new WebView();
    private final Stage stage;
    private final AppContext context;
    private final int tcpPort;
    private final ResourceActions resources;
    private final Gson json = new GsonBuilder().registerTypeHierarchyAdapter(Path.class,
            (JsonSerializer<Path>) (value, type, ctx) -> new JsonPrimitive(value.toString())).create();
    private final Map<UUID, Path> files = new LinkedHashMap<>();
    private final Set<String> deletedTaskIds = ConcurrentHashMap.newKeySet();
    private final Set<String> deletedHistoryKeys = ConcurrentHashMap.newKeySet();
    private final ExecutorService database = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(16), r -> {
                Thread t = new Thread(r, "desktop-history");
                t.setDaemon(true);
                return t;
            }, new ThreadPoolExecutor.DiscardOldestPolicy());
    private List<HistoryItem> history = List.of();
    private List<ResourceInfo> remote = List.of();
    private List<File> pendingDrop = List.of();
    private Peer owner;
    private Peer inspectedOwner;
    private SourceRef authorized;
    private Manifest inspectedManifest;
    private int browseVersion, inspectVersion, historyVersion;
    private boolean ready, closed, forceClose, settingsDirty;

    private record AdapterInfo(int priority, String label, String host) {}

    private HtmlDesktop(Stage stage, AppContext context, int tcpPort) {
        this.stage = stage;
        this.context = context;
        this.tcpPort = tcpPort > 0 ? tcpPort : Contracts.TCP_PORT;
        resources = new ResourceActions(context);
        try {
            for (var entry : context.store().list(DELETED_TASKS_NS)) {
                deletedTaskIds.add(entry.key());
            }
            for (var entry : context.store().list(DELETED_HISTORY_NS)) {
                deletedHistoryKeys.add(entry.key());
            }
        } catch (RuntimeException ignored) {}
    }

    public static void show(Stage stage, AppContext context) {
        show(stage, context, Contracts.TCP_PORT);
    }

    public static void show(Stage stage, AppContext context, int tcpPort) {
        new HtmlDesktop(stage, context, tcpPort).open();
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
                List<File> dropped = List.copyOf(event.getDragboard().getFiles());
                pendingDrop = dropped;
                emit("dropped", dropped.stream().map(HtmlDesktop::fileSummary).toList());
            }
            event.setDropCompleted(accepted);
            event.consume();
        });
        stage.setOnCloseRequest(this::handleCloseRequest);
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

    private void handleCloseRequest(WindowEvent event) {
        if (forceClose || closed) return;
        long activeCount = context.transfers().transfers().stream()
                .filter(t -> !deletedTaskIds.contains(t.id().toString()))
                .filter(t -> ACTIVE_CLOSE_STATES.contains(t.state()))
                .count();
        if (activeCount == 0 && !settingsDirty) return;

        event.consume();
        var reasons = new ArrayList<String>();
        if (activeCount > 0) {
            reasons.add("当前还有 " + activeCount + " 个传输任务未完成，退出将中断传输（下次打开可断点续传）。");
        }
        if (settingsDirty) {
            reasons.add("设置页面还有未保存的修改，直接退出将丢失这些修改。");
        }
        var stay = new ButtonType("继续留在软件中", ButtonBar.ButtonData.CANCEL_CLOSE);
        var exit = new ButtonType("仍要退出", ButtonBar.ButtonData.OK_DONE);
        var confirm = new Alert(Alert.AlertType.CONFIRMATION, String.join("\n\n", reasons), stay, exit);
        confirm.initOwner(stage);
        confirm.setTitle("确认退出 PeerSpace？");
        confirm.setHeaderText(activeCount > 0 ? "有传输任务正在进行" : "设置尚未保存");
        confirm.showAndWait().ifPresent(choice -> {
            if (exit.equals(choice)) {
                forceClose = true;
                stage.close();
            }
        });
    }

    private static Map<String, Object> fileSummary(File file) {
        Path p = file.toPath().toAbsolutePath().normalize();
        boolean dir = Files.isDirectory(p);
        long size = 0;
        if (!dir) {
            try { size = Files.size(p); } catch (IOException ignored) {}
        }
        return Map.of(
                "name", p.getFileName() == null ? p.toString() : p.getFileName().toString(),
                "directory", dir,
                "size", size);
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
            boolean dir = Files.isDirectory(p);
            long size = 0;
            if (!dir) {
                try { size = Files.size(p); } catch (IOException ignored) {}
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
                row.addProperty("previewable", Files.isRegularFile(path));
                row.addProperty("missing", Files.notExists(path));
            } catch (java.nio.file.InvalidPathException invalid) {
                row.addProperty("missing", true);
            }
        }
        return row;
    }

    private static boolean isVirtualAdapter(String name, String displayName) {
        String combined = (Objects.toString(name, "") + " " + Objects.toString(displayName, "")).toLowerCase(Locale.ROOT);
        for (String kw : VIRTUAL_NIC_KEYWORDS) {
            if (combined.contains(kw)) return true;
        }
        return false;
    }

    private static String adapterLabel(String name, String displayName) {
        String combined = (Objects.toString(name, "") + " " + Objects.toString(displayName, "")).toLowerCase(Locale.ROOT);
        if (combined.contains("wi-fi") || combined.contains("wlan") || combined.contains("wireless") || combined.contains("802.11")) {
            return "Wi-Fi";
        }
        if (combined.contains("apple") || combined.contains("iphone") || combined.contains("rndis") || combined.contains("usb")) {
            return "热点/USB";
        }
        if (combined.contains("eth") || combined.contains("realtek") || combined.contains("intel") || combined.contains("gigabit")) {
            return "有线网";
        }
        return "局域网";
    }

    private static int adapterPriority(String label, InetAddress addr) {
        int base = switch (label) {
            case "Wi-Fi" -> 0;
            case "热点/USB" -> 1;
            case "有线网" -> 2;
            default -> 3;
        };
        return addr.isSiteLocalAddress() ? base : base + 10;
    }

    static List<Map<String, String>> localNetworkAdapters() {
        var physical = new ArrayList<AdapterInfo>();
        var fallback = new ArrayList<AdapterInfo>();
        var seenHosts = new HashSet<String>();
        try {
            var interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                var nif = interfaces.nextElement();
                if (!nif.isUp() || nif.isLoopback() || nif.isVirtual()) continue;
                boolean virtual = isVirtualAdapter(nif.getName(), nif.getDisplayName());
                String label = adapterLabel(nif.getName(), nif.getDisplayName());
                var addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (!(addr instanceof Inet4Address) || addr.isLoopbackAddress() || addr.isLinkLocalAddress()) continue;
                    String host = addr.getHostAddress();
                    if (!seenHosts.add(host)) continue;
                    var info = new AdapterInfo(adapterPriority(label, addr), virtual ? "虚拟网卡" : label, host);
                    if (virtual) fallback.add(info);
                    else physical.add(info);
                }
            }
        } catch (Exception ignored) {}

        var chosen = physical.isEmpty() ? fallback : physical;
        chosen.sort(Comparator.comparingInt(AdapterInfo::priority).thenComparing(AdapterInfo::host));
        if (chosen.isEmpty()) {
            return List.of(Map.of("label", "本机", "host", "127.0.0.1"));
        }
        return chosen.stream().map(a -> Map.of("label", a.label(), "host", a.host())).toList();
    }

    private Map<String, Object> latestReceivedText() {
        try {
            for (var item : context.store().searchHistory("", 12, 0)) {
                if (deletedHistoryKeys.contains(historyKey(item))) continue;
                if (item.kind() == HistoryKind.TEXT && item.direction() == Direction.RECEIVE
                        && "ACCEPTED".equals(item.state()) && item.text() != null) {
                    return Map.of(
                            "id", item.id().toString(),
                            "peerName", Objects.toString(item.peerName(), "对方设备"),
                            "text", item.text(),
                            "time", item.time());
                }
            }
        } catch (RuntimeException ignored) {}
        return null;
    }

    private Optional<Path> resolveTaskPath(String taskId) {
        return context.store().get("transfer.tasks", taskId).flatMap(raw -> {
            try {
                var obj = JsonParser.parseString(raw).getAsJsonObject();
                String direction = obj.has("direction") && !obj.get("direction").isJsonNull()
                        ? obj.get("direction").getAsString() : "";
                if ("SEND".equals(direction) && obj.has("sourcePath") && !obj.get("sourcePath").isJsonNull()) {
                    return Optional.of(Path.of(obj.get("sourcePath").getAsString()));
                }
                if (obj.has("destinationRoot") && !obj.get("destinationRoot").isJsonNull()) {
                    Path root = Path.of(obj.get("destinationRoot").getAsString());
                    if (obj.has("files") && obj.get("files").isJsonArray()) {
                        var arr = obj.getAsJsonArray("files");
                        if (arr.size() == 1 && arr.get(0).isJsonObject()
                                && arr.get(0).getAsJsonObject().has("targetPath")) {
                            Path single = root.resolve(arr.get(0).getAsJsonObject().get("targetPath").getAsString()).normalize();
                            if (Files.isRegularFile(single)) return Optional.of(single);
                        }
                    }
                    return Optional.of(root);
                }
            } catch (RuntimeException ignored) {}
            return Optional.empty();
        });
    }

    private Optional<Path> resolveMinePath(String resourceId) {
        return context.store().get("share.resources", resourceId).flatMap(raw -> {
            try {
                var obj = JsonParser.parseString(raw).getAsJsonObject();
                if (obj.has("path") && !obj.get("path").isJsonNull()) {
                    return Optional.of(Path.of(obj.get("path").getAsString()));
                }
            } catch (RuntimeException ignored) {}
            return Optional.empty();
        });
    }

    private List<HistoryItem> searchHistoryFiltered(String q, String kind, String direction, int offset) {
        boolean allKind = kind == null || kind.isBlank() || "ALL".equals(kind);
        boolean allDir = direction == null || direction.isBlank() || "ALL".equals(direction);
        if (allKind && allDir && deletedHistoryKeys.isEmpty()) {
            return context.store().searchHistory(q, 21, offset);
        }
        HistoryKind targetKind = allKind ? null : HistoryKind.valueOf(kind);
        Direction targetDir = allDir ? null : Direction.valueOf(direction);
        var collected = new ArrayList<HistoryItem>(21);
        int skipped = 0;
        int rawOffset = 0;
        final int batch = 100;
        final int maxScan = 3000;
        while (rawOffset < maxScan && collected.size() < 21) {
            var page = context.store().searchHistory(q, batch, rawOffset);
            if (page.isEmpty()) break;
            for (var item : page) {
                if (deletedHistoryKeys.contains(historyKey(item))) continue;
                if ((targetKind == null || item.kind() == targetKind)
                        && (targetDir == null || item.direction() == targetDir)) {
                    if (skipped < offset) skipped++;
                    else {
                        collected.add(item);
                        if (collected.size() >= 21) break;
                    }
                }
            }
            if (page.size() < batch) break;
            rawOffset += batch;
        }
        return collected;
    }

    private CompletionStage<?> run(String action, JsonObject args) {
        String id = args.has("id") && !args.get("id").isJsonNull() ? args.get("id").getAsString() : "";
        var devices = context.devices();
        var transfers = context.transfers();
        var sync = context.sync();
        var shares = context.shares();
        return switch (action) {
            case "state" -> {
                var localId = devices.localId().toString();
                var peers = devices.peers();
                var settings = devices.settings();
                var tasks = transfers.transfers().stream()
                        .filter(t -> !deletedTaskIds.contains(t.id().toString()))
                        .toList();
                var subscriptions = sync.subscriptions();
                var mine = shares.localResources();
                yield CompletableFuture.supplyAsync(() -> {
                    var adapters = localNetworkAdapters();
                    var hosts = adapters.stream().map(a -> a.get("host")).toList();
                    var map = new LinkedHashMap<String, Object>();
                    map.put("localId", localId);
                    map.put("localPort", tcpPort);
                    map.put("localHosts", hosts);
                    map.put("localAdapters", adapters);
                    map.put("peers", peers);
                    map.put("settings", settings);
                    map.put("tasks", tasks);
                    map.put("subscriptions", subscriptions);
                    map.put("mine", mine);
                    map.put("latestText", latestReceivedText());
                    return map;
                }, database);
            }
            case "setDirty" -> {
                settingsDirty = args.has("dirty") && args.get("dirty").getAsBoolean();
                yield done(null);
            }
            case "deleteTask" -> {
                var target = transfers.transfers().stream()
                        .filter(t -> t.id().toString().equals(id))
                        .findFirst()
                        .orElse(null);
                if (target != null && !DELETABLE_TASK_STATES.contains(target.state())) {
                    throw new IllegalStateException("进行中的任务无法直接删除，请先取消后再删除");
                }
                yield CompletableFuture.runAsync(() -> {
                    deletedTaskIds.add(id);
                    context.store().put(DELETED_TASKS_NS, id, "1");
                    context.store().remove("transfer.tasks", id);
                }, database);
            }
            case "connect" -> devices.connect(args.get("host").getAsString(), args.get("port").getAsInt());
            case "files" -> {
                var chooser = new FileChooser();
                chooser.setTitle("选择要发送的文件（可多选）");
                addFiles(chooser.showOpenMultipleDialog(stage));
                yield done(null);
            }
            case "folder", "directory", "subDirectory" -> {
                var chooser = new DirectoryChooser();
                chooser.setTitle(switch (action) {
                    case "folder" -> "选择要发送的文件夹";
                    case "subDirectory" -> "选择订阅同步的本地保存目录";
                    default -> "选择默认下载保存目录";
                });
                var file = chooser.showDialog(stage);
                if (file != null && action.equals("folder")) addFiles(List.of(file));
                yield done(file == null ? null : file.toString());
            }
            case "commitDrop" -> {
                String targetMode = args.has("mode") ? args.get("mode").getAsString() : "quick";
                List<File> dropped = pendingDrop;
                pendingDrop = List.of();
                if (dropped.isEmpty()) yield done(0);
                if ("publish".equals(targetMode)) {
                    var futures = dropped.stream()
                            .map(f -> shares.publish(f.toPath()).toCompletableFuture())
                            .toList();
                    yield CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                            .thenApply(v -> dropped.size());
                }
                addFiles(dropped);
                yield done(dropped.size());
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
            case "openStagedFile" -> {
                Path target = files.get(UUID.fromString(id));
                if (target == null || !Files.isRegularFile(target)) {
                    throw new IllegalStateException("该项不是可打开的文件或已被移除");
                }
                yield openFileExternal(target);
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
                String q = args.get("query").getAsString();
                int off = args.get("offset").getAsInt();
                String kind = args.has("kind") && !args.get("kind").isJsonNull() ? args.get("kind").getAsString() : "ALL";
                String direction = args.has("direction") && !args.get("direction").isJsonNull() ? args.get("direction").getAsString() : "ALL";
                yield CompletableFuture.supplyAsync(() -> {
                    var items = searchHistoryFiltered(q, kind, direction, off);
                    return Map.entry(items, items.stream().map(this::historyRow).toList());
                }, database)
                        .thenApplyAsync(result -> {
                            if (version == historyVersion) history = result.getKey();
                            return result.getValue();
                        }, Platform::runLater);
            }
            case "deleteHistory" -> {
                if (id.isBlank()) throw new IllegalArgumentException("无效的历史记录标识");
                yield CompletableFuture.runAsync(() -> {
                    deletedHistoryKeys.add(id);
                    context.store().put(DELETED_HISTORY_NS, id, "1");
                }, database);
            }
            case "copy", "past" -> {
                var item = history.stream().filter(h -> historyKey(h).equals(id)).findFirst().orElseThrow();
                if (action.equals("past")) {
                    if (item.localPath() == null || item.localPath().isBlank()) {
                        throw new IllegalStateException("该记录没有关联的本地文件");
                    }
                    yield openFileExternal(Path.of(item.localPath()));
                }
                var content = new ClipboardContent();
                content.putString(Objects.requireNonNull(item.text()));
                yield done(Clipboard.getSystemClipboard().setContent(content));
            }
            case "copyPlain" -> {
                var content = new ClipboardContent();
                content.putString(args.get("text").getAsString());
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
            case "openTaskDir" -> {
                Path path = resolveTaskPath(id).orElseThrow(() -> new IllegalStateException("未找到该任务的本地路径"));
                yield openDirectory(path);
            }
            case "openTaskFile" -> {
                Path path = resolveTaskPath(id).orElseThrow(() -> new IllegalStateException("未找到该任务的本地文件"));
                if (!Files.isRegularFile(path)) throw new IllegalStateException("文件夹请点击「打开目录」查看");
                yield openFileExternal(path);
            }
            case "openMineDir" -> {
                Path path = resolveMinePath(id).orElseThrow(() -> new IllegalStateException("未找到该共享资源的本地路径"));
                yield openDirectory(path);
            }
            case "openMineFile" -> {
                Path path = resolveMinePath(id).orElseThrow(() -> new IllegalStateException("未找到该共享资源的本地文件"));
                if (!Files.isRegularFile(path)) throw new IllegalStateException("文件夹请点击「打开目录」查看");
                yield openFileExternal(path);
            }
            case "publish", "publishFolder" -> {
                File file;
                if (action.equals("publishFolder")) {
                    var chooser = new DirectoryChooser();
                    chooser.setTitle("选择要发布的共享文件夹");
                    file = chooser.showDialog(stage);
                } else {
                    var chooser = new FileChooser();
                    chooser.setTitle("选择要发布的共享文件");
                    file = chooser.showOpenDialog(stage);
                }
                if (file == null) yield done(null);
                yield shares.publish(file.toPath());
            }
            case "revoke" -> shares.unpublish(UUID.fromString(id));
            case "browse" -> {
                boolean silent = args.has("silent") && args.get("silent").getAsBoolean();
                int version = ++browseVersion;
                Peer target = peer(id);
                owner = target;
                if (!silent) {
                    inspectVersion++;
                    authorized = null;
                    inspectedManifest = null;
                    inspectedOwner = null;
                    remote = List.of();
                }
                yield shares.browse(target).thenApplyAsync(list -> {
                    if (version == browseVersion && owner != null && owner.id().equals(target.id())) {
                        remote = list;
                    }
                    return list;
                }, Platform::runLater);
            }
            case "download", "subscribe", "inspect" -> {
                var resource = remote.stream().filter(r -> r.id().toString().equals(id)).findFirst().orElseThrow();
                var target = owner;
                if (action.equals("download")) yield resources.download(target, resource.id());
                if (action.equals("subscribe")) {
                    Path localDir;
                    boolean autoUpdate;
                    if (args.has("dir") && !args.get("dir").isJsonNull() && !args.get("dir").getAsString().isBlank()) {
                        localDir = Path.of(args.get("dir").getAsString().strip()).normalize();
                        autoUpdate = args.has("auto") ? args.get("auto").getAsBoolean() : devices.settings().autoSyncDefault();
                    } else {
                        var chooser = new DirectoryChooser();
                        chooser.setTitle("选择订阅同步的本地保存目录");
                        File dir = chooser.showDialog(stage);
                        if (dir == null) yield done(null);
                        localDir = dir.toPath();
                        autoUpdate = devices.settings().autoSyncDefault();
                    }
                    yield sync.subscribe(target, resource, localDir, autoUpdate);
                }
                int version = ++inspectVersion;
                authorized = null;
                inspectedManifest = null;
                inspectedOwner = null;
                yield shares.authorize(target, resource.id(), AccessPurpose.DOWNLOAD).thenCompose(source ->
                        transfers.manifest(target, source).thenApplyAsync(manifest -> {
                            if (version != inspectVersion) throw new CancellationException("已切换目录浏览");
                            authorized = source;
                            inspectedManifest = manifest;
                            inspectedOwner = target;
                            var fileList = manifest.entries().stream()
                                    .filter(e -> e.kind() == EntryKind.FILE)
                                    .sorted(Comparator.comparing(Entry::path))
                                    .map(e -> Map.of(
                                            "path", e.path(),
                                            "size", e.size(),
                                            "modifiedAt", e.modifiedAt()))
                                    .toList();
                            long totalBytes = manifest.entries().stream()
                                    .filter(e -> e.kind() == EntryKind.FILE)
                                    .mapToLong(Entry::size)
                                    .sum();
                            return Map.of(
                                    "rootName", manifest.rootName(),
                                    "totalFiles", fileList.size(),
                                    "totalBytes", totalBytes,
                                    "files", fileList);
                        }, Platform::runLater));
            }
            case "downloadSelected" -> {
                if (inspectedOwner == null || authorized == null || inspectedManifest == null) {
                    throw new IllegalStateException("授权信息已失效，请重新点击「下载指定」浏览文件");
                }
                boolean downloadAll = args.has("all") && args.get("all").getAsBoolean();
                if (downloadAll) {
                    yield resources.downloadAuthorized(inspectedOwner, authorized, inspectedManifest, null);
                }
                var arr = args.has("paths") && args.get("paths").isJsonArray() ? args.getAsJsonArray("paths") : null;
                if (arr == null || arr.isEmpty()) {
                    throw new IllegalArgumentException("请先勾选至少一个要下载的文件");
                }
                Set<String> chosen = new LinkedHashSet<>();
                for (var el : arr) {
                    if (el.isJsonPrimitive()) chosen.add(el.getAsString());
                }
                yield resources.downloadAuthorized(inspectedOwner, authorized, inspectedManifest, chosen);
            }
            default -> throw new IllegalArgumentException("未知操作");
        };
    }

    private CompletionStage<?> openDirectory(Path raw) {
        return CompletableFuture.runAsync(() -> {
            Path target = raw.toAbsolutePath().normalize();
            Path dir = Files.isDirectory(target) ? target
                    : (Files.exists(target) ? target.getParent() : null);
            if (dir == null || !Files.isDirectory(dir)) {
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

    private CompletionStage<?> openFileExternal(Path raw) {
        return CompletableFuture.runAsync(() -> {
            Path target = raw.toAbsolutePath().normalize();
            if (!Files.isRegularFile(target)) {
                throw new IllegalStateException("本地文件已不存在或已被移动");
            }
            try {
                if (java.awt.Desktop.isDesktopSupported()) {
                    java.awt.Desktop.getDesktop().open(target.toFile());
                } else {
                    throw new IllegalStateException("当前桌面环境不支持调用系统程序打开");
                }
            } catch (IOException e) {
                throw new UncheckedIOException("无法打开文件：" + e.getMessage(), e);
            }
        }, database);
    }

    @Override public void close() {
        closed = true;
        database.shutdownNow();
        resources.close();
        ApprovalModule.closeAll();
        view.getEngine().load(null);
    }
}
