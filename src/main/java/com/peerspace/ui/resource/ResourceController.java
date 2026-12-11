package com.peerspace.ui.resource;

import static com.peerspace.contract.Contracts.*;
import java.io.File;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import javafx.animation.*;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;
import javafx.stage.*;
import javafx.util.Duration;

public final class ResourceController implements AutoCloseable {
    private final AppContext context;
    private final ResourceActions actions;
    @FXML private ComboBox<Peer> devices;
    @FXML private TableView<ResourceInfo> mine, nearby;
    @FXML private TableColumn<ResourceInfo, String> mineName, mineSize, remoteName, remoteSize;
    @FXML private ListView<Entry> files;
    @FXML private Label status, deviceStatus;
    @FXML private VBox previewHost;
    @FXML private Button revoke, download, preview, subscribe, browse;
    private final PreviewPane previewPane = new PreviewPane();
    private Timeline snapshots;
    private long selection, previewSelection;
    private boolean closed, browsing, refreshingDevices;
    public ResourceController(AppContext context) { this.context = Objects.requireNonNull(context); this.actions = new ResourceActions(context); }
    @FXML private void initialize() {
        nameColumn(mineName); nameColumn(remoteName);
        mineSize.setCellValueFactory(v -> new ReadOnlyStringWrapper(PreviewPane.size(v.getValue().size())));
        remoteSize.setCellValueFactory(v -> new ReadOnlyStringWrapper(PreviewPane.size(v.getValue().size())));
        mine.setPlaceholder(new Label("尚未发布资源")); nearby.setPlaceholder(new Label("选择在线设备，点击浏览"));
        devices.setCellFactory(v -> peerCell()); devices.setButtonCell(peerCell());
        devices.valueProperty().addListener((o, old, value) -> {
            if (!refreshingDevices) resetRemoteSelection();
        });
        mine.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> updateButtons());
        nearby.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
            selection++; previewSelection++; activePeer = null; activeSource = null;
            files.getItems().clear(); previewPane.clear(); updateButtons();
        });
        files.setPlaceholder(new Label("批准访问后可选择文件预览"));
        files.setCellFactory(v -> new ListCell<>() {
            @Override protected void updateItem(Entry entry, boolean empty) { super.updateItem(entry, empty);
                setText(empty || entry == null ? null : (entry.kind() == EntryKind.DIRECTORY ? "[文件夹] " : "") + entry.path()); }
        });
        previewHost.getChildren().add(previewPane); VBox.setVgrow(previewPane, javafx.scene.layout.Priority.ALWAYS);
        snapshots = new Timeline(new KeyFrame(Duration.millis(500), e -> refreshSnapshots()));
        snapshots.setCycleCount(Timeline.INDEFINITE); snapshots.play(); refreshSnapshots();
        status.setText("发布后仅资源信息对局域网可见，内容访问仍需你确认。");
    }
    private void nameColumn(TableColumn<ResourceInfo, String> column) {
        column.setCellValueFactory(v -> new ReadOnlyStringWrapper((v.getValue().directory() ? "[文件夹] " : "") + v.getValue().name()));
    }
    private ListCell<Peer> peerCell() { return new ListCell<>() {
        @Override protected void updateItem(Peer peer, boolean empty) { super.updateItem(peer, empty); setText(empty || peer == null ? null : peer.name() + " · " + peer.host()); }
    }; }
    private void refreshSnapshots() {
        if (closed) return;
        try {
            var published = context.shares().localResources();
            if (!mine.getItems().equals(published)) {
                var selected = mine.getSelectionModel().getSelectedItem(); mine.getItems().setAll(published);
                if (selected != null) published.stream().filter(i -> i.id().equals(selected.id())).findFirst().ifPresent(mine.getSelectionModel()::select);
            }
            var peers = context.devices().peers();
            if (!devices.getItems().equals(peers)) {
                var selected = devices.getValue();
                Peer replacement = selected == null ? null : peers.stream().filter(p -> p.id().equals(selected.id())).findFirst().orElse(null);
                refreshingDevices = true;
                try { devices.getItems().setAll(peers); devices.setValue(replacement); }
                finally { refreshingDevices = false; }
                if (selected != null && replacement == null) {
                    resetRemoteSelection(); status.setText("所选设备已离线，重新上线后可再次浏览");
                } else if (replacement != null && activePeer != null && activePeer.id().equals(replacement.id())) {
                    activePeer = replacement;
                }
            }
            deviceStatus.setText(peers.isEmpty() ? "暂无在线设备，可在快速互传中手动连接" : peers.size() + " 台设备在线");
            updateButtons();
        } catch (RuntimeException error) { status.setText("读取资源状态失败：" + PreviewPane.message(error)); }
    }
    private void resetRemoteSelection() {
        selection++; previewSelection++; activePeer = null; activeSource = null;
        nearby.getItems().clear(); files.getItems().clear(); previewPane.clear(); browsing = false; updateButtons();
    }
    private void updateButtons() {
        revoke.setDisable(mine.getSelectionModel().getSelectedItem() == null);
        var selected = nearby.getSelectionModel().getSelectedItem();
        boolean absent = devices.getValue() == null || selected == null;
        download.setDisable(absent); preview.setDisable(absent); subscribe.setDisable(absent || !selected.directory());
        browse.setDisable(devices.getValue() == null || browsing);
    }
    private Window window() { return previewHost.getScene().getWindow(); }
    private void publish(Path path) {
        var confirmation = new Alert(Alert.AlertType.CONFIRMATION,
                "发布「" + path.getFileName() + "」后，名称、类型、大小和修改时间对局域网内设备可见。\n文件内容仍须你批准后才能访问。", ButtonType.OK, ButtonType.CANCEL);
        confirmation.initOwner(window()); confirmation.setHeaderText("确认发布资源");
        confirmation.setOnHidden(e -> { if (confirmation.getResult() == ButtonType.OK && !closed) {
            status.setText("正在扫描并发布资源…"); observe(context.shares().publish(path), info -> { status.setText("已发布：" + info.name() + " · " + PreviewPane.size(info.size())); refreshSnapshots(); });
        }}); confirmation.show();
    }
    @FXML private void publishFile() { var chooser = new FileChooser(); chooser.setTitle("选择要共享的文件"); File file = chooser.showOpenDialog(window()); if (file != null) publish(file.toPath()); }
    @FXML private void publishFolder() { var chooser = new DirectoryChooser(); chooser.setTitle("选择要共享的文件夹"); File file = chooser.showDialog(window()); if (file != null) publish(file.toPath()); }
    @FXML private void unpublish() {
        var selected = mine.getSelectionModel().getSelectedItem(); if (selected == null) return;
        var alert = new Alert(Alert.AlertType.CONFIRMATION, "取消发布「" + selected.name() + "」将撤销全部持续访问权限；已下载副本会保留。", ButtonType.OK, ButtonType.CANCEL);
        alert.initOwner(window()); alert.setHeaderText("取消发布");
        alert.setOnHidden(e -> { if (alert.getResult() == ButtonType.OK && !closed) observe(context.shares().unpublish(selected.id()), v -> { status.setText("已取消发布，旧授权已撤销"); refreshSnapshots(); }); }); alert.show();
    }
    @FXML private void browse() {
        Peer peer = devices.getValue(); if (peer == null) return;
        nearby.getItems().clear(); files.getItems().clear(); previewPane.clear();
        previewSelection++;
        long version = ++selection; browsing = true; updateButtons(); status.setText("正在读取「" + peer.name() + "」的共享资源…");
        context.shares().browse(peer).whenComplete((resources, error) -> Platform.runLater(() -> {
            if (closed || version != selection) return;
            browsing = false;
            if (error != null) { nearby.getItems().clear(); status.setText("浏览失败：" + PreviewPane.message(error)); }
            else { nearby.getItems().setAll(resources); status.setText(resources.isEmpty() ? "该设备尚未发布资源" : "已找到 " + resources.size() + " 项共享资源"); }
            updateButtons();
        }));
    }
    @FXML private void download() {
        Peer peer = devices.getValue(); ResourceInfo resource = nearby.getSelectionModel().getSelectedItem(); if (peer == null || resource == null) return;
        status.setText("等待「" + peer.name() + "」批准下载…");
        observe(actions.download(peer, resource.id()), id -> status.setText("下载已加入传输中心，任务：" + id));
    }
    @FXML private void previewRemote() {
        Peer peer = devices.getValue(); ResourceInfo resource = nearby.getSelectionModel().getSelectedItem(); if (peer == null || resource == null) return;
        long version = ++previewSelection; status.setText("等待发布者批准预览…");
        context.shares().authorize(peer, resource.id(), AccessPurpose.PREVIEW)
            .thenCompose(source -> context.transfers().manifest(peer, source).thenApply(manifest -> new Authorized(source, manifest)))
            .whenComplete((authorized, error) -> Platform.runLater(() -> {
                if (closed || version != previewSelection) return;
                if (error != null) { status.setText("预览授权失败：" + PreviewPane.message(error)); return; }
                files.getSelectionModel().clearSelection();
                files.getSelectionModel().selectedItemProperty().removeListener(fileSelection);
                activePeer = peer; activeSource = authorized.source();
                files.getItems().setAll(authorized.manifest().entries());
                files.getSelectionModel().selectedItemProperty().addListener(fileSelection);
                status.setText("已获批准，选择清单中的文件预览");
                files.getItems().stream().filter(e -> e.kind() == EntryKind.FILE).findFirst().ifPresent(files.getSelectionModel()::select);
            }));
    }
    private record Authorized(SourceRef source, Manifest manifest) {}
    private Peer activePeer;
    private SourceRef activeSource;
    private final javafx.beans.value.ChangeListener<Entry> fileSelection = this::fileSelected;
    private void fileSelected(javafx.beans.value.ObservableValue<? extends Entry> observable, Entry before, Entry entry) {
        if (entry != null && entry.kind() == EntryKind.FILE && activeSource != null) {
            Peer peer = activePeer; SourceRef source = activeSource;
            previewPane.show(peer.name(), () -> context.preview().remote(peer, source, entry.path()));
        }
    }
    @FXML private void previewLocal() {
        var chooser = new FileChooser(); chooser.setTitle("选择本地文件预览"); var file = chooser.showOpenDialog(window());
        if (file != null) showLocalPreview(file.toPath());
    }
    private void showLocalPreview(Path file) {
        previewSelection++;
        previewPane.show("本机", () -> context.preview().local(file));
    }
    @FXML private void subscribe() {
        Peer peer = devices.getValue(); ResourceInfo resource = nearby.getSelectionModel().getSelectedItem(); if (peer == null || resource == null || !resource.directory()) return;
        var chooser = new DirectoryChooser(); chooser.setTitle("选择此订阅专用的本地文件夹"); var directory = chooser.showDialog(window()); if (directory == null) return;
        status.setText("等待发布者批准订阅…");
        observe(context.sync().subscribe(peer, resource, directory.toPath(), context.devices().settings().autoSyncDefault()), id -> status.setText("订阅已建立，请在我的订阅中查看同步状态"));
    }
    private <T> void observe(CompletionStage<T> stage, Consumer<T> success) {
        stage.whenComplete((value, error) -> Platform.runLater(() -> {
            if (closed) return;
            if (error != null) status.setText("操作失败：" + PreviewPane.message(error)); else success.accept(value);
        }));
    }
    @Override public void close() { closed = true; selection++; if (snapshots != null) snapshots.stop(); actions.close(); previewPane.close(); activeSource = null; }
}
