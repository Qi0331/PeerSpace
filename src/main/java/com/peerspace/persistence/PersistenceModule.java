package com.peerspace.persistence;

import com.peerspace.contract.Contracts.StateStore;
import com.peerspace.contract.Contracts.StoreFailure;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * C 的持久化工厂（AGENTS.md 3.2 的固定签名）。
 *
 * <pre>StateStore open(Path databasePath)</pre>
 *
 * <p>只实现 {@link StateStore}，不依赖任何业务实现，因此不会与 A/B/D 形成循环依赖。
 * {@code open} 内部完成三件事：原生库解压目录防护（7.2）、目录创建、schema 建表/版本检查；
 * 任一步失败都抛出 {@link StoreFailure}，不返回半可用状态。
 */
public final class PersistenceModule {

    private PersistenceModule() {}

    public static StateStore open(Path databasePath) {
        if (databasePath == null) {
            throw new IllegalArgumentException("databasePath 不能为 null");
        }
        // 必须在驱动类加载或首次连接之前完成，否则原生库已经解压到不可用目录。
        SqliteNativeEnv.prepare();

        Path database = databasePath.toAbsolutePath().normalize();
        Path parent = database.getParent();
        try {
            if (parent != null) {
                Files.createDirectories(parent);
            }
        } catch (IOException e) {
            throw new StoreFailure("无法创建数据库目录: " + parent, e);
        }

        Connection connection = null;
        try {
            Class.forName("org.sqlite.JDBC");
            connection = DriverManager.getConnection("jdbc:sqlite:" + database);
            try (Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA busy_timeout = 5000");
            }
            SqliteSchema.apply(connection);
            return new SqliteStateStore(database, connection);
        } catch (ClassNotFoundException e) {
            closeQuietly(connection);
            throw new StoreFailure("类路径缺少 SQLite JDBC 驱动: org.sqlite.JDBC", e);
        } catch (SQLException e) {
            closeQuietly(connection);
            throw new StoreFailure("无法打开数据库: " + database, e);
        } catch (RuntimeException e) {
            closeQuietly(connection);
            throw e;
        }
    }

    private static void closeQuietly(Connection connection) {
        if (connection == null) {
            return;
        }
        try {
            connection.close();
        } catch (SQLException ignored) {
            // 打开失败路径上关闭异常不覆盖原始错误。
        }
    }
}
