# PeerSpace contract baseline 1.1.0

本包替代 V1.0，F01–F29 不变，网络协议仍为 v1。是统一开发基线，不是完整应用。

1. 组长先阅读 `docs/leader-A-start.md` 和 `AGENTS.md`，在 JDK 21 + Maven 环境实际执行 `mvn clean test`，包括新加的 SQLite JDBC 中文路径探针。核对后提交唯一 Git 仓库 main。四人 clone 同一仓库、核验环境、完成 TCP 预检；M0 通过再建立 `contract-v1.1.0` 标签并开业务分支。
2. 四人按 AGENTS.md 路径所有权开发，公共接口只允许经批准修改；每次 PR 通过 Windows CI（可用时）、本地测试和人工审查。
3. M1 最早完成 A/B 基础连接+单文件传输即合并真实联调；暂缺模块只可在 test 中用替身。
4. 工厂及 Main 实现后才运行 `mvn javafx:run`。本基线尚无生产业务实现、UI 或数据库实现。

公共契约位于 `src/main/java/com/peerspace/contract/`，协议夹具见 `docs/contract-wire-fixtures.json`，验证局限见 `docs/contract-verification.md`。
