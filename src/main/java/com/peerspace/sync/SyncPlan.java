package com.peerspace.sync;

import com.peerspace.contract.Contracts.FilePlan;
import com.peerspace.contract.Contracts.SyncState;
import java.util.List;

/**
 * 一次订阅比较的不可变结果：比较远端清单、本地实际内容与上次基线后得出的下载计划。
 *
 * <p>该对象只描述"应该做什么"，不执行任何 I/O；真正的传输由 B 的
 * {@code TransferService.download} 完成（receiver pull 模型）。
 *
 * @param revision      生成计划时对应的远端清单 revision；执行前若远端 revision 已变，必须重新计划
 * @param downloads     需要下载的文件计划（{@code baseSha256}/{@code reuseBlocks} 已填好）
 * @param directories   需要创建的目录（含空目录），相对路径
 * @param upToDate      本地内容已与远端一致、无需传输的路径
 * @param conflicts     必须保留本地文件的冲突项
 * @param remoteDeleted 远端已删除、但本地保留副本的路径（仅提示，不自动删除）
 */
public record SyncPlan(String revision, List<FilePlan> downloads, List<String> directories,
        List<String> upToDate, List<SyncConflict> conflicts, List<String> remoteDeleted) {

    public SyncPlan {
        downloads = downloads == null ? List.of() : List.copyOf(downloads);
        directories = directories == null ? List.of() : List.copyOf(directories);
        upToDate = upToDate == null ? List.of() : List.copyOf(upToDate);
        conflicts = conflicts == null ? List.of() : List.copyOf(conflicts);
        remoteDeleted = remoteDeleted == null ? List.of() : List.copyOf(remoteDeleted);
    }

    /**
     * 由计划内容推导订阅状态（AGENTS.md 5.4.7）。
     * 冲突优先；有待办变化（下载/建目录/删除提示）即 UPDATE_AVAILABLE；否则 UP_TO_DATE。
     */
    public SyncState state() {
        if (!conflicts.isEmpty()) {
            return SyncState.CONFLICT;
        }
        if (!downloads.isEmpty() || !directories.isEmpty() || !remoteDeleted.isEmpty()) {
            return SyncState.UPDATE_AVAILABLE;
        }
        return SyncState.UP_TO_DATE;
    }

    public boolean hasWork() {
        return !downloads.isEmpty() || !directories.isEmpty();
    }
}
