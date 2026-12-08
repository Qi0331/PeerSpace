package com.peerspace.contract;

import com.google.gson.Gson;
import javafx.scene.image.Image;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import static org.junit.jupiter.api.Assertions.*;

/** M0: real dependencies and native SQLite, not a business implementation. */
class EnvironmentSmokeTest {
    @TempDir Path temp;
    @Test void sqliteUnicodePathAndReopen() throws Exception {
        // JVM property, if supplied, must already be set before JDBC initializes.
        Path directory = Files.createDirectory(temp.resolve("中文目录"));
        Path database = directory.resolve("测试数据库.db");
        String url = "jdbc:sqlite:" + database.toAbsolutePath();
        try (var connection = DriverManager.getConnection(url);
             var statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE probe (value TEXT NOT NULL)");
            try (var insert = connection.prepareStatement("INSERT INTO probe(value) VALUES (?)")) {
                insert.setString(1, "中文资料");
                assertEquals(1, insert.executeUpdate());
            }
        }
        assertTrue(Files.isRegularFile(database));
        try (var connection = DriverManager.getConnection(url);
             var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT value FROM probe")) {
            assertTrue(rows.next());
            assertEquals("中文资料", rows.getString(1));
            assertFalse(rows.next());
        }
    }
    @Test void gsonAndJavaFxClassesAvailable() throws Exception {
        var gson = new Gson();
        assertEquals("中文", gson.fromJson(gson.toJson("中文"), String.class));
        assertEquals("javafx.scene.image.Image", Image.class.getName());
        assertNotNull(Class.forName("javafx.fxml.FXMLLoader", false, getClass().getClassLoader()));
    }
}
