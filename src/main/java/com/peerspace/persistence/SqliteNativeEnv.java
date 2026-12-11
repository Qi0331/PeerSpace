package com.peerspace.persistence;

import com.peerspace.contract.Contracts.StoreFailure;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/**
 * sqlite-jdbc 原生库解压目录的启动前检查（AGENTS.md 7.2，C 负责）。
 *
 * <p>规则：
 * <ul>
 *   <li>已配置 {@code org.sqlite.tmpdir} 时优先尊重它，但验证绝对路径、可创建且可写；不合法直接报错。</li>
 *   <li>未配置时用默认 {@code java.io.tmpdir} 做真实写探针；可用则保持默认，不强制 C:\Temp。</li>
 *   <li>探针失败必须明确提示配置 ASCII 解压目录并重启 JVM，不能偷偷改用内存库或假成功。</li>
 * </ul>
 * 本类不修改目录 ACL、不改写全局 {@code java.io.tmpdir}。
 */
final class SqliteNativeEnv {

    static final String PROPERTY = "org.sqlite.tmpdir";

    private SqliteNativeEnv() {}

    /** 必须在 Class.forName("org.sqlite.JDBC") 或首次 getConnection 之前调用。 */
    static void prepare() {
        String configured = System.getProperty(PROPERTY);
        if (configured != null) {
            if (configured.isBlank()) {
                throw new StoreFailure("-D" + PROPERTY + " 为空：请指定一个绝对、可写的目录", null);
            }
            requireWritableDirectory(Path.of(configured));
            return;
        }
        String temporary = System.getProperty("java.io.tmpdir");
        if (temporary == null || temporary.isBlank()) {
            throw new StoreFailure("无法确定临时目录：请用 -D" + PROPERTY + "=<可写绝对目录> 指定后重启 JVM", null);
        }
        try {
            Path probe = Files.createTempFile(Path.of(temporary), "peerspace-sqlite-probe", ".tmp");
            Files.deleteIfExists(probe);
        } catch (IOException | RuntimeException e) {
            throw new StoreFailure("默认临时目录不可用（" + temporary + "）；SQLite 原生库无法解压。"
                    + "请用 -D" + PROPERTY + "=<你自己的可写 ASCII 目录> 后重启 JVM", e);
        }
    }

    private static void requireWritableDirectory(Path directory) {
        if (!directory.isAbsolute()) {
            throw new StoreFailure("-D" + PROPERTY + "=" + directory + " 必须是绝对路径", null);
        }
        Path normalized = directory.normalize();
        try {
            Files.createDirectories(normalized);
        } catch (IOException e) {
            throw new StoreFailure("-D" + PROPERTY + " 目录无法创建: " + normalized, e);
        }
        if (!Files.isDirectory(normalized, LinkOption.NOFOLLOW_LINKS)) {
            throw new StoreFailure("-D" + PROPERTY + " 不是目录: " + normalized, null);
        }
        try {
            Path probe = Files.createTempFile(normalized, "peerspace-sqlite-probe", ".tmp");
            Files.deleteIfExists(probe);
        } catch (IOException | RuntimeException e) {
            throw new StoreFailure("-D" + PROPERTY + " 目录不可写: " + normalized, e);
        }
    }
}
