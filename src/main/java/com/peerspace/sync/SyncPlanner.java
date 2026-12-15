package com.peerspace.sync;

import static com.peerspace.contract.Contracts.BLOCK_BYTES;
import static com.peerspace.contract.Contracts.EntryKind;
import static com.peerspace.contract.Contracts.Manifest;
import static com.peerspace.contract.Contracts.MAX_FILE_BYTES;

import com.peerspace.contract.ContractRules;
import com.peerspace.contract.Contracts.Entry;
import com.peerspace.contract.Contracts.FilePlan;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.DigestException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * 单向文件夹订阅的差异计划算法（F17/F20/F21/F22，成员 C）。
 *
 * <p>比较三方：<b>远端清单</b>（唯一权威）、<b>本地实际内容</b>（现算 SHA-256 与块哈希）、
 * <b>上次成功同步的基线</b>。规则严格按 AGENTS.md 5.4：
 * <ol>
 *   <li>远端新增且本地不存在 → 全量下载（{@code baseSha256 = null}）。</li>
 *   <li>本地哈希等于远端哈希 → 不传。</li>
 *   <li>本地仍等于基线、只有远端变化 → 复用同索引相同块，其余重传。</li>
 *   <li>本地副本缺失（有基线）→ 全量恢复。</li>
 *   <li>本地内容 ≠ 基线（用户自己改过）→ 冲突，保留本地，不覆盖。</li>
 *   <li>没有基线但本地已有不同内容 → 冲突。</li>
 *   <li>远端删除 → 只给提示，保留本地副本，不自动删除。</li>
 *   <li>文件/目录类型冲突 → 冲突。</li>
 * </ol>
 *
 * <p>只做相同索引的块比较，不实现滚动哈希；索引错位时自然退化为全量（AGENTS.md 5.4.5）。
 * 本类不做任何网络与写盘操作，也不修改基线——基线只由调用方在文件真正落盘校验后更新。
 */
public final class SyncPlanner {

    private SyncPlanner() {}

    public static SyncPlan plan(Manifest remote, Path localRoot, Map<String, SyncBaseline> baseline) {
        if (remote == null) {
            throw new IllegalArgumentException("remote manifest 不能为 null");
        }
        if (localRoot == null) {
            throw new IllegalArgumentException("localRoot 不能为 null");
        }
        Map<String, SyncBaseline> known = baseline == null ? Map.of() : baseline;
        Path root = localRoot.toAbsolutePath().normalize();

        List<FilePlan> downloads = new ArrayList<>();
        Set<String> directories = new TreeSet<>();
        List<String> upToDate = new ArrayList<>();
        List<SyncConflict> conflicts = new ArrayList<>();
        Map<String, Entry> remoteFiles = new HashMap<>();

        for (Entry entry : remote.entries()) {
            ContractRules.requireRelativePath(entry.path());
            Path local = root.resolve(entry.path());
            if (entry.kind() == EntryKind.DIRECTORY) {
                if (Files.isRegularFile(local, LinkOption.NOFOLLOW_LINKS)) {
                    conflicts.add(new SyncConflict(entry.path(), SyncConflict.Reason.TYPE_MISMATCH,
                            "远端是目录，本地同名项是文件；已保留本地文件"));
                } else if (!Files.isDirectory(local, LinkOption.NOFOLLOW_LINKS)) {
                    directories.add(entry.path());
                }
                continue;
            }
            remoteFiles.put(entry.path(), entry);
            if (Files.isDirectory(local, LinkOption.NOFOLLOW_LINKS)) {
                conflicts.add(new SyncConflict(entry.path(), SyncConflict.Reason.TYPE_MISMATCH,
                        "远端是文件，本地同名项是目录；已保留本地目录"));
                continue;
            }
            SyncBaseline previous = known.get(entry.path());
            if (!Files.isRegularFile(local, LinkOption.NOFOLLOW_LINKS)) {
                // 本地不存在：首次新增或删除后恢复，都按全量下载（目标必须不存在）。
                downloads.add(new FilePlan(entry.path(), entry.path(), null, List.of()));
                continue;
            }
            Optional<LocalContent> content = inspect(local);
            if (content.isEmpty()) {
                conflicts.add(new SyncConflict(entry.path(), SyncConflict.Reason.LOCAL_UNREADABLE,
                        "本地文件无法读取或超过单文件上限，无法比较；未改动本地文件"));
                continue;
            }
            LocalContent localContent = content.get();
            if (localContent.sha256().equals(entry.sha256())) {
                upToDate.add(entry.path());
                continue;
            }
            if (previous == null) {
                conflicts.add(new SyncConflict(entry.path(), SyncConflict.Reason.LOCAL_DIFFERS_WITHOUT_BASELINE,
                        "本地已存在同名但内容不同的文件，且没有同步基线；未覆盖，请先改名或移动本地文件"));
                continue;
            }
            if (!previous.sha256().equals(localContent.sha256())) {
                conflicts.add(new SyncConflict(entry.path(), SyncConflict.Reason.LOCAL_MODIFIED,
                        "本地文件在上次同步后被修改；未覆盖，请先改名或移动本地文件再重新同步"));
                continue;
            }
            // 本地与基线一致，仅远端变化：按相同索引比较块哈希生成复用计划。
            downloads.add(new FilePlan(entry.path(), entry.path(), localContent.sha256(),
                    reusableBlocks(entry.blockHashes(), localContent.blockHashes())));
        }

        // 基线里有、远端已没有 → 仅提示，保留本地副本；基线不在这里清除。
        List<String> remoteDeleted = new ArrayList<>();
        for (String path : new TreeSet<>(known.keySet())) {
            if (!remoteFiles.containsKey(path) && !isRemoteDirectory(remote, path)) {
                remoteDeleted.add(path);
            }
        }

        downloads.sort(Comparator.comparing(FilePlan::remotePath));
        upToDate.sort(Comparator.naturalOrder());
        conflicts.sort(Comparator.comparing(SyncConflict::path));
        return new SyncPlan(remote.revision(), downloads, new ArrayList<>(directories), upToDate, conflicts,
                remoteDeleted);
    }

    private static boolean isRemoteDirectory(Manifest remote, String path) {
        return remote.entries().stream()
                .anyMatch(e -> e.kind() == EntryKind.DIRECTORY && e.path().equals(path));
    }

    /** 只复用同索引且哈希完全相同的块；升序去重。 */
    private static List<Integer> reusableBlocks(List<String> remoteBlocks, List<String> localBlocks) {
        int limit = Math.min(remoteBlocks.size(), localBlocks.size());
        List<Integer> reuse = new ArrayList<>();
        for (int index = 0; index < limit; index++) {
            if (remoteBlocks.get(index).equals(localBlocks.get(index))) {
                reuse.add(index);
            }
        }
        return List.copyOf(reuse);
    }

    /** 一次流式读取同时算出整文件 SHA-256 与固定块哈希，避免为大文件重复读盘。 */
    private static Optional<LocalContent> inspect(Path file) {
        long size;
        try {
            size = Files.size(file);
        } catch (IOException e) {
            return Optional.empty();
        }
        if (size > MAX_FILE_BYTES) {
            return Optional.empty();
        }
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest fileDigest = MessageDigest.getInstance("SHA-256");
            MessageDigest blockDigest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[BLOCK_BYTES];
            List<String> blocks = new ArrayList<>();
            long total = 0;
            while (total < size) {
                int read = in.readNBytes(buffer, 0, BLOCK_BYTES);
                if (read <= 0) {
                    break;
                }
                blockDigest.update(buffer, 0, read);
                blocks.add(HexFormat.of().formatHex(blockDigest.digest()));
                fileDigest.update(buffer, 0, read);
                total += read;
            }
            return Optional.of(new LocalContent(HexFormat.of().formatHex(fileDigest.digest()),
                    List.copyOf(blocks), total));
        } catch (IOException e) {
            return Optional.empty();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 缺少 SHA-256", e);
        }
    }

    private record LocalContent(String sha256, List<String> blockHashes, long size) {}
}
