package com.peerspace.sync;

/**
 * 同步计划中的冲突项。冲突一律保留本地文件、绝不覆盖，由用户自行改名或移动后重新同步
 * （AGENTS.md 5.4.4：不实现合并编辑器或一键强制覆盖）。
 *
 * @param path   相对订阅根的路径
 * @param reason 冲突原因
 * @param detail 面向用户的中文说明
 */
public record SyncConflict(String path, Reason reason, String detail) {

    public enum Reason {
        /** 本地内容与基线不一致，说明用户自己改过该文件。 */
        LOCAL_MODIFIED,
        /** 没有基线，但本地已有同名且内容不同的文件（首次订阅的既有内容）。 */
        LOCAL_DIFFERS_WITHOUT_BASELINE,
        /** 远端是文件而本地是目录，或反过来。 */
        TYPE_MISMATCH,
        /** 本地文件无法读取或超过单文件上限，无法比较。 */
        LOCAL_UNREADABLE
    }
}
