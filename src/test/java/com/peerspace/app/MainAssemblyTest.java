package com.peerspace.app;

import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/** Real assembly smoke: SQLite, data-directory lock, all four factories, MainView and shutdown. */
class MainAssemblyTest {
    @TempDir Path temp;

    @BeforeAll static void startup() throws Exception {
        var ready = new CompletableFuture<Void>();
        Platform.startup(() -> { Platform.setImplicitExit(false); ready.complete(null); });
        ready.get(15, TimeUnit.SECONDS);
    }
    @AfterAll static void shutdown() { Platform.exit(); }

    private static <T> T onFx(Callable<T> call) throws Exception {
        var result = new CompletableFuture<T>();
        Platform.runLater(() -> { try { result.complete(call.call()); } catch (Throwable e) { result.completeExceptionally(e); } });
        return result.get(20, TimeUnit.SECONDS);
    }
    private static int port() throws Exception { try (var socket = new ServerSocket(0)) { return socket.getLocalPort(); } }
    private static void awaitMainWindow(Stage stage) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (System.nanoTime() < deadline) {
            if (onFx(() -> stage.getTitle().contains("局域网文件共享") && stage.isShowing())) return;
            Thread.sleep(50L);
        }
        fail("主窗口未在 30 秒内显示，当前标题: " + onFx(stage::getTitle));
    }

    @Test void startsRealModulesShowsSixPagesAndReleasesResources() throws Exception {
        Path data = temp.resolve("data");
        int tcp = port();
        Stage stage = onFx(Stage::new);
        Main main = new Main();
        onFx(() -> { main.start(stage, new String[]{"--data-dir=" + data, "--tcp-port=" + tcp, "--no-discovery"}); return null; });

        awaitMainWindow(stage);
        onFx(() -> {
            assertEquals(1000, stage.getMinWidth());
            assertEquals(650, stage.getMinHeight());
            stage.setWidth(stage.getMinWidth());
            stage.setHeight(stage.getMinHeight());
            var root = stage.getScene().getRoot();
            var content = (javafx.scene.layout.StackPane) root.lookup("#content");
            for (String id : java.util.List.of("quick", "resource", "sync", "transfer", "history", "settings")) {
                assertNotNull(stage.getScene().getRoot().lookup("#" + id), "缺少导航按钮 " + id);
                ((javafx.scene.control.Button) root.lookup("#" + id)).fire();
                root.applyCss();
                root.layout();
                assertEquals(1, content.getChildren().size());
                var page = content.getChildren().getFirst();
                assertTrue(page.getStyleClass().contains("page"), id);
                assertNotNull(page.lookup(".primary-button"), id);
                assertNotNull(page.lookup(".status-message"), id);
                assertTrue(page.getBoundsInParent().getWidth() <= content.getWidth() + 1, id);
                assertTrue(page.getBoundsInParent().getHeight() <= content.getHeight() + 1, id);
            }
            assertNotNull(stage.getScene().getRoot().lookup("#content"));
            return null;
        });
        assertTrue(Files.isRegularFile(data.resolve("peerspace.db")), "真实 SQLite 数据库必须创建");

        onFx(() -> { stage.close(); return null; });
        main.stop();
        main.stop(); // repeated close must be safe

        // The TCP port and the data-directory lock must be released.
        try (var socket = new ServerSocket()) {
            socket.setReuseAddress(true);
            socket.bind(new java.net.InetSocketAddress(tcp));
        }
        try (var reopened = DataDirectory.open(data)) {
            assertNotNull(reopened.path());
        }
    }

    @Test void restartsAgainstTheSameDatabase() throws Exception {
        Path data = temp.resolve("restart-data");
        int first = port();
        Stage stage = onFx(Stage::new);
        Main main = new Main();
        onFx(() -> { main.start(stage, new String[]{"--data-dir=" + data, "--tcp-port=" + first, "--no-discovery"}); return null; });
        awaitMainWindow(stage);
        onFx(() -> { stage.close(); return null; });
        main.stop();

        int second = port();
        Stage stage2 = onFx(Stage::new);
        Main restarted = new Main();
        onFx(() -> { restarted.start(stage2, new String[]{"--data-dir=" + data, "--tcp-port=" + second, "--no-discovery"}); return null; });
        awaitMainWindow(stage2);
        onFx(() -> {
            assertNotNull(stage2.getScene().getRoot().lookup("#quick"));
            stage2.close();
            return null;
        });
        restarted.stop();
        assertTrue(Files.size(data.resolve("peerspace.db")) > 0);
    }
}
