package com.peerspace.ui.quick;

import com.peerspace.contract.Contracts.*;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class PageLoadTest {
    @TempDir Path temp;

    @BeforeAll static void startup() throws Exception {
        CountDownLatch ready = new CountDownLatch(1);
        Platform.startup(ready::countDown);
        assertTrue(ready.await(15, TimeUnit.SECONDS), "JavaFX startup timed out");
    }
    @AfterAll static void shutdown() { Platform.exit(); }

    private static <T> T onFx(Callable<T> call) throws Exception {
        CompletableFuture<T> result = new CompletableFuture<>();
        Platform.runLater(() -> { try { result.complete(call.call()); } catch (Throwable e) { result.completeExceptionally(e); } });
        return result.get(15, TimeUnit.SECONDS);
    }
    private static FXMLLoader load(String resource, AppContext context) {
        FXMLLoader loader = new FXMLLoader(PageLoadTest.class.getResource(resource));
        loader.setControllerFactory(type -> {
            try { return type.getConstructor(AppContext.class).newInstance(context); }
            catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        });
        return loader;
    }

    @Test void bothPagesLoadWithInjectedContext() throws Exception {
        Peer first = new Peer(UUID.randomUUID(), "first", "127.0.0.1", 1234);
        Peer second = new Peer(UUID.randomUUID(), "second", "127.0.0.1", 1235);
        CountDownLatch sends = new CountDownLatch(4);
        CountDownLatch saved = new CountDownLatch(1);
        AtomicReference<Settings> savedSettings = new AtomicReference<>();
        TransferService transfers = (TransferService) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{TransferService.class}, (proxy, method, args) -> {
            if (method.getName().equals("send")) {
                sends.countDown();
                if (args[0].equals(first) && args[1].equals(Path.of("one"))) return CompletableFuture.failedFuture(new IllegalStateException("failed"));
                return CompletableFuture.completedFuture(UUID.randomUUID());
            }
            if (method.getName().equals("await")) return new CompletableFuture<TransferView>();
            throw new UnsupportedOperationException(method.getName());
        });
        DeviceService devices = devices(savedSettings, saved);
        AppContext context = new AppContext(devices, transfers, null, null, null, null);

        onFx(() -> {
            FXMLLoader quick = load("/fxml/quick/quick.fxml", context);
            Parent quickRoot = quick.load();
            assertNotNull(quickRoot); assertNotNull(quick.getController());
            Object controller = quick.getController();
            var peersField = controller.getClass().getDeclaredField("peers"); peersField.setAccessible(true);
            @SuppressWarnings("unchecked") var peers = (ListView<Peer>) peersField.get(controller);
            peers.getItems().setAll(first, second); peers.getSelectionModel().selectAll();
            var sourcesField = controller.getClass().getDeclaredField("sources"); sourcesField.setAccessible(true);
            @SuppressWarnings("unchecked") var sources = (ListView<Path>) sourcesField.get(controller);
            sources.getItems().setAll(Path.of("one"), Path.of("two"));
            var send = controller.getClass().getDeclaredMethod("sendFiles"); send.setAccessible(true); send.invoke(controller);

            FXMLLoader settings = load("/fxml/settings/settings.fxml", context);
            Parent settingsRoot = settings.load();
            assertNotNull(settingsRoot); assertNotNull(settings.getController());
            Object settingsController = settings.getController();
            var name = settingsController.getClass().getDeclaredField("nameField"); name.setAccessible(true);
            ((TextField) name.get(settingsController)).setText("已修改");
            var save = settingsController.getClass().getDeclaredMethod("save"); save.setAccessible(true); save.invoke(settingsController);
            return null;
        });
        assertTrue(sends.await(10, TimeUnit.SECONDS), "Each peer/path pair must be submitted");
        assertTrue(saved.await(10, TimeUnit.SECONDS));
        assertEquals("已修改", savedSettings.get().deviceName());
    }

    /** A-06: the page must allow a missing but creatable directory; the service creates it. */
    @Test void settingsPageAcceptsMissingDownloadDirectory() throws Exception {
        AtomicReference<Settings> savedSettings = new AtomicReference<>();
        CountDownLatch saved = new CountDownLatch(1);
        AppContext context = new AppContext(devices(savedSettings, saved), null, null, null, null, null);
        Path missing = temp.resolve("新的下载目录");
        assertFalse(java.nio.file.Files.exists(missing));

        onFx(() -> {
            FXMLLoader loader = load("/fxml/settings/settings.fxml", context);
            loader.load();
            Object controller = loader.getController();
            var directory = controller.getClass().getDeclaredField("directoryField"); directory.setAccessible(true);
            ((TextField) directory.get(controller)).setText(missing.toString());
            var save = controller.getClass().getDeclaredMethod("save"); save.setAccessible(true); save.invoke(controller);
            return null;
        });
        assertTrue(saved.await(10, TimeUnit.SECONDS), "a missing absolute directory must be submitted to the service");
        assertEquals(missing.toAbsolutePath().normalize(), savedSettings.get().downloadDir());
    }

    /** A-07: a second click while the same pair is still being submitted must not create a task. */
    @Test void repeatedSendWhileSubmittingDoesNotDuplicateTasks() throws Exception {
        Peer first = new Peer(UUID.randomUUID(), "first", "127.0.0.1", 1234);
        AtomicInteger calls = new AtomicInteger();
        List<CompletableFuture<UUID>> pending = new CopyOnWriteArrayList<>();
        TransferService transfers = (TransferService) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{TransferService.class}, (proxy, method, args) -> {
            if (method.getName().equals("send")) {
                calls.incrementAndGet();
                var future = new CompletableFuture<UUID>();
                pending.add(future);
                return future;
            }
            if (method.getName().equals("await")) return new CompletableFuture<TransferView>();
            throw new UnsupportedOperationException(method.getName());
        });
        AppContext context = new AppContext(new MinimalDevices(List.of(first)), transfers, null, null, null, null);

        onFx(() -> {
            FXMLLoader quick = load("/fxml/quick/quick.fxml", context);
            quick.load();
            Object controller = quick.getController();
            var peersField = controller.getClass().getDeclaredField("peers"); peersField.setAccessible(true);
            @SuppressWarnings("unchecked") var peers = (ListView<Peer>) peersField.get(controller);
            peers.getItems().setAll(first); peers.getSelectionModel().selectAll();
            var sourcesField = controller.getClass().getDeclaredField("sources"); sourcesField.setAccessible(true);
            @SuppressWarnings("unchecked") var sources = (ListView<Path>) sourcesField.get(controller);
            sources.getItems().setAll(Path.of("one"), Path.of("two"));
            var send = controller.getClass().getDeclaredMethod("sendFiles"); send.setAccessible(true);
            send.invoke(controller);
            send.invoke(controller); // same pair still in flight
            return null;
        });
        assertEquals(2, calls.get(), "the second click must be merged while the first submission is in flight");
        for (var future : new ArrayList<>(pending)) future.complete(UUID.randomUUID());
    }

    private static DeviceService devices(AtomicReference<Settings> savedSettings, CountDownLatch saved) {
        return new MinimalDevices(List.of(
                new Peer(UUID.randomUUID(), "first", "127.0.0.1", 1234),
                new Peer(UUID.randomUUID(), "second", "127.0.0.1", 1235))) {
            @Override public CompletionStage<Void> updateSettings(Settings s) {
                savedSettings.set(s); saved.countDown(); return CompletableFuture.completedFuture(null);
            }
        };
    }

    private static class MinimalDevices implements DeviceService {
        private final List<Peer> peers;
        MinimalDevices(List<Peer> peers) { this.peers = List.copyOf(peers); }
        public UUID localId() { return UUID.randomUUID(); }
        public List<Peer> peers() { return peers; }
        public Optional<Peer> find(UUID id) { return peers.stream().filter(p -> p.id().equals(id)).findFirst(); }
        public CompletionStage<Peer> connect(String host, int port) { return CompletableFuture.failedFuture(new IllegalStateException()); }
        public CompletionStage<Boolean> sendText(Peer peer, String text) { return CompletableFuture.completedFuture(false); }
        public Settings settings() { return new Settings("test", Path.of(System.getProperty("java.io.tmpdir")), 2, false); }
        public CompletionStage<Void> updateSettings(Settings s) { return CompletableFuture.completedFuture(null); }
    }
}
