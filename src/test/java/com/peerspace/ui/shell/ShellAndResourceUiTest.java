package com.peerspace.ui.shell;

import static com.peerspace.contract.Contracts.*;
import static com.peerspace.resource.TestFixtures.*;
import static org.junit.jupiter.api.Assertions.*;
import com.peerspace.resource.TestFixtures.Node;
import com.peerspace.ui.resource.PreviewPane;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.PixelFormat;
import javafx.scene.layout.StackPane;
import javafx.stage.*;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class ShellAndResourceUiTest {
    @TempDir Path temp;
    @BeforeAll static void toolkit() throws Exception {
        var ready = new CompletableFuture<Void>();
        Platform.startup(() -> { Platform.setImplicitExit(false); ready.complete(null); });
        ready.get(15, TimeUnit.SECONDS);
    }
    static <T> T fx(Callable<T> call) throws Exception {
        var result = new CompletableFuture<T>();
        Platform.runLater(() -> { try { result.complete(call.call()); } catch (Throwable e) { result.completeExceptionally(e); } });
        return result.get(10, TimeUnit.SECONDS);
    }
    @FunctionalInterface interface Condition { boolean test() throws Exception; }
    static void until(Condition condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < end) { if (condition.test()) return; Thread.sleep(20); }
        fail("UI condition timed out");
    }
    @AfterEach void cleanup() throws Exception {
        fx(() -> { ApprovalModule.closeAll(); for (var window : List.copyOf(Window.getWindows())) window.hide(); return null; });
    }
    static PreviewData text(String content) {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        return new PreviewData(new PreviewMeta("示例.java", "java", bytes.length, 0, PreviewKind.TEXT_UTF8, false), bytes);
    }
    static PreviewService previews() { return new PreviewService() {
        public CompletionStage<PreviewData> local(Path file) { return CompletableFuture.completedFuture(text("本地预览")); }
        public CompletionStage<PreviewData> remote(Peer peer, SourceRef source, String path) { return CompletableFuture.completedFuture(text("class 示例 { /* 中文 */ }")); }
        public void close() {}
    }; }
    AppContext context(Node node) { return new AppContext(node.devices, node.transfers, node.shares, sync(), previews(), node.store); }
    @SuppressWarnings("unchecked") static <T> T control(Stage stage, String id) { return (T)stage.getScene().lookup("#" + id); }

    @Test void realFxmlLoadsWithInjectedContextAndSixNavigationButtons() throws Exception {
        try (var node = new Node(temp)) {
            node.shares.start(); AppContext context = context(node);
            Stage stage = fx(() -> { var window = new Stage(); MainView.show(window, context); return window; });
            fx(() -> {
                assertTrue(stage.isShowing()); assertEquals(1000, stage.getMinWidth()); assertEquals(650, stage.getMinHeight());
                for (String id : List.of("quick", "resource", "sync", "transfer", "history", "settings")) assertNotNull(control(stage, id));
                assertNotNull(control(stage, "nearby"));
                for (String id : List.of("quick", "sync", "transfer", "history", "settings")) {
                    ((Button)control(stage, id)).fire();
                    // A page that is not merged yet renders an .empty-state error label. Once all
                    // pages are present the real page must load instead; neither state may throw.
                    assertTrue(stage.getScene().getRoot().lookupAll(".empty-state").stream()
                            .noneMatch(n -> n instanceof Label label && label.getText().contains("暂时无法打开")),
                            "page failed to load: " + id);
                }
                ((Button)control(stage, "resource")).fire(); assertNotNull(control(stage, "nearby"));
                stage.getScene().getRoot().applyCss(); stage.getScene().getRoot().layout();
                return null;
            });
            // Save the actual rendered JavaFX scene, without adding a javafx-swing dependency.
            fx(() -> {
                var image = stage.getScene().getRoot().snapshot(null, null); int width = (int)image.getWidth(), height = (int)image.getHeight();
                int[] pixels = new int[width * height]; image.getPixelReader().getPixels(0, 0, width, height, PixelFormat.getIntArgbInstance(), pixels, 0, width);
                var output = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB); output.setRGB(0, 0, width, height, pixels, 0, width);
                try { assertTrue(ImageIO.write(output, "png", Path.of("target", "d-resource-ui.png").toFile())); } finally { output.flush(); }
                return null;
            });
        }
    }
    @Test void resourceBrowseAndRemotePreviewUseAsynchronousInterfaces() throws Exception {
        try (var node = new Node(temp)) {
            node.shares.start(); Path file = Files.writeString(temp.resolve("示例.java"), "class Test {}");
            var info = await(node.shares.publish(file)); node.transfers.remoteManifest = await(node.transfers.scan(info.id(), file));
            Stage stage = fx(() -> { var window = new Stage(); MainView.show(window, context(node)); return window; });
            fx(() -> { ((ComboBox<Peer>)control(stage, "devices")).setValue(PEER); ((Button)control(stage, "browse")).fire(); return null; });
            until(() -> fx(() -> ((TableView<?>)control(stage, "nearby")).getItems().size() == 1));
            fx(() -> { ((TableView<?>)control(stage, "nearby")).getSelectionModel().selectFirst(); ((Button)control(stage, "preview")).fire(); return null; });
            until(() -> !node.answers.isEmpty()); node.answers.remove().complete(true);
            until(() -> fx(() -> stage.getScene().getRoot().lookupAll(".code-preview").stream().anyMatch(n -> ((TextArea)n).getText().contains("中文"))));
            fx(() -> {
                var area = (TextArea)stage.getScene().getRoot().lookup(".code-preview"); assertFalse(area.isEditable()); assertFalse(area.isWrapText());
                assertTrue(stage.getScene().getRoot().lookupAll(".label").stream().anyMatch(n -> ((Label)n).getText().contains("来源：测试设备")));
                return null;
            });
        }
    }
    @Test void dialogsAreQueuedAndClosingMeansReject() throws Exception {
        var queue = fx(ApprovalQueue::new);
        try {
            var approval = new Approval(PEER.id(), PEER.name(), "访问", "确认资源访问，不含凭据");
            var first = queue.confirm(approval); var second = queue.confirm(approval);
            until(() -> fx(() -> dialog() != null));
            fx(() -> { var pane = dialog(); assertNotNull(pane);
                var allow = pane.getButtonTypes().stream().filter(b -> b.getText().equals("允许")).findFirst().orElseThrow();
                ((Button)pane.lookupButton(allow)).fire(); return null; });
            assertTrue(await(first));
            until(() -> fx(() -> dialog() != null));
            fx(() -> { dialog().getScene().getWindow().hide(); return null; });
            assertFalse(await(second));
        } finally { fx(() -> { queue.close(); return null; }); }
    }
    static DialogPane dialog() {
        return Window.getWindows().stream().filter(Window::isShowing).map(w -> w.getScene().getRoot())
                .filter(DialogPane.class::isInstance).map(DialogPane.class::cast).findFirst().orElse(null);
    }
    @Test void approvalLongTextUsesScrollableAreaAndShowsQueueCount() throws Exception {
        var queue = fx(ApprovalQueue::new);
        try {
            String bigText = "第1行测试内容\n".repeat(40);
            var first = queue.confirm(new Approval(PEER.id(), PEER.name(), "接收文本", bigText));
            var second = queue.confirm(new Approval(PEER.id(), PEER.name(), "接收文本", "第二条"));
            until(() -> fx(() -> dialog() != null));
            fx(() -> {
                var pane = dialog();
                assertNotNull(pane);
                var area = (TextArea) pane.lookup(".text-area");
                assertNotNull(area, "长文本审批应使用可滚动 TextArea 避免撑爆窗口");
                assertFalse(area.isEditable());
                assertTrue(area.getText().contains("第1行测试内容"));
                assertTrue(pane.lookupAll(".label").stream()
                        .anyMatch(n -> n instanceof Label l && l.getText().contains("另有 1 条请求")));
                var allow = pane.getButtonTypes().stream().filter(b -> b.getText().equals("允许")).findFirst().orElseThrow();
                ((Button) pane.lookupButton(allow)).fire();
                return null;
            });
            assertTrue(await(first));
            until(() -> fx(() -> dialog() != null));
            fx(() -> {
                var pane = dialog();
                var deny = pane.getButtonTypes().stream().filter(b -> b.getText().equals("拒绝")).findFirst().orElseThrow();
                ((Button) pane.lookupButton(deny)).fire();
                return null;
            });
            assertFalse(await(second));
        } finally { fx(() -> { queue.close(); return null; }); }
    }
    @Test void approvalLocalizesEnglishTransferTitleAndBytes() {
        assertEquals("接收文件", ApprovalQueue.localizeTitle("Accept file transfer?"));
        assertTrue(ApprovalQueue.localizeDetail("作业.docx (13932 bytes)").contains("13.6 KB"));
        assertFalse(ApprovalQueue.localizeDetail("作业.docx (13932 bytes)").contains("bytes"));
    }
    @Test void approvalTimeoutAndShutdownRejectAllPendingWork() throws Exception {
        var queue = fx(() -> new ApprovalQueue(250));
        try {
            var approval = new Approval(PEER.id(), PEER.name(), "访问", "超时测试");
            assertFalse(await(queue.confirm(approval)));
            var active = queue.confirm(approval); var waiting = queue.confirm(approval);
            fx(() -> { queue.close(); return null; });
            assertFalse(await(active)); assertFalse(await(waiting)); assertFalse(await(queue.confirm(approval)));
        } finally { fx(() -> { queue.close(); return null; }); }
    }
    @Test void previewPaneDropsStaleSelectionsAndKeepsOnlyLatestQueuedRequest() throws Exception {
        var first = new CompletableFuture<PreviewData>(); var last = new CompletableFuture<PreviewData>(); var calls = new AtomicInteger();
        PreviewPane pane = fx(() -> {
            var p = new PreviewPane(); var stage = new Stage(); stage.setScene(new Scene(new StackPane(p), 500, 400)); stage.show();
            p.show("旧文件", () -> { calls.incrementAndGet(); return first; });
            p.show("中间文件", () -> { calls.incrementAndGet(); return CompletableFuture.completedFuture(text("不应显示")); });
            p.show("最新文件", () -> { calls.incrementAndGet(); return last; }); return p;
        });
        assertEquals(1, calls.get()); first.complete(text("旧内容")); until(() -> calls.get() == 2); last.complete(text("最新内容"));
        until(() -> fx(() -> pane.lookupAll(".text-area").stream().anyMatch(n -> ((TextArea)n).getText().equals("最新内容"))));
        fx(() -> { assertFalse(pane.lookupAll(".text-area").stream().anyMatch(n -> ((TextArea)n).getText().equals("旧内容"))); pane.close(); return null; });
    }
    @Test void applicationFactoriesRequireFxThread() {
        assertThrows(IllegalStateException.class, ApprovalModule::create);
        assertThrows(IllegalStateException.class, () -> MainView.show(null, null));
    }
    @Test void anotherDeviceJoiningDoesNotClearCurrentResourceSelection() throws Exception {
        try (var node = new Node(temp)) {
            node.shares.start(); var info = await(node.shares.publish(Files.writeString(temp.resolve("data.txt"), "data")));
            Stage stage = fx(() -> { var window = new Stage(); MainView.show(window, context(node)); return window; });
            fx(() -> { ((ComboBox<Peer>)control(stage, "devices")).setValue(PEER); ((Button)control(stage, "browse")).fire(); return null; });
            until(() -> fx(() -> ((TableView<?>)control(stage, "nearby")).getItems().size() == 1));
            fx(() -> { ((TableView<?>)control(stage, "nearby")).getSelectionModel().selectFirst(); return null; });
            node.devices.online = List.of(PEER, new Peer(UUID.randomUUID(), "新设备", "127.0.0.2", 45455));
            until(() -> fx(() -> ((ComboBox<?>)control(stage, "devices")).getItems().size() == 2));
            fx(() -> {
                assertEquals(PEER, ((ComboBox<?>)control(stage, "devices")).getValue());
                assertEquals(info, ((TableView<?>)control(stage, "nearby")).getSelectionModel().getSelectedItem());
                assertFalse(((Button)control(stage, "download")).isDisabled()); return null;
            });
        }
    }
    @Test void lateRemoteApprovalCannotReplaceNewlyChosenLocalPreview() throws Exception {
        var manifestReply = new CompletableFuture<Manifest>(); var requested = new AtomicInteger();
        var transfer = new com.peerspace.resource.TestFixtures.Transfers() {
            @Override public CompletionStage<Manifest> manifest(Peer peer, SourceRef source) {
                requested.incrementAndGet(); return manifestReply;
            }
        };
        try (var node = new Node(temp, new com.peerspace.resource.TestFixtures.Store(), transfer)) {
            node.shares.start(); Path local = Files.writeString(temp.resolve("本地.txt"), "local");
            var resource = await(node.shares.publish(local)); node.transfers.remoteManifest = await(node.transfers.scan(resource.id(), local));
            var view = fx(() -> {
                var loader = MainView.loader("/fxml/resource/resource.fxml", context(node));
                javafx.scene.Parent root = loader.load(); var stage = new Stage(); stage.setScene(new Scene(root, 1000, 650)); stage.show();
                return new Object[]{stage, loader.getController()};
            });
            Stage stage = (Stage)view[0];
            fx(() -> {
                ((ComboBox<Peer>)control(stage, "devices")).setValue(PEER);
                ((TableView<ResourceInfo>)control(stage, "nearby")).getItems().setAll(resource);
                ((TableView<?>)control(stage, "nearby")).getSelectionModel().selectFirst();
                ((Button)control(stage, "preview")).fire(); return null;
            });
            until(() -> !node.answers.isEmpty());
            fx(() -> {
                // Simulate the file already chosen by FileChooser, without automating a native picker.
                var chosen = view[1].getClass().getDeclaredMethod("showLocalPreview", Path.class); chosen.setAccessible(true); chosen.invoke(view[1], local); return null;
            });
            until(() -> fx(() -> stage.getScene().getRoot().lookupAll(".code-preview").stream().anyMatch(n -> ((TextArea)n).getText().equals("本地预览"))));
            node.answers.remove().complete(true);
            until(() -> requested.get() == 1);
            manifestReply.complete(node.transfers.remoteManifest);
            fx(() -> null); fx(() -> null); // Drain authorization and already-completed preview callbacks.
            fx(() -> { assertEquals("本地预览", ((TextArea)stage.getScene().getRoot().lookup(".code-preview")).getText());
                ((AutoCloseable)view[1]).close(); return null; });
        }
    }
}
