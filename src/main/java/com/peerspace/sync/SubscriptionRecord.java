package com.peerspace.sync;

import com.peerspace.contract.Contracts.SyncState;
import java.util.UUID;

/**
 * {@code sync.subscriptions} 命名空间的持久化形态（AGENTS.md 7.1，所有者 C）。
 *
 * <p>JSON 字段即 record 组件名，全部为 String/boolean/long，不含 {@code Path}；
 * {@code sourceToken} 是敏感凭据，只存本地库，不打印、不入 Git、不上传。
 *
 * @param id             订阅 UUID
 * @param peerId         发布者设备 UUID
 * @param resourceId     被订阅的共享资源 UUID
 * @param sourceToken    D 授权得到的访问凭据
 * @param localRoot      本地订阅根目录（绝对路径字符串）
 * @param name           订阅显示名（取清单 rootName）
 * @param autoUpdate     是否自动同步
 * @param lastSyncAt     上次成功同步的 Unix 毫秒
 * @param state          最近一次已知状态
 * @param activeTaskId   当前进行中的下载任务 UUID（可为 null）
 * @param remoteRevision 最近一次比较的远端清单 revision
 */
public record SubscriptionRecord(UUID id, UUID peerId, UUID resourceId, String sourceToken, String localRoot,
        String name, boolean autoUpdate, long lastSyncAt, SyncState state, UUID activeTaskId, String remoteRevision) {
}
