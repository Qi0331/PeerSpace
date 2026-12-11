package com.peerspace.ui.transfer;

import com.peerspace.contract.Contracts.AppContext;
import com.peerspace.contract.Contracts.Control;
import com.peerspace.contract.Contracts.TransferState;
import com.peerspace.contract.Contracts.TransferView;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.util.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionException;

/** Transfer page. Services do all network and file work on background threads. */
public final class TransferController {
    private final AppContext context;
    private Timeline refresh;
    @FXML private TableView<TransferView> transferTable;
    @FXML private TableColumn<TransferView, String> nameColumn;
    @FXML private TableColumn<TransferView, String> peerColumn;
    @FXML private TableColumn<TransferView, String> directionColumn;
    @FXML private TableColumn<TransferView, String> stateColumn;
    @FXML private TableColumn<TransferView, String> progressColumn;
    @FXML private TableColumn<TransferView, String> speedColumn;
    @FXML private Button pauseButton;
    @FXML private Button resumeButton;
    @FXML private Button cancelButton;
    @FXML private Label detailLabel;
    @FXML private Label feedbackLabel;

    public TransferController(AppContext context) {
        this.context = java.util.Objects.requireNonNull(context);
    }

    @FXML private void initialize() {
        nameColumn.setCellValueFactory(v -> value(v.getValue().name()));
        peerColumn.setCellValueFactory(v -> value(context.devices().find(v.getValue().peerId())
            .map(peer -> peer.name()).orElse(v.getValue().peerId().toString())));
        directionColumn.setCellValueFactory(v -> value(v.getValue().direction().name()));
        stateColumn.setCellValueFactory(v -> value(v.getValue().state().name()));
        progressColumn.setCellValueFactory(v -> value(progress(v.getValue())));
        speedColumn.setCellValueFactory(v -> value(bytes(v.getValue().bytesPerSecond()) + "/s"));
        transferTable.getSelectionModel().selectedItemProperty()
            .addListener((ignored, oldValue, newValue) -> updateSelection(newValue));
        updateSelection(null);
        refresh = new Timeline(new KeyFrame(Duration.millis(500), event -> refresh()));
        refresh.setCycleCount(Timeline.INDEFINITE);
        refresh.play();
        refresh();
    }

    private static ReadOnlyStringWrapper value(String value) {
        return new ReadOnlyStringWrapper(value == null ? "" : value);
    }

    private void refresh() {
        UUID selected = transferTable.getSelectionModel().getSelectedItem() == null
            ? null : transferTable.getSelectionModel().getSelectedItem().id();
        List<TransferView> snapshot = context.transfers().transfers();
        transferTable.getItems().setAll(snapshot);
        if (selected != null) {
            for (TransferView view : snapshot) {
                if (selected.equals(view.id())) {
                    transferTable.getSelectionModel().select(view);
                    return;
                }
            }
        }
        updateSelection(null);
    }

    private void updateSelection(TransferView view) {
        boolean active = view != null;
        TransferState state = active ? view.state() : null;
        pauseButton.setDisable(!active || state != TransferState.QUEUED && state != TransferState.RUNNING);
        resumeButton.setDisable(!active || state != TransferState.PAUSED && state != TransferState.INTERRUPTED);
        cancelButton.setDisable(!active || com.peerspace.contract.ContractRules.terminal(state));
        detailLabel.setText(active
            ? view.name() + "  ·  " + bytes(view.doneBytes()) + " / " + bytes(view.totalBytes())
                + "  ·  网络 " + bytes(view.networkBytes())
                + (view.message() == null || view.message().isBlank() ? "" : "  ·  " + view.message())
            : "选择任务查看详情");
    }

    @FXML private void pause() { command(Control.PAUSE); }
    @FXML private void resume() { command(Control.RESUME); }
    @FXML private void cancel() { command(Control.CANCEL); }

    private void command(Control control) {
        TransferView selected = transferTable.getSelectionModel().getSelectedItem();
        if (selected == null) return;
        feedbackLabel.setText("正在处理…");
        context.transfers().control(selected.id(), control).whenComplete((ignored, error) ->
            Platform.runLater(() -> {
                feedbackLabel.setText(error == null ? "操作已完成" : cause(error).getMessage());
                refresh();
            }));
    }

    private static Throwable cause(Throwable error) {
        while (error instanceof CompletionException && error.getCause() != null) error = error.getCause();
        return error;
    }

    private static String progress(TransferView view) {
        if (view.totalBytes() == 0)
            return view.state() == TransferState.COMPLETED ? "100%" : "0%";
        double fraction = Math.max(0, Math.min(1, (double) view.doneBytes() / view.totalBytes()));
        return String.format(java.util.Locale.ROOT, "%.1f%%", fraction * 100);
    }

    private static String bytes(long count) {
        if (count < 1024) return count + " B";
        double value = count;
        String[] units = {"B", "KiB", "MiB", "GiB", "TiB"};
        int index = 0;
        while (value >= 1024 && index < units.length - 1) { value /= 1024; index++; }
        return String.format(java.util.Locale.ROOT, "%.1f %s", value, units[index]);
    }

    /** The shell may call this when permanently disposing the page. */
    public void dispose() {
        if (refresh != null) refresh.stop();
    }
}
