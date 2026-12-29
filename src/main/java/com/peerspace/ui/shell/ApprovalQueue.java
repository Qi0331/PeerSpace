package com.peerspace.ui.shell;

import com.peerspace.contract.Contracts.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.Duration;

/** Dialogs use show(), never a nested event loop or blocking RPC worker. */
final class ApprovalQueue implements ApprovalService, AutoCloseable {
    private static final Pattern TRAILING_BYTES = Pattern.compile("\\((\\d+)\\s+bytes\\)\\s*$");

    private final ArrayDeque<Ticket> waiting = new ArrayDeque<>();
    private final AtomicInteger count = new AtomicInteger();
    private final Set<CompletableFuture<Boolean>> outstanding = ConcurrentHashMap.newKeySet();
    private final double timeoutMillis;
    private Ticket active;
    private Alert dialog;
    private Timeline countdown;
    private Label queueLabel;
    private volatile boolean closed;

    private static final class Ticket {
        final Approval approval;
        final CompletableFuture<Boolean> result = new CompletableFuture<>();
        final PauseTransition expiry;
        final long createdAtMillis = System.currentTimeMillis();
        Ticket(Approval approval, double timeout) {
            this.approval = approval;
            this.expiry = new PauseTransition(Duration.millis(timeout));
        }
    }

    ApprovalQueue() { this(60_000); }
    ApprovalQueue(double timeoutMillis) { this.timeoutMillis = timeoutMillis; }

    @Override public CompletionStage<Boolean> confirm(Approval approval) {
        if (approval == null || approval.peerId() == null || approval.peerName() == null
                || approval.title() == null || approval.detail() == null || closed)
            return CompletableFuture.completedFuture(false);
        if (count.incrementAndGet() > 64) { count.decrementAndGet(); return CompletableFuture.completedFuture(false); }
        var result = new CompletableFuture<Boolean>();
        outstanding.add(result); result.whenComplete((value, error) -> outstanding.remove(result));
        try { Platform.runLater(() -> {
            if (closed) { count.decrementAndGet(); result.complete(false); return; }
            var ticket = new Ticket(approval, timeoutMillis);
            ticket.result.whenComplete((value, error) -> { count.decrementAndGet(); result.complete(value); });
            ticket.expiry.setOnFinished(event -> finish(ticket, false));
            ticket.expiry.play();
            waiting.addLast(ticket);
            if (active != null) updateQueueBadge();
            next();
        }); } catch (IllegalStateException e) { count.decrementAndGet(); result.complete(false); }
        return result;
    }

    private void next() {
        if (closed || active != null) return;
        active = waiting.pollFirst();
        if (active == null) return;
        Ticket ticket = active;

        String zhTitle = localizeTitle(ticket.approval.title());
        var allow = new ButtonType("允许", ButtonBar.ButtonData.YES);
        var deny = new ButtonType("拒绝", ButtonBar.ButtonData.NO);
        dialog = new Alert(Alert.AlertType.CONFIRMATION, "", allow, deny);
        dialog.setTitle("PeerSpace · " + zhTitle);
        dialog.setHeaderText(localizeHeader(ticket.approval.peerName(), zhTitle));
        dialog.setResizable(true);

        var pane = dialog.getDialogPane();
        pane.setMinWidth(460);
        pane.setPrefWidth(500);
        pane.setContent(buildContent(ticket, zhTitle));

        dialog.setOnHidden(event -> finish(ticket, allow.equals(((Alert) event.getSource()).getResult())));
        dialog.show();
        Alert shown = dialog;
        var window = shown.getDialogPane().getScene().getWindow();
        window.addEventHandler(javafx.stage.WindowEvent.WINDOW_HIDDEN,
                event -> finish(ticket, allow.equals(shown.getResult())));
        if (window instanceof Stage s) {
            s.setAlwaysOnTop(true);
            s.toFront();
            s.requestFocus();
            s.setAlwaysOnTop(false);
        }
    }

    static String localizeTitle(String raw) {
        if (raw == null) return "操作确认";
        String trimmed = raw.trim();
        if ("Accept file transfer?".equalsIgnoreCase(trimmed)) return "接收文件";
        if ("Accept text?".equalsIgnoreCase(trimmed)) return "接收文本";
        return trimmed;
    }

    private static String localizeHeader(String peerName, String zhTitle) {
        if ("接收文件".equals(zhTitle)) return peerName + " 请求向你发送文件";
        if ("接收文本".equals(zhTitle)) return peerName + " 请求向你发送文本";
        return peerName + " 请求「" + zhTitle + "」";
    }

    static String localizeDetail(String raw) {
        if (raw == null) return "";
        Matcher m = TRAILING_BYTES.matcher(raw);
        if (m.find()) {
            try {
                long size = Long.parseLong(m.group(1));
                return raw.substring(0, m.start()) + "（" + formatSize(size) + "）";
            } catch (NumberFormatException ignored) {}
        }
        return raw;
    }

    private VBox buildContent(Ticket ticket, String zhTitle) {
        String detail = localizeDetail(ticket.approval.detail());

        var typeBadge = new Label(zhTitle);
        typeBadge.setStyle("-fx-background-color:#EFF6FF;-fx-text-fill:#1D4ED8;-fx-font-weight:bold;"
                + "-fx-font-size:12px;-fx-padding:3 9 3 9;-fx-background-radius:99;-fx-border-color:#BFDBFE;-fx-border-radius:99;");

        queueLabel = new Label();
        queueLabel.setStyle("-fx-background-color:#FFFBEB;-fx-text-fill:#B45309;-fx-font-size:11.5px;"
                + "-fx-padding:3 8 3 8;-fx-background-radius:99;-fx-border-color:#FDE68A;-fx-border-radius:99;");
        updateQueueBadge();

        var spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        var timerLabel = new Label(remainingText(ticket));
        timerLabel.setStyle("-fx-text-fill:#64748B;-fx-font-size:12px;");

        stopCountdown();
        if (timeoutMillis >= 1000) {
            countdown = new Timeline(new KeyFrame(Duration.seconds(1), e -> {
                if (active == ticket && !ticket.result.isDone()) {
                    timerLabel.setText(remainingText(ticket));
                    long remSec = remainingSeconds(ticket);
                    timerLabel.setStyle(remSec <= 10
                            ? "-fx-text-fill:#BE123C;-fx-font-weight:bold;-fx-font-size:12px;"
                            : "-fx-text-fill:#64748B;-fx-font-size:12px;");
                }
            }));
            countdown.setCycleCount(Timeline.INDEFINITE);
            countdown.play();
        }

        var topRow = new HBox(8, typeBadge, queueLabel, spacer, timerLabel);
        topRow.setAlignment(Pos.CENTER_LEFT);

        var root = new VBox(10, topRow);
        root.setPadding(new Insets(4, 2, 2, 2));

        boolean isLong = detail.length() > 140 || detail.indexOf('\n') >= 0;
        if (isLong) {
            var area = new TextArea(detail);
            area.setEditable(false);
            area.setWrapText(true);
            area.setPrefRowCount(Math.min(10, Math.max(4, detail.split("\\R", -1).length + 1)));
            area.setPrefWidth(460);
            area.setMaxHeight(260);
            area.setStyle("-fx-font-size:13px;-fx-control-inner-background:#F8FAFC;");
            VBox.setVgrow(area, Priority.ALWAYS);

            int byteLen = detail.getBytes(StandardCharsets.UTF_8).length;
            var metaHint = new Label("共 " + detail.length() + " 字（" + formatSize(byteLen) + "）· 可上下滚动查看完整内容");
            metaHint.setStyle("-fx-text-fill:#64748B;-fx-font-size:11.5px;");
            root.getChildren().addAll(area, metaHint);
        } else {
            var body = new Label(detail);
            body.setWrapText(true);
            body.setMaxWidth(460);
            body.setStyle("-fx-font-size:13.5px;-fx-text-fill:#0F172A;-fx-background-color:#F8FAFC;"
                    + "-fx-border-color:#E2E8F0;-fx-border-radius:8;-fx-background-radius:8;-fx-padding:12 14 12 14;");
            root.getChildren().add(body);
        }

        var tip = new Label("关闭此窗口或超时未操作将自动拒绝该请求。");
        tip.setStyle("-fx-text-fill:#64748B;-fx-font-size:11.5px;");
        root.getChildren().add(tip);
        return root;
    }

    private void updateQueueBadge() {
        if (queueLabel == null) return;
        int extra = waiting.size();
        queueLabel.setVisible(extra > 0);
        queueLabel.setManaged(extra > 0);
        if (extra > 0) queueLabel.setText("队列中另有 " + extra + " 条请求");
    }

    private long remainingSeconds(Ticket ticket) {
        long elapsed = System.currentTimeMillis() - ticket.createdAtMillis;
        long remainMs = Math.max(0L, (long) Math.ceil(timeoutMillis) - elapsed);
        return Math.max(0L, (remainMs + 999L) / 1000L);
    }

    private String remainingText(Ticket ticket) {
        if (timeoutMillis < 1000) return "即将自动过期";
        return remainingSeconds(ticket) + " 秒后自动拒绝";
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024L * 1024L) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024L * 1024L) return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
        return String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    private void stopCountdown() {
        if (countdown != null) {
            countdown.stop();
            countdown = null;
        }
    }

    private void finish(Ticket ticket, boolean allowed) {
        if (ticket.result.isDone()) return;
        ticket.expiry.stop();
        waiting.remove(ticket);
        Alert old = null;
        if (active == ticket) {
            stopCountdown();
            queueLabel = null;
            old = dialog;
            dialog = null;
            active = null;
        }
        // Complete before hiding; the underlying window also reports WINDOW_HIDDEN.
        ticket.result.complete(allowed);
        if (old != null) { old.setOnHidden(null); old.close(); }
        next();
    }

    @Override public void close() {
        closed = true;
        outstanding.forEach(result -> result.complete(false));
        Runnable clear = () -> {
            stopCountdown();
            if (active != null) finish(active, false);
            for (var ticket : List.copyOf(waiting)) finish(ticket, false);
        };
        if (Platform.isFxApplicationThread()) clear.run();
        else try { Platform.runLater(clear); } catch (IllegalStateException ignored) { /* Toolkit has already exited. */ }
    }
}
