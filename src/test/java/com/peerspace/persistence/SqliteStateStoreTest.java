package com.peerspace.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.peerspace.contract.Contracts.Direction;
import com.peerspace.contract.Contracts.HistoryItem;
import com.peerspace.contract.Contracts.HistoryKind;
import com.peerspace.contract.Contracts.StateStore;
import com.peerspace.contract.Contracts.StoreFailure;
import com.peerspace.contract.Contracts.StoredEntry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** M1：真实 SQLite 持久化（C），覆盖重启、排序、中文检索、通配符转义、并发与失败路径。 */
class SqliteStateStoreTest {

    private static final UUID PEER = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @TempDir
    Path temp;

    private Path database(String name) {
        return temp.resolve("数据").resolve(name);
    }

    private static HistoryItem history(String id, HistoryKind kind, Direction direction, String title,
            String state, long time, String text, String localPath) {
        return new HistoryItem(UUID.fromString(id), kind, direction, PEER, "笔记本-B", title, state, time,
                1024L, 512L, text, localPath);
    }

    @Test
    void stateSurvivesReopen() {
        Path db = database("重启.db");
        try (StateStore store = PersistenceModule.open(db)) {
            store.put("sync.subscriptions", "aaa", "{\"root\":\"D:\\\\资料\"}");
        }
        try (StateStore reopened = PersistenceModule.open(db)) {
            assertEquals(Optional.of("{\"root\":\"D:\\\\资料\"}"), reopened.get("sync.subscriptions", "aaa"));
            assertTrue(Files.isRegularFile(db));
        }
    }

    @Test
    void listIsSortedByKeyAndPutReplaces() {
        try (StateStore store = PersistenceModule.open(database("状态.db"))) {
            store.put("net.settings", "b", "{\"n\":2}");
            store.put("net.settings", "a", "{\"n\":1}");
            store.put("net.settings", "c", "{\"n\":3}");
            store.put("net.settings", "b", "{\"n\":20}");

            List<StoredEntry> entries = store.list("net.settings");
            assertEquals(List.of("a", "b", "c"), entries.stream().map(StoredEntry::key).toList());
            assertEquals("{\"n\":20}", entries.get(1).json());
            assertTrue(store.list("net.identity").isEmpty());
        }
    }

    @Test
    void removeDeletesOnlyTargetEntry() {
        try (StateStore store = PersistenceModule.open(database("删除.db"))) {
            store.put("transfer.tasks", "t1", "{}");
            store.put("transfer.tasks", "t2", "{}");
            store.remove("transfer.tasks", "t1");
            assertEquals(List.of("t2"), store.list("transfer.tasks").stream().map(StoredEntry::key).toList());
            store.remove("transfer.tasks", "t2");
            store.remove("transfer.tasks", "not-there");
            assertTrue(store.list("transfer.tasks").isEmpty());
        }
    }

    @Test
    void historyUpsertReplacesSameIdentity() {
        String id = "22222222-2222-2222-2222-222222222222";
        try (StateStore store = PersistenceModule.open(database("历史幂等.db"))) {
            store.upsertHistory(history(id, HistoryKind.FILE, Direction.SEND, "报告.pdf", "RUNNING", 100L, null, null));
            store.upsertHistory(history(id, HistoryKind.FILE, Direction.SEND, "报告.pdf", "COMPLETED", 200L, null,
                    "D:\\下载\\报告.pdf"));

            List<HistoryItem> items = store.searchHistory("报告", 10, 0);
            assertEquals(1, items.size());
            assertEquals("COMPLETED", items.get(0).state());
            assertEquals(200L, items.get(0).time());
            assertEquals("D:\\下载\\报告.pdf", items.get(0).localPath());

            // 同一 id 但 kind/direction 不同是另一条记录（主键为三元组）。
            store.upsertHistory(history(id, HistoryKind.SYNC, Direction.RECEIVE, "报告.pdf", "UP_TO_DATE", 300L, null,
                    null));
            assertEquals(2, store.searchHistory("报告", 10, 0).size());
        }
    }

    @Test
    void historyOrdersByTimeDescThenStableKeys() {
        String first = "33333333-3333-3333-3333-333333333331";
        String second = "33333333-3333-3333-3333-333333333332";
        String third = "33333333-3333-3333-3333-333333333333";
        try (StateStore store = PersistenceModule.open(database("历史排序.db"))) {
            store.upsertHistory(history(first, HistoryKind.TEXT, Direction.SEND, "旧", "COMPLETED", 100L, "旧文本", null));
            store.upsertHistory(history(second, HistoryKind.SYNC, Direction.RECEIVE, "同刻-b", "UP_TO_DATE", 200L, null, null));
            store.upsertHistory(history(third, HistoryKind.SYNC, Direction.RECEIVE, "同刻-a", "UP_TO_DATE", 200L, null, null));
            store.upsertHistory(history(first, HistoryKind.FILE, Direction.SEND, "最新", "COMPLETED", 300L, null, null));

            List<String> titles = store.searchHistory("", 10, 0).stream().map(HistoryItem::title).toList();
            assertEquals(List.of("最新", "同刻-b", "同刻-a", "旧"), titles);
        }
    }

    @Test
    void searchMatchesChineseAndEscapesWildcards() {
        String base = "44444444-4444-4444-4444-44444444444";
        try (StateStore store = PersistenceModule.open(database("检索.db"))) {
            store.upsertHistory(history(base + "1", HistoryKind.FILE, Direction.SEND, "进度 100%", "COMPLETED", 1L, null, null));
            store.upsertHistory(history(base + "2", HistoryKind.FILE, Direction.SEND, "进度 100x", "COMPLETED", 2L, null, null));
            store.upsertHistory(history(base + "3", HistoryKind.TEXT, Direction.RECEIVE, "文件名 a_b", "COMPLETED", 3L, "含下划线", null));
            store.upsertHistory(history(base + "4", HistoryKind.TEXT, Direction.RECEIVE, "文件名 axb", "COMPLETED", 4L, null, null));
            store.upsertHistory(history(base + "5", HistoryKind.TEXT, Direction.RECEIVE, "反斜杠 C:\\tmp", "COMPLETED", 5L, null, null));

            assertEquals(List.of("进度 100%"), store.searchHistory("100%", 10, 0).stream().map(HistoryItem::title).toList());
            assertEquals(List.of("进度 100x"), store.searchHistory("100x", 10, 0).stream().map(HistoryItem::title).toList());
            assertEquals(List.of("文件名 a_b"), store.searchHistory("a_b", 10, 0).stream().map(HistoryItem::title).toList());
            assertEquals(List.of("反斜杠 C:\\tmp"), store.searchHistory("\\", 10, 0).stream().map(HistoryItem::title).toList());
            // 设备名与文本内容也参与匹配
            assertEquals(5, store.searchHistory("笔记本-B", 10, 0).size());
            assertEquals(1, store.searchHistory("含下划线", 10, 0).size());
            assertTrue(store.searchHistory("不存在的关键字", 10, 0).isEmpty());
        }
    }

    @Test
    void searchValidatesLimitAndOffset() {
        try (StateStore store = PersistenceModule.open(database("分页.db"))) {
            String base = "55555555-5555-5555-5555-55555555555";
            for (int i = 0; i < 5; i++) {
                store.upsertHistory(history(base + i, HistoryKind.FILE, Direction.SEND, "文件" + i, "COMPLETED",
                        100L + i, null, null));
            }
            assertEquals(2, store.searchHistory("", 2, 0).size());
            assertEquals(List.of("文件2"), store.searchHistory("", 1, 2).stream().map(HistoryItem::title).toList());
            assertEquals(0, store.searchHistory("", 10, 50).size());
            assertThrows(IllegalArgumentException.class, () -> store.searchHistory("", 0, 0));
            assertThrows(IllegalArgumentException.class, () -> store.searchHistory("", 201, 0));
            assertThrows(IllegalArgumentException.class, () -> store.searchHistory("", 10, -1));
        }
    }

    @Test
    void unicodeDatabasePathWorks() {
        Path db = temp.resolve("中文 用户").resolve("子目录").resolve("peerspace.db");
        try (StateStore store = PersistenceModule.open(db)) {
            store.put("sync.baselines", "路径", "{\"remote\":\"资料/Main.java\"}");
            assertEquals(Optional.of("{\"remote\":\"资料/Main.java\"}"), store.get("sync.baselines", "路径"));
        }
        assertTrue(Files.isRegularFile(db));
    }

    @Test
    void schemaVersionIsOneAndReopenIsIdempotent() throws Exception {
        Path db = database("版本.db");
        PersistenceModule.open(db).close();
        try (Connection raw = DriverManager.getConnection("jdbc:sqlite:" + db);
             Statement statement = raw.createStatement();
             var rows = statement.executeQuery("PRAGMA user_version")) {
            assertTrue(rows.next());
            assertEquals(1, rows.getInt(1));
        }
        // 二次打开不应重建表或清空数据
        try (StateStore store = PersistenceModule.open(db)) {
            store.put("net.identity", "self", "{\"id\":\"x\"}");
        }
        try (StateStore again = PersistenceModule.open(db)) {
            assertEquals(Optional.of("{\"id\":\"x\"}"), again.get("net.identity", "self"));
        }
    }

    @Test
    void unknownNewerSchemaIsRejected() throws Exception {
        Path db = database("未来版本.db");
        Files.createDirectories(db.getParent());
        try (Connection raw = DriverManager.getConnection("jdbc:sqlite:" + db);
             Statement statement = raw.createStatement()) {
            statement.execute("PRAGMA user_version = 99");
        }
        StoreFailure failure = assertThrows(StoreFailure.class, () -> PersistenceModule.open(db));
        assertTrue(failure.getMessage().contains("99"));
    }

    @Test
    void concurrentWritersStayConsistent() throws Exception {
        try (StateStore store = PersistenceModule.open(database("并发.db"))) {
            int threads = 8;
            int perThread = 25;
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            try {
                List<Future<?>> futures = new ArrayList<>();
                for (int t = 0; t < threads; t++) {
                    final int worker = t;
                    futures.add(pool.submit(() -> {
                        for (int i = 0; i < perThread; i++) {
                            store.put("transfer.tasks", String.format("t%02d-%03d", worker, i), "{\"w\":" + worker + "}");
                            store.upsertHistory(history(
                                    String.format("66666666-6666-6666-6666-%012d", worker * 1000 + i),
                                    HistoryKind.FILE, Direction.SEND, "文件" + worker + "-" + i, "COMPLETED",
                                    worker * 1000L + i, null, null));
                        }
                        return null;
                    }));
                }
                for (Future<?> future : futures) {
                    future.get(60, TimeUnit.SECONDS);
                }
            } finally {
                pool.shutdownNow();
            }
            assertEquals(threads * perThread, store.list("transfer.tasks").size());
            assertEquals(threads * perThread, store.searchHistory("", 200, 0).size());
        }
    }

    @Test
    void closedStoreRejectsUseAndCloseIsIdempotent() {
        StateStore store = PersistenceModule.open(database("关闭.db"));
        store.put("a", "b", "{}");
        store.close();
        store.close();
        assertThrows(IllegalStateException.class, () -> store.get("a", "b"));
        assertThrows(IllegalStateException.class, () -> store.put("a", "c", "{}"));
        assertThrows(IllegalStateException.class, () -> store.searchHistory("", 10, 0));
        assertThrows(IllegalStateException.class, () -> store.list("a"));
        assertFalse(Files.exists(temp.resolve("不存在")), "不应产生额外目录");
    }

    @Test
    void invalidArgumentsAreRejected() {
        try (StateStore store = PersistenceModule.open(database("校验.db"))) {
            assertThrows(IllegalArgumentException.class, () -> store.put(null, "k", "{}"));
            assertThrows(IllegalArgumentException.class, () -> store.put("ns", "", "{}"));
            assertThrows(IllegalArgumentException.class, () -> store.put("ns", "k", null));
            assertThrows(IllegalArgumentException.class, () -> store.get("ns", null));
            assertThrows(IllegalArgumentException.class, () -> store.upsertHistory(null));
            assertThrows(IllegalArgumentException.class, () -> store.upsertHistory(new HistoryItem(
                    null, HistoryKind.FILE, Direction.SEND, PEER, "p", "t", "s", 0L, 0L, 0L, null, null)));
        }
        assertThrows(IllegalArgumentException.class, () -> PersistenceModule.open(null));
    }
}
