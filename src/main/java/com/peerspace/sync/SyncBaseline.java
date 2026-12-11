package com.peerspace.sync;

import java.util.List;

/**
 * 单个文件上一次成功同步的基线（AGENTS.md 7.1 的 {@code sync.baselines}）。
 *
 * <p>只有在文件真正按某次清单落盘并校验哈希成功后，才允许更新该文件的基线；
 * 远端删除后仍保留基线，以便同一路径重新发布时区分"本地修改"与"远端恢复"。
 *
 * @param path        相对订阅根的路径（用 {@code /} 分隔）
 * @param sha256      文件内容哈希（小写 64 位十六进制）
 * @param size        字节数
 * @param blockHashes 固定 1 MiB 块的哈希，索引从 0 开始
 */
public record SyncBaseline(String path, String sha256, long size, List<String> blockHashes) {

    public SyncBaseline {
        blockHashes = blockHashes == null ? List.of() : List.copyOf(blockHashes);
    }
}
