package com.peerspace.ui.shell;

import com.peerspace.contract.Contracts.AppContext;
import java.util.*;
import javafx.fxml.FXML;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.StackPane;

public final class MainController implements AutoCloseable {
    private final AppContext context;
    @FXML private StackPane content;
    @FXML private Label pageTitle;
    @FXML private Button quick, resource, sync, transfer, history, settings;
    private final Map<String, Node> pages = new HashMap<>();
    private final List<AutoCloseable> controllers = new ArrayList<>();
    private List<Button> navigation;
    public MainController(AppContext context) { this.context = Objects.requireNonNull(context); }
    @FXML private void initialize() {
        navigation = List.of(quick, resource, sync, transfer, history, settings);
        quick.setOnAction(e -> navigate(quick, "快速互传", "/fxml/quick/quick.fxml"));
        resource.setOnAction(e -> navigate(resource, "共享资源", "/fxml/resource/resource.fxml"));
        sync.setOnAction(e -> navigate(sync, "我的订阅", "/fxml/sync/subscription.fxml"));
        transfer.setOnAction(e -> navigate(transfer, "传输中心", "/fxml/transfer/transfer.fxml"));
        history.setOnAction(e -> navigate(history, "历史记录", "/fxml/history/history.fxml"));
        settings.setOnAction(e -> navigate(settings, "设置", "/fxml/settings/settings.fxml"));
        navigate(resource, "共享资源", "/fxml/resource/resource.fxml");
    }
    private void navigate(Button selected, String title, String path) {
        pageTitle.setText(title);
        navigation.forEach(b -> b.getStyleClass().remove("nav-selected")); selected.getStyleClass().add("nav-selected");
        try {
            Node page = pages.get(path);
            if (page == null) {
                var loader = MainView.loader(path, context); page = loader.load();
                if (loader.getController() instanceof AutoCloseable closeable) controllers.add(closeable);
                pages.put(path, page);
            }
            content.getChildren().setAll(page);
        } catch (Exception e) {
            var message = new Label("暂时无法打开「" + title + "」\n" + e.getMessage());
            message.setWrapText(true); message.getStyleClass().add("empty-state"); content.getChildren().setAll(message);
        }
    }
    @Override public void close() {
        for (var controller : controllers) try { controller.close(); }
        catch (Exception e) { System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "关闭页面失败", e); }
        controllers.clear(); pages.clear();
    }
}
