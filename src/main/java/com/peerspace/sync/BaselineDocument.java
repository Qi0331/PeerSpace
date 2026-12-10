package com.peerspace.sync;

import java.util.List;

/**
 * {@code sync.baselines} 命名空间的持久化形态（AGENTS.md 7.1，所有者 C）。
 *
 * <p>一个订阅一条记录：{@code revision} 是生成这些基线时对应的远端清单 revision，
 * {@code files} 是每个已成功落盘并校验过的文件基线。远端删除的文件会从 {@code files} 移除，
 * 但调用方必须先完成差异提示（删除不清除本地副本）。
 *
 * @param revision 最近一次成功同步对应的远端清单 revision
 * @param files    文件基线
 */
public record BaselineDocument(String revision, List<SyncBaseline> files) {

    public BaselineDocument {
        files = files == null ? List.of() : List.copyOf(files);
    }
}
