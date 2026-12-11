package com.peerspace.ui.quick;

import com.peerspace.contract.Contracts.*;
import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.scene.input.TransferMode;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.util.Duration;

/** Quick send delegates each peer/source pair to the transfer service. */
public final class QuickController {
    private final AppContext context;
    @FXML private ListView<Peer> peers;
    @FXML private ListView<Path> sources;
    @FXML private TextField host;
    @FXML private TextField port;
    @FXML private TextArea text;
    @FXML private Label feedback;
    private final Set<String> submitting = ConcurrentHashMap.newKeySet();
    private Timeline refresh;

    public QuickController(AppContext context) { this.context = Objects.requireNonNull(context); }
    @FXML private void initialize() {
        peers.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        peers.setPlaceholder(new Label("暂无在线设备"));
        peers.setCellFactory(list -> new ListCell<>() {
            @Override protected void updateItem(Peer item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.name() + " · 在线 · " + item.host() + ":" + item.port());
            }
        });
        port.setText(Integer.toString(com.peerspace.contract.Contracts.TCP_PORT));
        refresh = new Timeline(new KeyFrame(Duration.seconds(1), e -> refreshPeers()));
        refresh.setCycleCount(Timeline.INDEFINITE);
        peers.sceneProperty().addListener((obs, oldScene, newScene) -> {
            if (newScene == null) refresh.stop(); else { refreshPeers(); refresh.play(); }
        });
        sources.setOnDragOver(e -> { if (e.getDragboard().hasFiles()) e.acceptTransferModes(TransferMode.COPY); e.consume(); });
        sources.setOnDragDropped(e -> {
            boolean accepted = e.getDragboard().hasFiles();
            if (accepted) addFiles(e.getDragboard().getFiles());
            e.setDropCompleted(accepted); e.consume();
        });
    }
    private void refreshPeers() {
        var selected = peers.getSelectionModel().getSelectedItems().stream().map(Peer::id).toList();
        peers.setItems(FXCollections.observableArrayList(context.devices().peers()));
        for (int i = 0; i < peers.getItems().size(); i++) if (selected.contains(peers.getItems().get(i).id())) peers.getSelectionModel().select(i);
    }
    @FXML private void connect() {
        String address = host.getText().strip(); int number;
        try { number = Integer.parseInt(port.getText().strip()); if (number < 1 || number > 65535) throw new NumberFormatException(); }
        catch (NumberFormatException e) { feedback.setText("端口必须为 1–65535"); return; }
        feedback.setText("正在连接…");
        try {
            // The service already runs this work off the FX thread; wrapping it again would only
            // consume a second thread from the common pool (A-07).
            context.devices().connect(address, number).whenComplete((peer, error) ->
                    update(error == null ? "已连接 " + peer.name() : "连接失败：" + message(error)));
        } catch (RuntimeException e) { update("连接失败：" + message(e)); }
    }
    @FXML private void chooseFiles() {
        List<File> files = new FileChooser().showOpenMultipleDialog(sources.getScene().getWindow());
        if (files != null) addFiles(files);
    }
    @FXML private void chooseDirectory() {
        File file = new DirectoryChooser().showDialog(sources.getScene().getWindow());
        if (file != null) addFiles(List.of(file));
    }
    private void addFiles(List<File> files) {
        for (File file : files) if (!sources.getItems().contains(file.toPath())) sources.getItems().add(file.toPath());
    }
    @FXML private void removeSource() {
        Path selected = sources.getSelectionModel().getSelectedItem();
        if (selected != null) sources.getItems().remove(selected);
    }
    @FXML private void sendFiles() {
        List<Peer> selected = List.copyOf(peers.getSelectionModel().getSelectedItems());
        List<Path> paths = List.copyOf(sources.getItems());
        if (selected.isEmpty() || paths.isEmpty()) { feedback.setText("请选择设备和文件或文件夹"); return; }
        feedback.setText("正在提交任务…");
        for (Peer peer : selected) for (Path path : paths) submitSend(peer, path);
    }
    private void submitSend(Peer peer, Path path) {
        String key = peer.id() + "|" + path.toAbsolutePath().normalize();
        // A repeated click while the same pair is still being submitted must not create a second
        // task; files and the network work stay off the FX thread (A-07).
        if (!submitting.add(key)) { update(peer.name() + "：" + path.getFileName() + " 正在提交，请稍候"); return; }
        CompletionStage<UUID> stage;
        try { stage = context.transfers().send(peer, path); }
        catch (RuntimeException e) { submitting.remove(key); update(peer.name() + "：提交失败：" + message(e)); return; }
        stage.whenComplete((id, error) -> {
            submitting.remove(key);
            if (error != null) { update(peer.name() + "：提交失败：" + message(error)); return; }
            update(peer.name() + "：已提交任务 " + id + "，等待传输");
            try {
                // await already returns a CompletionStage; never block a pool thread on it.
                context.transfers().await(id).whenComplete((view, failure) -> update(failure == null
                        ? peer.name() + "：" + view.state() : peer.name() + "：状态查询失败：" + message(failure)));
            } catch (RuntimeException e) { update(peer.name() + "：状态查询失败：" + message(e)); }
        });
    }
    @FXML private void sendText() {
        List<Peer> selected = List.copyOf(peers.getSelectionModel().getSelectedItems()); String value = text.getText();
        if (selected.isEmpty() || value.isEmpty()) { feedback.setText("请选择设备并输入文本"); return; }
        for (Peer peer : selected) {
            try {
                context.devices().sendText(peer, value).whenComplete((accepted, error) -> update(error == null
                        ? peer.name() + (accepted ? "：已接收" : "：已拒绝或超时")
                        : peer.name() + "：发送失败：" + message(error)));
            } catch (RuntimeException e) { update(peer.name() + "：发送失败：" + message(e)); }
        }
    }
    private void update(String value) { Platform.runLater(() -> {
        // A page removed from the scene may still receive late callbacks; do not resurrect it.
        if (feedback == null || feedback.getScene() == null) return;
        String prior = feedback.getText();
        if (prior.length() > 3000) prior = prior.substring(prior.length() - 3000);
        feedback.setText(prior + "\n" + value);
    }); }
    private static String message(Throwable error) { while (error.getCause() != null) error = error.getCause(); return Objects.toString(error.getMessage(), error.getClass().getSimpleName()); }
}
