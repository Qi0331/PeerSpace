package com.peerspace.ui.shell;

import com.peerspace.contract.Contracts.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.control.*;
import javafx.util.Duration;

/** Dialogs use show(), never a nested event loop or blocking RPC worker. */
final class ApprovalQueue implements ApprovalService, AutoCloseable {
    private final ArrayDeque<Ticket> waiting = new ArrayDeque<>();
    private final AtomicInteger count = new AtomicInteger();
    private final Set<CompletableFuture<Boolean>> outstanding = ConcurrentHashMap.newKeySet();
    private final double timeoutMillis;
    private Ticket active;
    private Alert dialog;
    private volatile boolean closed;
    private static final class Ticket {
        final Approval approval;
        final CompletableFuture<Boolean> result = new CompletableFuture<>();
        final PauseTransition expiry;
        Ticket(Approval approval, double timeout) { this.approval = approval; this.expiry = new PauseTransition(Duration.millis(timeout)); }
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
            ticket.expiry.play(); waiting.addLast(ticket); next();
        }); } catch (IllegalStateException e) { count.decrementAndGet(); result.complete(false); }
        return result;
    }
    private void next() {
        if (closed || active != null) return;
        active = waiting.pollFirst();
        if (active == null) return;
        Ticket ticket = active;
        var allow = new ButtonType("允许", ButtonBar.ButtonData.YES);
        var deny = new ButtonType("拒绝", ButtonBar.ButtonData.NO);
        dialog = new Alert(Alert.AlertType.CONFIRMATION, ticket.approval.detail(), allow, deny);
        dialog.setTitle("PeerSpace · " + ticket.approval.title());
        dialog.setHeaderText(ticket.approval.peerName() + " 请求确认");
        dialog.setOnHidden(event -> finish(ticket, allow.equals(((Alert)event.getSource()).getResult())));
        dialog.show();
        Alert shown = dialog;
        shown.getDialogPane().getScene().getWindow().addEventHandler(javafx.stage.WindowEvent.WINDOW_HIDDEN,
                event -> finish(ticket, allow.equals(shown.getResult())));
    }
    private void finish(Ticket ticket, boolean allowed) {
        if (ticket.result.isDone()) return;
        ticket.expiry.stop(); waiting.remove(ticket);
        Alert old = null;
        if (active == ticket) { old = dialog; dialog = null; active = null; }
        // Complete before hiding; the underlying window also reports WINDOW_HIDDEN.
        ticket.result.complete(allowed);
        if (old != null) { old.setOnHidden(null); old.close(); }
        next();
    }
    @Override public void close() {
        closed = true;
        outstanding.forEach(result -> result.complete(false));
        Runnable clear = () -> {
            if (active != null) finish(active, false);
            for (var ticket : List.copyOf(waiting)) finish(ticket, false);
        };
        if (Platform.isFxApplicationThread()) clear.run();
        else try { Platform.runLater(clear); } catch (IllegalStateException ignored) { /* Toolkit has already exited. */ }
    }
}
