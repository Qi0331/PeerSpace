package com.peerspace.ui.shell;

import com.peerspace.contract.Contracts.AppContext;
import java.io.IOException;
import javafx.application.Platform;
import javafx.fxml.FXMLLoader;
import javafx.scene.Scene;
import javafx.stage.Stage;

public final class MainView {
    private MainView() {}
    public static void show(Stage stage, AppContext context) {
        if (!Platform.isFxApplicationThread()) throw new IllegalStateException("请在 JavaFX 线程显示主窗口");
        try {
            var loader = loader("/fxml/shell/main.fxml", context);
            var scene = new Scene(loader.load(), 1180, 760);
            scene.getStylesheets().add(MainView.class.getResource("/css/app.css").toExternalForm());
            stage.setTitle("PeerSpace · 局域网文件共享"); stage.setMinWidth(1000); stage.setMinHeight(650);
            stage.setScene(scene);
            MainController controller = loader.getController();
            stage.addEventHandler(javafx.stage.WindowEvent.WINDOW_HIDDEN, event -> { controller.close(); ApprovalModule.closeAll(); });
            stage.show();
        } catch (IOException e) { throw new IllegalStateException("主窗口加载失败", e); }
    }
    static FXMLLoader loader(String path, AppContext context) throws IOException {
        var url = MainView.class.getResource(path);
        if (url == null) throw new IOException("页面尚未合入：" + path);
        var loader = new FXMLLoader(url);
        loader.setControllerFactory(type -> {
            try { return type.getConstructor(AppContext.class).newInstance(context); }
            catch (ReflectiveOperationException e) { throw new IllegalStateException("页面构造函数必须接收 AppContext：" + type.getName(), e); }
        });
        return loader;
    }
}
