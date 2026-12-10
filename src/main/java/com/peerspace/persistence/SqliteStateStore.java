package com.peerspace.persistence;

import com.peerspace.contract.Contracts.Direction;
import com.peerspace.contract.Contracts.HistoryItem;
import com.peerspace.contract.Contracts.HistoryKind;
import com.peerspace.contract.Contracts.StateStore;
import com.peerspace.contract.Contracts.StoreFailure;
import com.peerspace.contract.Contracts.StoredEntry;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;

/**
 * SQLite 版 {@link StateStore}（AGENTS.md 7.1）。
 *
 * <p>线程安全策略：单连接 + 可重入锁串行执行。所有语句走参数化 SQL，不使用字符串拼接。
 * 事务保持短小，绝不跨越网络或文件操作；任何 {@link SQLException} 都转成
 * {@link StoreFailure} 抛出，不吞掉数据库异常。
 */
final class SqliteStateStore implements StateStore {

    private static final int MAX_SEARCH_LIMIT = 200;

    private static final String HISTORY_COLUMNS =
            "id, kind, direction, peer_id, peer_name, title, state, time, total_bytes, network_bytes,"
            + " text_content, local_path";

    private final Path databasePath;
    private final Connection connection;
    private final ReentrantLock lock = new ReentrantLock();
    private volatile boolean closed;

    SqliteStateStore(Path databasePath, Connection connection) {
        this.databasePath = databasePath;
        this.connection = connection;
    }

    @Override
    public Optional<String> get(String namespace, String key) {
        requireText(namespace, "namespace");
        requireText(key, "key");
        return query(() -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT json FROM state_entries WHERE namespace = ? AND entry_key = ?")) {
                statement.setString(1, namespace);
                statement.setString(2, key);
                try (ResultSet rows = statement.executeQuery()) {
                    return rows.next() ? Optional.of(rows.getString(1)) : Optional.<String>empty();
                }
            }
        });
    }

    @Override
    public List<StoredEntry> list(String namespace) {
        requireText(namespace, "namespace");
        return query(() -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT entry_key, json FROM state_entries WHERE namespace = ? ORDER BY entry_key ASC")) {
                statement.setString(1, namespace);
                try (ResultSet rows = statement.executeQuery()) {
                    List<StoredEntry> entries = new ArrayList<>();
                    while (rows.next()) {
                        entries.add(new StoredEntry(rows.getString(1), rows.getString(2)));
                    }
                    return List.copyOf(entries);
                }
            }
        });
    }

    @Override
    public void put(String namespace, String key, String json) {
        requireText(namespace, "namespace");
        requireText(key, "key");
        if (json == null) {
            throw new IllegalArgumentException("json 不能为 null");
        }
        long now = System.currentTimeMillis();
        execute(() -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO state_entries(namespace, entry_key, json, updated_at) VALUES (?, ?, ?, ?)"
                    + " ON CONFLICT(namespace, entry_key) DO UPDATE SET json = excluded.json,"
                    + " updated_at = excluded.updated_at")) {
                statement.setString(1, namespace);
                statement.setString(2, key);
                statement.setString(3, json);
                statement.setLong(4, now);
                statement.executeUpdate();
            }
        });
    }

    @Override
    public void remove(String namespace, String key) {
        requireText(namespace, "namespace");
        requireText(key, "key");
        execute(() -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM state_entries WHERE namespace = ? AND entry_key = ?")) {
                statement.setString(1, namespace);
                statement.setString(2, key);
                statement.executeUpdate();
            }
        });
    }

    @Override
    public void upsertHistory(HistoryItem item) {
        requireHistory(item);
        execute(() -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO history(" + HISTORY_COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
                    + " ON CONFLICT(id, kind, direction) DO UPDATE SET peer_id = excluded.peer_id,"
                    + " peer_name = excluded.peer_name, title = excluded.title, state = excluded.state,"
                    + " time = excluded.time, total_bytes = excluded.total_bytes,"
                    + " network_bytes = excluded.network_bytes, text_content = excluded.text_content,"
                    + " local_path = excluded.local_path")) {
                statement.setString(1, item.id().toString());
                statement.setString(2, item.kind().name());
                statement.setString(3, item.direction().name());
                statement.setString(4, item.peerId().toString());
                statement.setString(5, item.peerName());
                statement.setString(6, item.title());
                statement.setString(7, item.state());
                statement.setLong(8, item.time());
                statement.setLong(9, item.totalBytes());
                statement.setLong(10, item.networkBytes());
                statement.setString(11, item.text());
                statement.setString(12, item.localPath());
                statement.executeUpdate();
            }
        });
    }

    @Override
    public List<HistoryItem> searchHistory(String query, int limit, int offset) {
        if (limit < 1 || limit > MAX_SEARCH_LIMIT) {
            throw new IllegalArgumentException("limit 必须在 1–" + MAX_SEARCH_LIMIT + " 之间: " + limit);
        }
        if (offset < 0) {
            throw new IllegalArgumentException("offset 不能为负数: " + offset);
        }
        boolean filtered = query != null && !query.isEmpty();
        String pattern = filtered ? "%" + escapeLike(query) + "%" : null;
        String sql = "SELECT " + HISTORY_COLUMNS + " FROM history"
                + (filtered
                        ? " WHERE title LIKE ? ESCAPE '\\' OR peer_name LIKE ? ESCAPE '\\'"
                          + " OR text_content LIKE ? ESCAPE '\\'"
                        : "")
                + " ORDER BY time DESC, id ASC, kind ASC, direction ASC LIMIT ? OFFSET ?";
        return query(() -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                int index = 1;
                if (filtered) {
                    statement.setString(index++, pattern);
                    statement.setString(index++, pattern);
                    statement.setString(index++, pattern);
                }
                statement.setInt(index++, limit);
                statement.setInt(index, offset);
                try (ResultSet rows = statement.executeQuery()) {
                    List<HistoryItem> items = new ArrayList<>();
                    while (rows.next()) {
                        items.add(readHistory(rows));
                    }
                    return List.copyOf(items);
                }
            }
        });
    }

    @Override
    public void close() {
        lock.lock();
        try {
            if (closed) {
                return;
            }
            closed = true;
            try {
                connection.close();
            } catch (SQLException e) {
                throw new StoreFailure("关闭数据库失败: " + databasePath, e);
            }
        } finally {
            lock.unlock();
        }
    }

    private static HistoryItem readHistory(ResultSet rows) throws SQLException {
        return new HistoryItem(
                UUID.fromString(rows.getString("id")),
                HistoryKind.valueOf(rows.getString("kind")),
                Direction.valueOf(rows.getString("direction")),
                UUID.fromString(rows.getString("peer_id")),
                rows.getString("peer_name"),
                rows.getString("title"),
                rows.getString("state"),
                rows.getLong("time"),
                rows.getLong("total_bytes"),
                rows.getLong("network_bytes"),
                rows.getString("text_content"),
                rows.getString("local_path"));
    }

    /** LIKE 的通配符必须转义，否则用户搜索 "%" 会匹配全部记录。 */
    private static String escapeLike(String value) {
        StringBuilder escaped = new StringBuilder(value.length() + 8);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '%' || c == '_' || c == '\\') {
                escaped.append('\\');
            }
            escaped.append(c);
        }
        return escaped.toString();
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isEmpty()) {
            throw new IllegalArgumentException(name + " 不能为空");
        }
    }

    private static void requireHistory(HistoryItem item) {
        if (item == null) {
            throw new IllegalArgumentException("history item 不能为 null");
        }
        if (item.id() == null || item.peerId() == null) {
            throw new IllegalArgumentException("history id/peerId 不能为 null");
        }
        if (item.kind() == null || item.direction() == null) {
            throw new IllegalArgumentException("history kind/direction 不能为 null");
        }
        requireText(item.peerName(), "peerName");
        requireText(item.title(), "title");
        requireText(item.state(), "state");
    }

    private <T> T query(SqlCall<T> call) {
        lock.lock();
        try {
            requireOpen();
            return call.run();
        } catch (SQLException e) {
            throw new StoreFailure("SQLite 查询失败: " + e.getMessage(), e);
        } finally {
            lock.unlock();
        }
    }

    private void execute(SqlVoid call) {
        lock.lock();
        try {
            requireOpen();
            call.run();
        } catch (SQLException e) {
            throw new StoreFailure("SQLite 写入失败: " + e.getMessage(), e);
        } finally {
            lock.unlock();
        }
    }

    private void requireOpen() {
        if (closed) {
            throw new IllegalStateException("state store 已关闭");
        }
    }

    @FunctionalInterface
    private interface SqlCall<T> {
        T run() throws SQLException;
    }

    @FunctionalInterface
    private interface SqlVoid {
        void run() throws SQLException;
    }
}
