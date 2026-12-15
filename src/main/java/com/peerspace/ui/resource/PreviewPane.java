package com.peerspace.ui.resource;

import com.peerspace.contract.Contracts.*;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.*;
import java.util.function.Supplier;
import javafx.application.Platform;
import javafx.scene.control.*;
import javafx.scene.image.*;
import javafx.scene.layout.*;

/** Shared display component; the PreviewService validates bytes before they reach JavaFX. */
public final class PreviewPane extends VBox implements AutoCloseable {
    private final Label info = new Label("选择文件，查看信息与预览");
    private final StackPane body = new StackPane();
    private long generation;
    private boolean closed;
    private boolean loading;
    private Request next;
    private record Request(long generation, String origin, Supplier<CompletionStage<PreviewData>> action) {}
    public PreviewPane() {
        setSpacing(12); getStyleClass().add("preview-pane"); info.setWrapText(true);
        body.setMinHeight(160); VBox.setVgrow(body, Priority.ALWAYS); getChildren().addAll(info, body);
    }
    public void show(String origin, Supplier<CompletionStage<PreviewData>> action) {
        if (closed) return;
        long version = ++generation; info.setText("正在预览 · " + origin); body.getChildren().setAll(new ProgressIndicator());
        Request request = new Request(version, origin, action);
        // Only the latest selection waits behind the running request; rapid clicks cannot flood decoding.
        if (loading) next = request; else start(request);
    }
    private void start(Request request) {
        loading = true;
        CompletionStage<PreviewData> stage;
        try { stage = request.action().get(); }
        catch (RuntimeException error) { complete(request, null, error); return; }
        stage.whenComplete((data, error) -> Platform.runLater(() -> complete(request, data, error)));
    }
    private void complete(Request request, PreviewData data, Throwable error) {
        loading = false;
        if (closed) return;
        if (request.generation() == generation) {
            if (error != null) { info.setText("预览失败 · " + request.origin()); body.getChildren().setAll(new Label(message(error))); }
            else render(request.origin(), data);
        }
        if (next != null) { Request requestNext = next; next = null; start(requestNext); }
    }
    public void clear() { generation++; next = null; info.setText("选择文件，查看信息与预览"); body.getChildren().clear(); }
    private void render(String origin, PreviewData data) {
        var meta = data.meta();
        String time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").format(Instant.ofEpochMilli(meta.modifiedAt()).atZone(ZoneId.systemDefault()));
        info.setText(meta.name() + "\n" + meta.type() + " · " + size(meta.size()) + "\n修改时间：" + time + "\n来源：" + origin);
        switch (meta.kind()) {
            case TEXT_UTF8 -> {
                var area = new TextArea(new String(data.bytes(), StandardCharsets.UTF_8));
                area.setEditable(false); area.setWrapText(false); area.getStyleClass().add("code-preview");
                var box = new VBox(6); VBox.setVgrow(area, Priority.ALWAYS); box.getChildren().add(area);
                if (meta.truncated()) box.getChildren().add(new Label("仅显示前 64 KiB（在完整字符处截断）"));
                body.getChildren().setAll(box);
            }
            case IMAGE_PNG -> {
                var image = new Image(new ByteArrayInputStream(data.bytes()));
                if (image.isError()) { body.getChildren().setAll(new Label("缩略图无法显示")); return; }
                var view = new ImageView(image); view.setPreserveRatio(true);
                view.fitWidthProperty().bind(body.widthProperty().subtract(12)); view.fitHeightProperty().bind(body.heightProperty().subtract(12));
                body.getChildren().setAll(view);
            }
            case METADATA_ONLY -> body.getChildren().setAll(new Label("此文件仅显示信息\n格式不支持、内容损坏或超过预览限额"));
        }
    }
    static String message(Throwable error) {
        while ((error instanceof CompletionException || error instanceof ExecutionException) && error.getCause() != null) error = error.getCause();
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }
    public static String size(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(java.util.Locale.ROOT, "%.1f KiB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format(java.util.Locale.ROOT, "%.1f MiB", bytes / 1048576.0);
        return String.format(java.util.Locale.ROOT, "%.1f GiB", bytes / 1073741824.0);
    }
    @Override public void close() { closed = true; generation++; next = null; body.getChildren().clear(); }
}
