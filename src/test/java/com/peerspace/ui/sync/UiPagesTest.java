package com.peerspace.ui.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.peerspace.contract.Contracts;
import com.peerspace.contract.Contracts.AccessPurpose;
import com.peerspace.contract.Contracts.AppContext;
import com.peerspace.contract.Contracts.DeviceService;
import com.peerspace.contract.Contracts.HistoryItem;
import com.peerspace.contract.Contracts.Manifest;
import com.peerspace.contract.Contracts.Peer;
import com.peerspace.contract.Contracts.PreviewData;
import com.peerspace.contract.Contracts.PreviewService;
import com.peerspace.contract.Contracts.ResourceInfo;
import com.peerspace.contract.Contracts.Settings;
import com.peerspace.contract.Contracts.ShareService;
import com.peerspace.contract.Contracts.SourceRef;
import com.peerspace.contract.Contracts.StateStore;
import com.peerspace.contract.Contracts.StoredEntry;
import com.peerspace.contract.Contracts.SubscriptionView;
import com.peerspace.contract.Contracts.SyncService;
import com.peerspace.contract.Contracts.TransferService;
import com.peerspace.contract.Contracts.TransferView;
import com.peerspace.ui.history.HistoryController;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.control.Label;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * C 的两个页面用真实 JavaFX 工具包加载（不 mock FXMLLoader）。
 *
 * <p>GUI 需要图形环境，GitHub Actions 的 windows-latest 没有交互桌面，因此本类只在
 * 显式传入 {@code -Dpeerspace.uiTest=true} 时运行；默认 {@code mvn clean test} 会跳过它。
 * 本机执行（JavaFX 原生库缓存需指到可写目录）：
 *
 * <pre>
 * mvnps.cmd test -Dtest=UiPagesTest ^
 *   -DargLine="-Duser.home=D:\deepseekharness\_home -Djava.io.tmpdir=D:\deepseekharness\_tmp -Dpeerspace.uiTest=true"
 * </pre>
 */
@EnabledIfSystemProperty(named = "peerspace.uiTest", matches = "true")
class UiPagesTest {

    private static AppContext context;
    /** JavaFX 工具包是否真的启动成功；无图形环境时为 false，测试降级为跳过而不是失败。 */
    private static boolean toolkitReady;

    @BeforeAll
    static void startToolkit() {
        CountDownLatch ready = new CountDownLatch(1);
        try {
            Platform.startup(ready::countDown);
        } catch (IllegalStateException alreadyRunning) {
            ready.countDown();
        } catch (RuntimeException | Error unavailable) {
            // 无桌面 / 无法解压原生库（例如受限的 CI runner）：跳过 GUI 用例，不让构建变红。
            toolkitReady = false;
            return;
        }
        try {
            toolkitReady = ready.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            toolkitReady = false;
        }
        if (toolkitReady) {
            context = new AppContext(new StubDevices(), new StubTransfers(), new StubShares(), new StubSync(),
                    new StubPreview(), new StubStore());
        }
    }

    @AfterAll
    static void stopToolkit() {
        if (toolkitReady) {
            Platform.exit();
        }
    }

    @Test
    void subscriptionPageLoadsWithInjectedController() throws Exception {
        assumeTrue(toolkitReady, "需要可用的 JavaFX 图形环境（无桌面时跳过，不判定失败）");
        FXMLLoader loader = new FXMLLoader(getClass().getResource("/fxml/sync/subscription.fxml"));
        loader.setControllerFactory(type -> type == SubscriptionController.class
                ? new SubscriptionController(context) : null);
        Parent root = onFx(loader::load);

        assertNotNull(root, "订阅页 FXML 必须能解析出根节点");
        assertInstanceOf(SubscriptionController.class, loader.getController());

        Object table = loader.getNamespace().get("subscriptionTable");
        assertInstanceOf(TableView.class, table, "fx:id=subscriptionTable 必须注入到 TableView");
        assertEquals(6, ((TableView<?>) table).getColumns().size(), "订阅表应有 6 列");

        assertInstanceOf(Label.class, ((TableView<?>) table).getPlaceholder(),
                "没有订阅时应通过 TableView 的 placeholder 显示空状态提示");
        assertEquals(0, ((TableView<?>) table).getItems().size());

        ((SubscriptionController) loader.getController()).dispose();
    }

    @Test
    void historyPageLoadsWithInjectedController() throws Exception {
        assumeTrue(toolkitReady, "需要可用的 JavaFX 图形环境（无桌面时跳过，不判定失败）");
        FXMLLoader loader = new FXMLLoader(getClass().getResource("/fxml/history/history.fxml"));
        loader.setControllerFactory(type -> type == HistoryController.class
                ? new HistoryController(context) : null);
        Parent root = onFx(loader::load);

        assertNotNull(root, "历史页 FXML 必须能解析出根节点");
        assertInstanceOf(HistoryController.class, loader.getController());

        Object table = loader.getNamespace().get("historyTable");
        assertInstanceOf(TableView.class, table, "fx:id=historyTable 必须注入到 TableView");
        assertEquals(9, ((TableView<?>) table).getColumns().size(), "历史表应有 9 列");
        assertInstanceOf(TextField.class, loader.getNamespace().get("searchField"));

        Label page = (Label) loader.getNamespace().get("pageLabel");
        assertNotNull(page);
        // 历史页首屏在后台线程查询，结果通过 Platform.runLater 回到 FX 线程；这里等它真正完成。
        long deadline = System.currentTimeMillis() + 10_000L;
        String pageText = "";
        while (System.currentTimeMillis() < deadline) {
            pageText = onFx(page::getText);
            if ("第 1 页 · 本页 0 条".equals(pageText)) {
                break;
            }
            Thread.sleep(50L);
        }
        assertEquals("第 1 页 · 本页 0 条", pageText, "首屏查询完成后应更新分页标签");

        ((HistoryController) loader.getController()).dispose();
    }

    private static <T> T onFx(Callable<T> call) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(() -> {
            try {
                result.set(call.call());
            } catch (Throwable thrown) {
                failure.set(thrown);
            } finally {
                done.countDown();
            }
        });
        assertTrue(done.await(30, TimeUnit.SECONDS), "FX 线程任务超时");
        if (failure.get() != null) {
            throw new AssertionError("FX 线程任务失败", failure.get());
        }
        return result.get();
    }

    // 只实现两个页面初始化会用到的方法，其余一律明确失败，避免"看起来通过"。

    private static final class StubDevices implements DeviceService {
        @Override
        public UUID localId() {
            return UUID.fromString("00000000-0000-0000-0000-000000000001");
        }

        @Override
        public List<Peer> peers() {
            return List.of();
        }

        @Override
        public Optional<Peer> find(UUID id) {
            return Optional.empty();
        }

        @Override
        public CompletionStage<Peer> connect(String host, int port) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletionStage<Boolean> sendText(Peer target, String text) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Settings settings() {
            return new Settings("测试机", Path.of("."), 2, false);
        }

        @Override
        public CompletionStage<Void> updateSettings(Settings settings) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class StubSync implements SyncService {
        @Override
        public CompletionStage<UUID> subscribe(Peer peer, ResourceInfo resource, Path localRoot, boolean autoUpdate) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletionStage<Void> check(UUID id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletionStage<Void> sync(UUID id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletionStage<Void> setAutoUpdate(UUID id, boolean enabled) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletionStage<Void> unsubscribe(UUID id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<SubscriptionView> subscriptions() {
            return List.of();
        }

        @Override
        public void start() {
        }

        @Override
        public void close() {
        }
    }

    private static final class StubStore implements StateStore {
        @Override
        public Optional<String> get(String namespace, String key) {
            return Optional.empty();
        }

        @Override
        public List<StoredEntry> list(String namespace) {
            return List.of();
        }

        @Override
        public void put(String namespace, String key, String json) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void remove(String namespace, String key) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void upsertHistory(HistoryItem item) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<HistoryItem> searchHistory(String query, int limit, int offset) {
            return List.of();
        }

        @Override
        public void close() {
        }
    }

    private static final class StubPreview implements PreviewService {
        @Override
        public CompletionStage<PreviewData> local(Path file) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletionStage<PreviewData> remote(Peer peer, SourceRef source, String relativePath) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void close() {
        }
    }

    private static final class StubTransfers implements TransferService {
        @Override
        public CompletionStage<UUID> send(Peer target, Path source) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletionStage<Manifest> scan(UUID sourceId, Path source) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletionStage<Manifest> manifest(Peer peer, SourceRef source) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletionStage<UUID> download(Contracts.DownloadSpec spec) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletionStage<TransferView> await(UUID id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletionStage<Void> control(UUID id, Contracts.Control control) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<TransferView> transfers() {
            return List.of();
        }

        @Override
        public void start() {
        }

        @Override
        public void close() {
        }
    }

    private static final class StubShares implements ShareService {
        @Override
        public CompletionStage<ResourceInfo> publish(Path source) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletionStage<Void> unpublish(UUID resourceId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ResourceInfo> localResources() {
            return List.of();
        }

        @Override
        public CompletionStage<List<ResourceInfo>> browse(Peer peer) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletionStage<SourceRef> authorize(Peer peer, UUID resourceId, AccessPurpose purpose) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void start() {
        }

        @Override
        public void close() {
        }
    }
}
