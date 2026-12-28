package com.peerspace.app;

import com.peerspace.contract.Contracts.AppContext;
import com.peerspace.contract.Contracts.ApprovalService;
import com.peerspace.contract.Contracts.Network;
import com.peerspace.contract.Contracts.PreviewService;
import com.peerspace.contract.Contracts.ShareService;
import com.peerspace.contract.Contracts.SourceRegistry;
import com.peerspace.contract.Contracts.StateStore;
import com.peerspace.contract.Contracts.SyncService;
import com.peerspace.contract.Contracts.TransferService;
import com.peerspace.network.NetworkModule;
import com.peerspace.network.SourceRegistryImpl;
import com.peerspace.persistence.PersistenceModule;
import com.peerspace.preview.PreviewModule;
import com.peerspace.resource.ShareModule;
import com.peerspace.sync.SyncModule;
import com.peerspace.transfer.TransferModule;
import com.peerspace.ui.shell.ApprovalModule;
import com.peerspace.ui.shell.HtmlDesktop;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.stage.Stage;

/**
 * 唯一应用入口：用真实工厂按 AGENTS.md 3.2 的顺序组装四个模块。
 *
 * <p>数据库、恢复和网络启动在后台线程执行；审批队列必须在 FX 线程构造；主窗口在
 * 后台启动完成后才显示。关闭顺序为 sync → preview → shares → transfers → network → store，
 * 数据目录锁最后释放。任何一步失败都显示明确错误并关闭已经初始化的资源。
 */
public final class Main extends Application {
    private final AtomicBoolean stopped = new AtomicBoolean();
    private final ResourceScope scope = new ResourceScope();
    private volatile boolean windowReady;
    private final java.util.function.BiConsumer<Stage, AppContext> display;

    public Main() {
        this.display = null;
    }

    Main(java.util.function.BiConsumer<Stage, AppContext> display) {
        this.display = display;
    }

    public static void main(String[] args) {
        launch(args);
    }

    @Override
    public void start(Stage stage) {
        String[] raw = getParameters() == null ? new String[0] : getParameters().getRaw().toArray(String[]::new);
        start(stage, raw);
    }

    /** Package-visible entry used by the integration test; production always goes through launch(). */
    void start(Stage stage, String[] args) {
        stage.setTitle("PeerSpace · 正在启动");
        stage.setScene(new Scene(new Label("正在启动 PeerSpace…"), 420, 160));
        stage.setOnCloseRequest(event -> { if (!windowReady) event.consume(); });
        stage.show();

        StartupOptions options;
        try {
            options = StartupOptions.parse(args);
        } catch (RuntimeException error) {
            showFailure(stage, "启动参数无效", error);
            return;
        }

        // D's approval service requires the FX application thread; everything else is created
        // on a background startup thread so the DB and recovery never block the UI thread.
        ApprovalService approval;
        try {
            approval = ApprovalModule.create();
        } catch (RuntimeException error) {
            showFailure(stage, "无法创建审批服务", error);
            return;
        }

        Thread starter = new Thread(() -> startServices(stage, options, approval), "peerspace-startup");
        starter.setDaemon(true);
        starter.start();
    }

    private void startServices(Stage stage, StartupOptions options, ApprovalService approval) {
        try {
            Path dataDir = options.dataDir();
            DataDirectory directory = scope.own(DataDirectory.open(dataDir));
            SqliteEnvironment.configuredDirectory()
                    .ifPresent(path -> System.setProperty("org.sqlite.tmpdir", path.toString()));

            StateStore store = scope.own(PersistenceModule.open(directory.path().resolve("peerspace.db")));
            SourceRegistry sources = new SourceRegistryImpl();
            Network network = scope.own(NetworkModule.create(store, approval, directory.path(),
                    options.tcpPort(), options.discoveryEnabled()));
            TransferService transfers = scope.own(TransferModule.create(network.rpc(), network.router(),
                    network.codec(), network.devices(), sources, store, approval, directory.path()));
            ShareService shares = scope.own(ShareModule.create(network.rpc(), network.router(), network.codec(),
                    network.devices(), transfers, sources, store, approval));
            PreviewService preview = scope.own(PreviewModule.create(network.rpc(), network.router(),
                    network.codec(), sources));
            SyncService sync = scope.own(SyncModule.create(network.devices(), transfers, shares,
                    network.codec(), store));

            AppContext context = new AppContext(network.devices(), transfers, shares, sync, preview, store);

            // Fixed start order: shares restores publications and grants, transfers restores tasks,
            // network opens the listener, and sync restores subscriptions last.
            shares.start();
            transfers.start();
            network.start();
            sync.start();

            Platform.runLater(() -> {
                if (stopped.get()) return;
                try {
                    if (display != null) display.accept(stage, context);
                    else HtmlDesktop.show(stage, context, options.tcpPort());
                    windowReady = true;
                } catch (RuntimeException error) {
                    showFailure(stage, "主窗口加载失败", error);
                }
            });
        } catch (Throwable error) {
            try { scope.close(); }
            catch (Exception closeError) { error.addSuppressed(closeError); }
            Platform.runLater(() -> showFailure(stage, "PeerSpace 启动失败", error));
        }
    }

    private void showFailure(Stage stage, String message, Throwable error) {
        if (stopped.get()) return;
        String detail = rootMessage(error);
        Alert alert = new Alert(Alert.AlertType.ERROR, message + "\n\n" + detail, ButtonType.CLOSE);
        alert.setTitle("PeerSpace");
        alert.setHeaderText("无法启动");
        alert.showAndWait();
        windowReady = true;
        stage.close();
        Platform.exit();
    }

    private static String rootMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) current = current.getCause();
        String message = current.getMessage();
        return message == null || message.isBlank() ? current.getClass().getSimpleName() : message;
    }

    @Override
    public void stop() {
        if (!stopped.compareAndSet(false, true)) return;
        try {
            scope.close();
        } catch (Exception error) {
            System.getLogger(Main.class.getName()).log(System.Logger.Level.ERROR, "关闭资源失败", error);
        }
    }
}
