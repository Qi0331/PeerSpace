package com.peerspace.ui.quick;

import com.peerspace.contract.Contracts.*;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.control.ListView;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class PageLoadTest {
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
        DeviceService devices = new DeviceService() {
            public UUID localId() { return UUID.randomUUID(); }
            public List<Peer> peers() { return List.of(first, second); }
            public Optional<Peer> find(UUID id) { return Optional.empty(); }
            public CompletionStage<Peer> connect(String host, int port) { return CompletableFuture.failedFuture(new IllegalStateException()); }
            public CompletionStage<Boolean> sendText(Peer peer, String text) { return CompletableFuture.completedFuture(false); }
            public Settings settings() { return new Settings("test", Path.of(System.getProperty("java.io.tmpdir")), 2, false); }
            public CompletionStage<Void> updateSettings(Settings s) { savedSettings.set(s); saved.countDown(); return CompletableFuture.completedFuture(null); }
        };
        AppContext context = new AppContext(devices, transfers, null, null, null, null);
        CountDownLatch done = new CountDownLatch(1);
        CompletableFuture<Void> result = new CompletableFuture<>();
        Platform.startup(() -> {
            try {
                for (String resource : List.of("/fxml/quick/quick.fxml", "/fxml/settings/settings.fxml")) {
                    FXMLLoader loader = new FXMLLoader(getClass().getResource(resource));
                    loader.setControllerFactory(type -> {
                        try { return type.getConstructor(AppContext.class).newInstance(context); }
                        catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
                    });
                    Parent root = loader.load();
                    assertNotNull(root); assertNotNull(loader.getController());
                    if (resource.contains("quick")) {
                        Object controller = loader.getController();
                        var peersField = controller.getClass().getDeclaredField("peers"); peersField.setAccessible(true);
                        @SuppressWarnings("unchecked") var peers = (ListView<Peer>) peersField.get(controller);
                        peers.getItems().setAll(first, second); peers.getSelectionModel().selectAll();
                        var sourcesField = controller.getClass().getDeclaredField("sources"); sourcesField.setAccessible(true);
                        @SuppressWarnings("unchecked") var sources = (ListView<Path>) sourcesField.get(controller);
                        sources.getItems().setAll(Path.of("one"), Path.of("two"));
                        var send = controller.getClass().getDeclaredMethod("sendFiles"); send.setAccessible(true); send.invoke(controller);
                    } else {
                        Object controller = loader.getController();
                        var name = controller.getClass().getDeclaredField("nameField"); name.setAccessible(true);
                        ((javafx.scene.control.TextField) name.get(controller)).setText("已修改");
                        var save = controller.getClass().getDeclaredMethod("save"); save.setAccessible(true); save.invoke(controller);
                    }
                }
                result.complete(null);
            } catch (Throwable e) { result.completeExceptionally(e); }
            finally { done.countDown(); }
        });
        assertTrue(done.await(15, TimeUnit.SECONDS), "JavaFX startup timed out");
        result.get(1, TimeUnit.SECONDS);
        assertTrue(sends.await(10, TimeUnit.SECONDS), "Each peer/path pair must be submitted");
        assertTrue(saved.await(10, TimeUnit.SECONDS));
        assertEquals("已修改", savedSettings.get().deviceName());
        Platform.exit();
    }
}
