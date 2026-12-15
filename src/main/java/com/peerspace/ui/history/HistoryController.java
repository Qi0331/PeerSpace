package com.peerspace.ui.history;

import com.peerspace.contract.Contracts.AppContext;
import com.peerspace.contract.Contracts.Direction;
import com.peerspace.contract.Contracts.HistoryItem;
import com.peerspace.contract.Contracts.HistoryKind;
import com.peerspace.contract.Contracts.PreviewData;
import com.peerspace.contract.Contracts.PreviewKind;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;

/**
 * 历史记录页（C，F26/F27）。
 *
 * <p>文件/文本/同步三类记录都来自本机 SQLite 的 {@code history} 表，通过 {@code StateStore.searchHistory}
 * 查询；搜索在后台线程执行，不阻塞 JavaFX 线程。预览复用 D 的 {@code PreviewService.local}，
 * 不直接读取图片解码逻辑（AGENTS.md 6.3）。
 */
public final class HistoryController implements AutoCloseable {

    private static final int PAGE_SIZE = 50;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
            .withZone(ZoneId.systemDefault());

    private final AppContext context;
    private final ExecutorService queries = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "peerspace-history-query");
        thread.setDaemon(true);
        return thread;
    });

    private int offset;

    @FXML private TextField searchField;
    @FXML private TableView<HistoryItem> historyTable;
    @FXML private TableColumn<HistoryItem, String> timeColumn;
    @FXML private TableColumn<HistoryItem, String> kindColumn;
    @FXML private TableColumn<HistoryItem, String> directionColumn;
    @FXML private TableColumn<HistoryItem, String> peerColumn;
    @FXML private TableColumn<HistoryItem, String> titleColumn;
    @FXML private TableColumn<HistoryItem, String> stateColumn;
    @FXML private TableColumn<HistoryItem, String> totalColumn;
    @FXML private TableColumn<HistoryItem, String> networkColumn;
    @FXML private TableColumn<HistoryItem, String> pathColumn;
    @FXML private Button previousButton;
    @FXML private Button nextButton;
    @FXML private Button copyButton;
    @FXML private Button previewButton;
    @FXML private Label pageLabel;
    @FXML private Label feedbackLabel;
    @FXML private TextArea previewArea;

    public HistoryController(AppContext context) {
        this.context = Objects.requireNonNull(context, "context");
    }

    @FXML
    private void initialize() {
        timeColumn.setCellValueFactory(cell -> value(TIME.format(Instant.ofEpochMilli(cell.getValue().time()))));
        kindColumn.setCellValueFactory(cell -> value(kindText(cell.getValue().kind())));
        directionColumn.setCellValueFactory(cell -> value(cell.getValue().direction() == Direction.SEND ? "发送" : "接收"));
        peerColumn.setCellValueFactory(cell -> value(cell.getValue().peerName()));
        titleColumn.setCellValueFactory(cell -> value(cell.getValue().title()));
        stateColumn.setCellValueFactory(cell -> value(cell.getValue().state()));
        totalColumn.setCellValueFactory(cell -> value(bytes(cell.getValue().totalBytes())));
        networkColumn.setCellValueFactory(cell -> value(bytes(cell.getValue().networkBytes())));
        pathColumn.setCellValueFactory(cell -> value(cell.getValue().localPath() == null ? "" : cell.getValue().localPath()));
        historyTable.setPlaceholder(emptyState("还没有历史记录，或没有匹配的结果。"));
        historyTable.getSelectionModel().selectedItemProperty().addListener((ignored, oldValue, newValue) -> {
            copyButton.setDisable(newValue == null || newValue.text() == null);
            previewButton.setDisable(newValue == null || newValue.localPath() == null);
            feedbackLabel.setText("");
        });
        // 空文本时不占位：避免页面上出现一个空的提示框
        feedbackLabel.visibleProperty().bind(feedbackLabel.textProperty().isNotEmpty());
        feedbackLabel.managedProperty().bind(feedbackLabel.visibleProperty());        copyButton.setDisable(true);
        previewButton.setDisable(true);
        search();
    }

    /** MainView 切走页面或关闭窗口时调用，释放查询线程。 */
    public void dispose() {
        queries.shutdownNow();
    }

    /** D 的 MainController 通过 AutoCloseable 回收各页面控制器。 */
    @Override
    public void close() {
        dispose();
    }

    @FXML
    private void search() {
        offset = 0;
        load();
    }

    @FXML
    private void nextPage() {
        offset += PAGE_SIZE;
        load();
    }

    @FXML
    private void previousPage() {
        offset = Math.max(0, offset - PAGE_SIZE);
        load();
    }

    @FXML
    private void copyText() {
        HistoryItem item = selected();
        if (item == null || item.text() == null) {
            feedbackLabel.setText("该记录没有可复制的文本");
            return;
        }
        ClipboardContent content = new ClipboardContent();
        content.putString(item.text());
        Clipboard.getSystemClipboard().setContent(content);
        feedbackLabel.setText("文本已复制到剪贴板");
    }

    @FXML
    private void preview() {
        HistoryItem item = selected();
        if (item == null || item.localPath() == null) {
            feedbackLabel.setText("请选择一条带本地文件的记录");
            return;
        }
        Path file = Path.of(item.localPath());
        feedbackLabel.setText("正在读取预览：" + item.title());
        previewArea.setText("");
        queries.submit(() -> {
            if (!Files.isRegularFile(file)) {
                Platform.runLater(() -> feedbackLabel.setText("本地文件已不存在：" + file));
                return;
            }
            context.preview().local(file).whenComplete((data, failure) -> Platform.runLater(() -> {
                if (failure != null) {
                    feedbackLabel.setText("预览失败：" + rootMessage(failure));
                    return;
                }
                previewArea.setText(describe(data));
                feedbackLabel.setText("");
            }));
        });
    }

    private void load() {
        String query = searchField.getText() == null ? "" : searchField.getText().trim();
        int requestedOffset = offset;
        queries.submit(() -> {
            List<HistoryItem> items;
            try {
                items = context.store().searchHistory(query, PAGE_SIZE, requestedOffset);
            } catch (RuntimeException failure) {
                Platform.runLater(() -> feedbackLabel.setText("查询失败：" + rootMessage(failure)));
                return;
            }
            Platform.runLater(() -> apply(items, requestedOffset));
        });
    }

    private void apply(List<HistoryItem> items, int requestedOffset) {
        historyTable.getItems().setAll(items);
        pageLabel.setText("第 " + (requestedOffset / PAGE_SIZE + 1) + " 页 · 本页 " + items.size() + " 条");
        previousButton.setDisable(requestedOffset == 0);
        nextButton.setDisable(items.size() < PAGE_SIZE);
    }

    private HistoryItem selected() {
        return historyTable.getSelectionModel().getSelectedItem();
    }

    private static String describe(PreviewData data) {
        if (data == null || data.meta() == null) {
            return "没有可显示的预览信息";
        }
        var meta = data.meta();
        StringBuilder text = new StringBuilder()
                .append("名称：").append(meta.name()).append('\n')
                .append("类型：").append(meta.type()).append('\n')
                .append("大小：").append(bytes(meta.size())).append('\n')
                .append("修改时间：").append(TIME.format(Instant.ofEpochMilli(meta.modifiedAt()))).append('\n')
                .append("预览类型：").append(meta.kind().name());
        if (meta.truncated()) {
            text.append("（内容已截断）");
        }
        if (meta.kind() == PreviewKind.TEXT_UTF8 && data.bytes() != null) {
            text.append("\n\n").append(new String(data.bytes(), StandardCharsets.UTF_8));
        } else if (meta.kind() == PreviewKind.IMAGE_PNG) {
            text.append("\n\n（图片缩略图请在资源页查看，这里只显示文件信息）");
        }
        return text.toString();
    }

    private static String kindText(HistoryKind kind) {
        return switch (kind) {
            case FILE -> "文件";
            case TEXT -> "文本";
            case SYNC -> "同步";
        };
    }

    private static String bytes(long value) {
        if (value < 1024) {
            return value + " B";
        }
        double kib = value / 1024.0;
        if (kib < 1024) {
            return String.format(Locale.ROOT, "%.1f KiB", kib);
        }
        double mib = kib / 1024.0;
        if (mib < 1024) {
            return String.format(Locale.ROOT, "%.1f MiB", mib);
        }
        return String.format(Locale.ROOT, "%.2f GiB", mib / 1024.0);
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
