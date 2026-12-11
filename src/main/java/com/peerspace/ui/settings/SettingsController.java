package com.peerspace.ui.settings;

import com.peerspace.contract.Contracts.AppContext;
import com.peerspace.contract.Contracts.Settings;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.stage.DirectoryChooser;

/** F28 page; the service owns persistence and publication of the new snapshot. */
public final class SettingsController {
    private final AppContext context;
    @FXML private TextField nameField;
    @FXML private TextField directoryField;
    @FXML private Spinner<Integer> parallelism;
    @FXML private CheckBox autoSync;
    @FXML private Label feedback;
    @FXML private Button saveButton;

    public SettingsController(AppContext context) { this.context = Objects.requireNonNull(context); }
    @FXML private void initialize() {
        parallelism.setValueFactory(new SpinnerValueFactory.IntegerSpinnerValueFactory(1, 4, 2));
        Settings current = context.devices().settings();
        nameField.setText(current.deviceName()); directoryField.setText(current.downloadDir().toString());
        parallelism.getValueFactory().setValue(current.parallelism()); autoSync.setSelected(current.autoSyncDefault());
    }
    @FXML private void chooseDirectory() {
        var chosen = new DirectoryChooser().showDialog(directoryField.getScene().getWindow());
        if (chosen != null) directoryField.setText(chosen.toPath().toString());
    }
    @FXML private void save() {
        String name = nameField.getText().strip(); String directory = directoryField.getText().strip();
        int count = parallelism.getValue(); boolean sync = autoSync.isSelected();
        saveButton.setDisable(true); feedback.setText("正在保存…");
        CompletableFuture.supplyAsync(() -> {
            if (name.isEmpty() || name.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("设备名称无效");
            Path path;
            try { path = Path.of(directory); }
            catch (RuntimeException e) { throw new IllegalArgumentException("目录路径无效"); }
            if (!path.isAbsolute()) throw new IllegalArgumentException("请选择绝对目录");
            path = path.normalize();
            // The service creates a missing directory and reports an explicit failure when it
            // cannot be created or written; the page must not reject a valid but not-yet-existing
            // download directory (A-06).
            if (Files.exists(path) && !Files.isDirectory(path)) throw new IllegalArgumentException("目标路径不是目录");
            return new Settings(name, path, count, sync);
        }).thenCompose(context.devices()::updateSettings).whenComplete((unused, error) -> Platform.runLater(() -> {
            saveButton.setDisable(false);
            feedback.setText(error == null ? "设置已保存" : "保存失败：" + rootMessage(error));
        }));
    }
    private static String rootMessage(Throwable error) {
        while (error.getCause() != null) error = error.getCause();
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }
}
