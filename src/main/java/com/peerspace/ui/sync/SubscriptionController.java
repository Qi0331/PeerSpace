package com.peerspace.ui.sync;

import com.peerspace.contract.Contracts.AppContext;
import com.peerspace.contract.Contracts.Peer;
import com.peerspace.contract.Contracts.SubscriptionView;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;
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

/**
 * 我的订阅页（C，F17–F22 的界面）。
 *
 * <p>只读服务快照并调度服务调用：所有网络与磁盘工作都在 {@code SyncService} 的后台线程完成，
 * 本类不做任何传输、哈希或 SQL。列表每 500 ms 拉一次不可变快照（AGENTS.md 6.3）。
 */
public final class SubscriptionController implements AutoCloseable {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());

    private final AppContext context;
    private Timeline refresh;
    private UUID armedUnsubscribe;

    @FXML private TableView<SubscriptionView> subscriptionTable;
    @FXML private TableColumn<SubscriptionView, String> nameColumn;
    @FXML private TableColumn<SubscriptionView, String> peerColumn;
    @FXML private TableColumn<SubscriptionView, String> rootColumn;
    @FXML private TableColumn<SubscriptionView, String> modeColumn;
    @FXML private TableColumn<SubscriptionView, String> stateColumn;
    @FXML private TableColumn<SubscriptionView, String> lastSyncColumn;
    @FXML private Button checkButton;
    @FXML private Button syncButton;
    @FXML private Button autoButton;
    @FXML private Button unsubscribeButton;
    @FXML private Label feedbackLabel;

    public SubscriptionController(AppContext context) {
        this.context = Objects.requireNonNull(context, "context");
    }

    @FXML
    private void initialize() {
        nameColumn.setCellValueFactory(cell -> value(cell.getValue().name()));
        peerColumn.setCellValueFactory(cell -> value(context.devices().find(cell.getValue().peerId())
                .map(Peer::name).orElse(cell.getValue().peerId().toString())));
        rootColumn.setCellValueFactory(cell -> value(cell.getValue().localRoot().toString()));
        modeColumn.setCellValueFactory(cell -> value(cell.getValue().autoUpdate() ? "自动" : "手动"));
        stateColumn.setCellValueFactory(cell -> value(stateText(cell.getValue())));
        lastSyncColumn.setCellValueFactory(cell -> value(timeText(cell.getValue().lastSyncAt())));
        subscriptionTable.setPlaceholder(emptyState("还没有订阅。到「共享资源」页选择其他设备发布的文件夹进行订阅。"));
        subscriptionTable.getSelectionModel().selectedItemProperty()
                .addListener((ignored, oldValue, newValue) -> {
                    armedUnsubscribe = null;
                    feedbackLabel.setText("");
                    updateButtons(newValue);
                });
        // 空文本时不占位：避免页面上出现一个空的提示框
        feedbackLabel.visibleProperty().bind(feedbackLabel.textProperty().isNotEmpty());
        feedbackLabel.managedProperty().bind(feedbackLabel.visibleProperty());        updateButtons(null);
        refresh = new Timeline(new KeyFrame(Duration.millis(500), event -> refreshList()));
        refresh.setCycleCount(Timeline.INDEFINITE);
        refresh.play();
        refreshList();
    }

    /** MainView 切走页面或关闭窗口时调用，避免 Timeline 与控制器一直存活。 */
    public void dispose() {
        if (refresh != null) {
            refresh.stop();
            refresh = null;
        }
    }

    /** D 的 MainController 通过 AutoCloseable 回收各页面控制器，因此实现的签名与 dispose 一致。 */
    @Override
    public void close() {
        dispose();
    }

    @FXML
    private void check() {
        runOnSelection("已检查最新状态", context.sync()::check);
    }

    @FXML
    private void syncNow() {
        runOnSelection("已开始同步", context.sync()::sync);
    }

    @FXML
    private void toggleAuto() {
        SubscriptionView view = selected();
        if (view == null) {
            feedbackLabel.setText("请先选择一个订阅");
            return;
        }
        boolean enable = !view.autoUpdate();
        feedbackLabel.setText("处理中…");
        context.sync().setAutoUpdate(view.id(), enable).whenComplete((ignored, failure) ->
                Platform.runLater(() -> {
                    feedbackLabel.setText(failure == null
                            ? (enable ? "已改为自动同步" : "已改为手动同步")
                            : "切换失败：" + rootMessage(failure));
                    refreshList();
                }));
    }

    @FXML
    private void unsubscribe() {
        SubscriptionView view = selected();
        if (view == null) {
            feedbackLabel.setText("请先选择一个订阅");
            return;
        }
        if (!view.id().equals(armedUnsubscribe)) {
            armedUnsubscribe = view.id();
            feedbackLabel.setText("再次点击「取消订阅」确认：只停止后续同步，已下载的文件会保留。");
            return;
        }
        armedUnsubscribe = null;
        feedbackLabel.setText("处理中…");
        context.sync().unsubscribe(view.id()).whenComplete((ignored, failure) ->
                Platform.runLater(() -> {
                    feedbackLabel.setText(failure == null ? "已取消订阅，本地文件保留" : "取消失败：" + rootMessage(failure));
                    refreshList();
                }));
    }

    private void runOnSelection(String done, Function<UUID, CompletionStage<Void>> action) {
        SubscriptionView view = selected();
        if (view == null) {
            feedbackLabel.setText("请先选择一个订阅");
            return;
        }
        feedbackLabel.setText("处理中…");
        action.apply(view.id()).whenComplete((ignored, failure) ->
                Platform.runLater(() -> {
                    feedbackLabel.setText(failure == null ? done : "失败：" + rootMessage(failure));
                    refreshList();
                }));
    }

    private void refreshList() {
        SubscriptionView previous = selected();
        UUID selectedId = previous == null ? null : previous.id();
        List<SubscriptionView> snapshot = context.sync().subscriptions();
        subscriptionTable.getItems().setAll(snapshot);
        if (selectedId != null) {
            for (SubscriptionView view : snapshot) {
                if (selectedId.equals(view.id())) {
                    subscriptionTable.getSelectionModel().select(view);
                    break;
                }
            }
        }
        updateButtons(selected());
    }

    private void updateButtons(SubscriptionView view) {
        boolean none = view == null;
        checkButton.setDisable(none);
        syncButton.setDisable(none);
        autoButton.setDisable(none);
        unsubscribeButton.setDisable(none);
        autoButton.setText(view != null && view.autoUpdate() ? "改为手动" : "改为自动");
    }

    private SubscriptionView selected() {
        return subscriptionTable.getSelectionModel().getSelectedItem();
    }

    private static String stateText(SubscriptionView view) {
        String base = view.state() == null ? "" : view.state().name();
        String message = view.message();
        if (message == null || message.isBlank()) {
            return base;
        }
        String shortMessage = message.length() > 40 ? message.substring(0, 40) + "…" : message;
        return base + "（" + shortMessage + "）";
    }

    private static String timeText(long epochMillis) {
        return epochMillis <= 0 ? "从未同步" : TIME.format(Instant.ofEpochMilli(epochMillis));
    }

    /** 空状态提示交给 TableView 的 placeholder，避免和自带的“表中无内容”叠在一起。 */
    private static Label emptyState(String text) {
        Label label = new Label(text);
        label.setWrapText(true);
        label.getStyleClass().add("empty-state");
        return label;
    }
    private static ReadOnlyStringWrapper value(String text) {
        return new ReadOnlyStringWrapper(text == null ? "" : text);
    }

    private static String rootMessage(Throwable failure) {
        Throwable cause = failure instanceof CompletionException && failure.getCause() != null
                ? failure.getCause() : failure;
        String message = cause.getMessage();
        return message == null || message.isBlank() ? cause.getClass().getSimpleName() : message;
    }
}
