package com.peerspace.app;

import com.peerspace.contract.Contracts.*;
import com.peerspace.persistence.PersistenceModule;
import java.util.UUID;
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
        Main main = new Main(com.peerspace.ui.shell.MainView::show);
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
        Main main = new Main(com.peerspace.ui.shell.MainView::show);
        onFx(() -> { main.start(stage, new String[]{"--data-dir=" + data, "--tcp-port=" + first, "--no-discovery"}); return null; });
        awaitMainWindow(stage);
        onFx(() -> { stage.close(); return null; });
        main.stop();

        int second = port();
        Stage stage2 = onFx(Stage::new);
        Main restarted = new Main(com.peerspace.ui.shell.MainView::show);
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

    @Test void htmlDesktopNavigatesAndUsesRealServices() throws Exception {
        Path data = temp.resolve("html");
        Path present = Files.writeString(temp.resolve("present.txt"), "ok");
        try (var store = PersistenceModule.open(data.resolve("peerspace.db"))) {
            for (Path file : java.util.List.of(present, temp.resolve("deleted.txt"))) {
                store.upsertHistory(new HistoryItem(UUID.randomUUID(), HistoryKind.FILE, Direction.RECEIVE,
                        UUID.randomUUID(), "设备", file.getFileName().toString(), "COMPLETED",
                        System.currentTimeMillis(), 2, 2, null, file.toString()));
            }
        }
        int tcp = port();
        Stage stage = onFx(Stage::new);
        Main app = new Main();
        try {
            onFx(() -> {
                app.start(stage, new String[]{"--data-dir=" + data, "--tcp-port=" + tcp, "--no-discovery"});
                return null;
            });
            awaitMainWindow(stage);
            var web = onFx(() -> (javafx.scene.web.WebView) stage.getScene().getRoot());
            var engine = web.getEngine();
            awaitScript(engine, "!!snapshot && !!snapshot.settings.deviceName");
            onFx(() -> {
                assertEquals(1000, stage.getMinWidth());
                assertEquals(650, stage.getMinHeight());
                stage.setWidth(1000);
                stage.setHeight(650);
                return null;
            });
            awaitScript(engine, "innerWidth <= 1000 && innerHeight <= 650");
            onFx(() -> {
                for (var id : java.util.List.of("quick", "transfer", "resource", "sync", "history", "settings")) {
                    engine.executeScript("$('nav-" + id + "').click()");
                    assertEquals(true, engine.executeScript("$('" + id + "').offsetHeight > 0 && $('title').textContent === pages['" + id + "']"));
                    assertEquals(true, engine.executeScript("document.body.scrollWidth <= innerWidth"));
                }
                engine.executeScript("$('name').value='集成测试'; document.querySelector('[data-act=save]').click()");
                return null;
            });
            awaitScript(engine, "$('records').textContent.includes('本地文件已缺失') && "
                    + "$('records').querySelectorAll('[data-act=past]').length === 1 && "
                    + "$('records').querySelector('[data-act=past]').closest('.row').textContent.includes('present.txt')");
            awaitScript(engine, "snapshot.settings.deviceName === '集成测试' && $('number').textContent === '1' "
                    + "&& Array.isArray(snapshot.localHosts) && snapshot.localHosts.length > 0 && snapshot.localPort === " + tcp);
            onFx(() -> {
                engine.executeScript("$('helpBtn').click()");
                assertEquals(false, engine.executeScript("$('shade').hidden"));
                assertEquals(true, engine.executeScript("$('dialogTitle').textContent.includes('使用指南')"));
                assertEquals(false, engine.executeScript("$('dialog').textContent.includes('Esc')"));
                engine.executeScript("closeDialog(); $('nav-quick').click(); document.querySelector('[data-act=connectDialog]').click()");
                assertEquals(true, engine.executeScript("$('dialog').textContent.includes('" + tcp + "')"));
                engine.executeScript("closeDialog(); $('textMode').click()");
                assertEquals(false, engine.executeScript("$('message').hidden"));
                engine.executeScript("selected.add('size-check'); $('message').value='中'.repeat(21846); summary(); $('send').click()");
                return null;
            });
            awaitScript(engine, "$('toast').textContent.includes('64 KiB') && !$('send').disabled");
            onFx(() -> {
                engine.executeScript("selected.delete('size-check'); $('message').value=''; $('fileMode').click(); $('toast').hidden=true");
                return null;
            });
            awaitScript(engine, "!$('fileArea').hidden && $('send').disabled");
        } finally {
            onFx(() -> { stage.close(); return null; });
            app.stop();
        }
        assertTrue(Files.isRegularFile(data.resolve("peerspace.db")));
        try (var socket = new ServerSocket(tcp); var lock = DataDirectory.open(data)) {
            assertNotNull(lock.path());
        }
    }

    private static void awaitScript(javafx.scene.web.WebEngine engine, String condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            if (onFx(() -> Boolean.TRUE.equals(engine.executeScript(condition)))) return;
            Thread.sleep(50);
        }
        fail(condition + " " + onFx(() -> engine.executeScript("document.body.innerText")));
    }
}
