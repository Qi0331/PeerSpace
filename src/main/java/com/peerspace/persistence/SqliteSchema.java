package com.peerspace.persistence;

import com.peerspace.contract.Contracts.StoreFailure;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * 本地库 schema v1 的建表与版本检查（AGENTS.md 7.1）。
 *
 * <p>版本策略：新库（user_version=0）建表并置 1；已是 1 时什么都不做（幂等）；
 * 高于 1 说明是更新版本程序写入的库，直接拒绝启动，绝不删除用户数据库。
 * 升级只能新增迁移，并经 A 审批。
 */
final class SqliteSchema {

    static final int VERSION = 1;

    private static final String SCRIPT_RESOURCE = "/db/schema-v1.sql";

    private SqliteSchema() {}

    static int readVersion(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("PRAGMA user_version")) {
            return rows.next() ? rows.getInt(1) : 0;
        }
    }

    static void apply(Connection connection) throws SQLException {
        int version = readVersion(connection);
        if (version == VERSION) {
            return;
        }
        if (version > VERSION) {
            throw new StoreFailure("数据库 schema 版本 " + version + " 高于本程序支持的 " + VERSION
                    + "：请升级 PeerSpace，不要删除用户数据库", null);
        }
        boolean autoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
            for (String sql : statements()) {
                statement.execute(sql);
            }
            statement.execute("PRAGMA user_version = " + VERSION);
            connection.commit();
        } catch (SQLException | RuntimeException e) {
            connection.rollback();
            throw e;
        } finally {
            connection.setAutoCommit(autoCommit);
        }
    }

    /** 读取打包的建表脚本，去掉 SQL 注释后按分号切分（脚本内容由本项目控制，无分号字面量）。 */
    private static List<String> statements() {
        String script = readScript();
        StringBuilder cleaned = new StringBuilder(script.length());
        for (String rawLine : script.split("\n")) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("--")) {
                continue;
            }
            cleaned.append(line).append('\n');
        }
        List<String> statements = new ArrayList<>();
        for (String part : cleaned.toString().split(";")) {
            String sql = part.trim();
            if (!sql.isEmpty()) {
                statements.add(sql);
            }
        }
        if (statements.isEmpty()) {
            throw new StoreFailure("schema 脚本为空: " + SCRIPT_RESOURCE, null);
        }
        return statements;
    }

    private static String readScript() {
        try (InputStream in = SqliteSchema.class.getResourceAsStream(SCRIPT_RESOURCE)) {
            if (in == null) {
                throw new StoreFailure("缺少 schema 资源: " + SCRIPT_RESOURCE, null);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new StoreFailure("无法读取 schema 资源: " + SCRIPT_RESOURCE, e);
        }
    }
}
