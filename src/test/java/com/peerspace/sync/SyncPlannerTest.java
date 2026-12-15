package com.peerspace.sync;

import static com.peerspace.contract.Contracts.BLOCK_BYTES;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.peerspace.contract.ContractRules;
import com.peerspace.contract.Contracts.Entry;
import com.peerspace.contract.Contracts.EntryKind;
import com.peerspace.contract.Contracts.FilePlan;
import com.peerspace.contract.Contracts.Manifest;
import com.peerspace.contract.Contracts.SyncState;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** M1：订阅差异计划（C），覆盖首次同步、未变化、块复用、冲突保留、删除提示、类型冲突。 */
class SyncPlannerTest {

    private static final UUID SOURCE = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final long MTIME = 1_700_000_000_000L;

    @TempDir
    Path localRoot;

    // ---------- 构造工具 ----------

    private static Entry fileEntry(String path, byte[] data) {
        List<String> blocks = new ArrayList<>();
        for (int offset = 0; offset < data.length; offset += BLOCK_BYTES) {
            int length = Math.min(BLOCK_BYTES, data.length - offset);
            blocks.add(ContractRules.sha256(java.util.Arrays.copyOfRange(data, offset, offset + length)));
        }
        return new Entry(path, EntryKind.FILE, data.length, MTIME, ContractRules.sha256(data), List.copyOf(blocks));
    }

    private static Entry dirEntry(String path) {
        return new Entry(path, EntryKind.DIRECTORY, 0L, MTIME, null, List.of());
    }

    private static Manifest manifest(String revision, Entry... entries) {
        return new Manifest(SOURCE, "资料", true, revision, List.of(entries));
    }

    private static byte[] pattern(int length, int seed) {
        byte[] data = new byte[length];
        for (int i = 0; i < length; i++) {
            data[i] = (byte) ((i * 31 + seed) % 251);
        }
        return data;
    }

    private Path write(String relative, byte[] data) throws IOException {
        Path target = localRoot.resolve(relative);
        Files.createDirectories(target.getParent() == null ? localRoot : target.getParent());
        Files.write(target, data);
        return target;
    }

    private static SyncBaseline baselineFor(String path, byte[] data) {
        List<String> blocks = new ArrayList<>();
        for (int offset = 0; offset < data.length; offset += BLOCK_BYTES) {
            int length = Math.min(BLOCK_BYTES, data.length - offset);
            blocks.add(ContractRules.sha256(java.util.Arrays.copyOfRange(data, offset, offset + length)));
        }
        return new SyncBaseline(path, ContractRules.sha256(data), data.length, blocks);
    }

    // ---------- 用例 ----------

    @Test
    void firstSyncPlansFullDownloadIncludingEmptyDirectories() {
        byte[] content = "你好，PeerSpace".getBytes(StandardCharsets.UTF_8);
        SyncPlan plan = SyncPlanner.plan(manifest("rev-1", dirEntry("空目录"), fileEntry("a.txt", content)), localRoot,
                Map.of());

        assertEquals(1, plan.downloads().size());
        FilePlan download = plan.downloads().get(0);
        assertEquals("a.txt", download.remotePath());
        assertEquals("a.txt", download.targetPath());
        assertNull(download.baseSha256(), "本地不存在时必须用 null 表示目标不能存在");
        assertTrue(download.reuseBlocks().isEmpty());
        assertEquals(List.of("空目录"), plan.directories());
        assertEquals(SyncState.UPDATE_AVAILABLE, plan.state());
        assertTrue(plan.hasWork());
    }

    @Test
    void identicalContentNeedsNoTransfer() throws IOException {
        byte[] content = "同样内容".getBytes(StandardCharsets.UTF_8);
        write("a.txt", content);
        SyncPlan plan = SyncPlanner.plan(manifest("rev-1", fileEntry("a.txt", content)), localRoot, Map.of());

        assertTrue(plan.downloads().isEmpty());
        assertEquals(List.of("a.txt"), plan.upToDate());
        assertEquals(SyncState.UP_TO_DATE, plan.state());
        assertFalse(plan.hasWork());
    }

    @Test
    void changedRemoteReusesOnlyIdenticalBlocksAtSameIndex() throws IOException {
        byte[] original = pattern(3 * BLOCK_BYTES, 1);
        byte[] updated = original.clone();
        // 只改中间那个块
        for (int i = BLOCK_BYTES; i < 2 * BLOCK_BYTES; i++) {
            updated[i] = (byte) (updated[i] ^ 0x5A);
        }
        write("big.bin", original);
        SyncPlan plan = SyncPlanner.plan(manifest("rev-2", fileEntry("big.bin", updated)), localRoot,
                Map.of("big.bin", baselineFor("big.bin", original)));

        assertEquals(1, plan.downloads().size());
        FilePlan download = plan.downloads().get(0);
        assertEquals(ContractRules.sha256(original), download.baseSha256(), "base 必须是当前本地内容");
        assertEquals(List.of(0, 2), download.reuseBlocks());
        assertTrue(plan.conflicts().isEmpty());
        assertEquals(SyncState.UPDATE_AVAILABLE, plan.state());
    }

    @Test
    void locallyModifiedFileIsConflictAndNeverOverwritten() throws IOException {
        byte[] baselineContent = pattern(1024, 2);
        byte[] userEdited = pattern(1024, 3);
        byte[] remoteContent = pattern(1024, 4);
        write("note.txt", userEdited);
        SyncPlan plan = SyncPlanner.plan(manifest("rev-2", fileEntry("note.txt", remoteContent)), localRoot,
                Map.of("note.txt", baselineFor("note.txt", baselineContent)));

        assertTrue(plan.downloads().isEmpty(), "冲突文件不得进入下载计划");
        assertEquals(1, plan.conflicts().size());
        assertEquals(SyncConflict.Reason.LOCAL_MODIFIED, plan.conflicts().get(0).reason());
        assertEquals(SyncState.CONFLICT, plan.state());
        assertTrue(Files.isRegularFile(localRoot.resolve("note.txt")), "本地文件必须保留");
    }

    @Test
    void missingLocalFileIsFullRestore() throws IOException {
        byte[] content = pattern(2048, 5);
        SyncPlan plan = SyncPlanner.plan(manifest("rev-3", fileEntry("lost.bin", content)), localRoot,
                Map.of("lost.bin", baselineFor("lost.bin", content)));

        assertEquals(1, plan.downloads().size());
        assertNull(plan.downloads().get(0).baseSha256());
        assertTrue(plan.downloads().get(0).reuseBlocks().isEmpty());
        assertTrue(plan.conflicts().isEmpty());
    }

    @Test
    void existingDifferentContentWithoutBaselineIsConflict() throws IOException {
        write("old.txt", "本地旧文件".getBytes(StandardCharsets.UTF_8));
        SyncPlan plan = SyncPlanner.plan(manifest("rev-1", fileEntry("old.txt", "远端新文件".getBytes(StandardCharsets.UTF_8))),
                localRoot, Map.of());

        assertTrue(plan.downloads().isEmpty());
        assertEquals(SyncConflict.Reason.LOCAL_DIFFERS_WITHOUT_BASELINE, plan.conflicts().get(0).reason());
        assertEquals(SyncState.CONFLICT, plan.state());
    }

    @Test
    void remoteDeletionOnlyHintsAndKeepsLocalCopy() throws IOException {
        write("keep.txt", "保留我".getBytes(StandardCharsets.UTF_8));
        byte[] survivor = "还在".getBytes(StandardCharsets.UTF_8);
        write("survivor.txt", survivor);
        Map<String, SyncBaseline> baselines = Map.of(
                "keep.txt", baselineFor("keep.txt", "保留我".getBytes(StandardCharsets.UTF_8)),
                "survivor.txt", baselineFor("survivor.txt", survivor));

        SyncPlan plan = SyncPlanner.plan(manifest("rev-9", fileEntry("survivor.txt", survivor)), localRoot, baselines);

        assertEquals(List.of("keep.txt"), plan.remoteDeleted());
        assertTrue(plan.downloads().isEmpty());
        assertTrue(Files.isRegularFile(localRoot.resolve("keep.txt")), "远端删除时本地副本必须保留");
        assertEquals(SyncState.UPDATE_AVAILABLE, plan.state(), "删除提示需要让用户看到");
        assertEquals(List.of("survivor.txt"), plan.upToDate());
    }

    @Test
    void fileDirectoryTypeMismatchIsConflict() throws IOException {
        Files.createDirectories(localRoot.resolve("x"));
        write("y", "本地是文件".getBytes(StandardCharsets.UTF_8));

        SyncPlan plan = SyncPlanner.plan(manifest("rev-1", fileEntry("x", pattern(16, 6)),
                dirEntry("y")), localRoot, Map.of());

        assertEquals(2, plan.conflicts().size());
        assertTrue(plan.conflicts().stream().allMatch(c -> c.reason() == SyncConflict.Reason.TYPE_MISMATCH));
        assertTrue(plan.downloads().isEmpty());
        assertTrue(plan.directories().isEmpty());
    }

    @Test
    void shiftedContentFallsBackToFullDownload() throws IOException {
        byte[] original = pattern(2 * BLOCK_BYTES, 7);
        byte[] shifted = new byte[2 * BLOCK_BYTES];
        shifted[0] = (byte) 0xFF;
        System.arraycopy(original, 0, shifted, 1, original.length - 1);
        write("shift.bin", original);

        SyncPlan plan = SyncPlanner.plan(manifest("rev-2", fileEntry("shift.bin", shifted)), localRoot,
                Map.of("shift.bin", baselineFor("shift.bin", original)));

        FilePlan download = plan.downloads().get(0);
        assertEquals(ContractRules.sha256(original), download.baseSha256());
        assertTrue(download.reuseBlocks().isEmpty(), "偏移后同索引块哈希不同，应允许退化为全量");
    }

    @Test
    void planCarriesRemoteRevision() {
        SyncPlan plan = SyncPlanner.plan(manifest("revision-2026", fileEntry("a", pattern(8, 9))), localRoot, Map.of());
        assertEquals("revision-2026", plan.revision());
        assertNotNull(plan.downloads().get(0));
    }

    @Test
    void emptyManifestWithNoBaselineIsUpToDate() {
        SyncPlan plan = SyncPlanner.plan(manifest("rev-0"), localRoot, Map.of());
        assertEquals(SyncState.UP_TO_DATE, plan.state());
        assertTrue(plan.downloads().isEmpty());
        assertTrue(plan.conflicts().isEmpty());
    }
}
