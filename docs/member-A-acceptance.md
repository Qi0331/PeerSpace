# PeerSpace 团队验收矩阵与集成准备

本表基于当前 `draft/a-network` 的实际源码。状态只表示当前证据，不表示全项目验收。

| 功能 | 主责 | 验收场景与前置条件 | 当前证据 | 状态 | 后续负责人 |
|---|---|---|---|---|---|
| F01 | A | 两台以上真实电脑 UDP 发现，6 秒离线 | `DiscoveryTest`、`PeerDirectoryTest`；无真实跨电脑证据 | 已实现，待真实环境 | A/全组 |
| F02 | A | 手动 IPv4 连接并核对 HELLO UUID | `NetworkNodeTest` 双实例 Socket | 已测试回环，待双机 | A |
| F03 | B，A 界面 | 多文件发送、接收审批、终态 | Quick 调用 `TransferService.send/await`；B 真实实现未提供 | 等待 B | B/A |
| F04 | B | 目录递归、空目录和相对结构 | A 未实现传输业务 | 等待 B | B |
| F05 | A | 中文、链接、代码、审批接受/拒绝/超时、重启 | `NetworkNodeTest`、`TextServiceTest`、历史替身 | 已实现，待真实 C/D | A/C/D |
| F06 | A | 文件/文件夹选择和拖入 | FXML 加载及控制器多目标测试；实际人工拖入未做 | 已实现，待 GUI | A |
| F07 | A+B | 设备×路径独立任务、单任务失败不影响其他 | `PageLoadTest` 验证 2×2 提交 | 已测试替身，待 B | A/B |
| F08 | B | 进度、有效字节和速率 | A 未实现 | 等待 B | B |
| F09 | B | 并发上限 | A 设置范围 1–4；真实传输未提供 | 等待 B | B |
| F10 | B | 暂停、继续、取消 | A 仅提供 RPC 通用路由 | 等待 B | B |
| F11 | B | 断网块恢复 | A 仅提供连接和超时 | 等待 B | B |
| F12 | B | SHA-256 完整性 | A 测试 handler 验证块 SHA-256；完整文件未传输 | 等待 B | B |
| F13 | D | 发布文件 | D 未上传 | 等待 D | D |
| F14 | D | 发布文件夹 | D 未上传 | 等待 D | D |
| F15 | D | 浏览共享元数据 | D 未上传 | 等待 D | D |
| F16 | D+B | 授权后下载 | D/B 未上传 | 等待 D/B | D/B |
| F17 | C+B | 首次订阅完整同步 | C/B 未上传 | 等待 C/B | C/B |
| F18 | C+B | 新增、修改、删除检测 | C/B 未上传 | 等待 C/B | C/B |
| F19 | C | 自动和手动同步 | C 未上传 | 等待 C | C |
| F20 | C | 未变化文件不传输 | C/B 未上传 | 等待 C/B | C/B |
| F21 | C+B | 增量块复用 | C/B 未上传 | 等待 C/B | C/B |
| F22 | C+B | 本地冲突不覆盖 | C/B 未上传 | 等待 C/B | C/B |
| F23 | D | PNG/JPG 本地和远程预览 | D 未上传 | 等待 D | D |
| F24 | D | 有界 UTF-8 文本预览 | D 未上传 | 等待 D | D |
| F25 | D | 元数据展示 | D 未上传 | 等待 D | D |
| F26 | C，各模块写入 | 重启后查询文件、文本、同步历史 | A 文本历史调用已实现；C StateStore 未上传 | A 部分完成 | A/C/B/D |
| F27 | C | 文件名、设备名、文本搜索 | C 未上传 | 等待 C | C |
| F28 | A | 名称、目录、并发数、自动同步持久化 | `NetworkNodeTest`、`SettingsController`、目录校验 | 已实现，待真实 C |
| F29 | C | SQLite JDBC 本地持久化 | `EnvironmentSmokeTest` 只验证环境；C Persistence 未上传 | 等待 C | C |

## 建议联调顺序

1. M0：四人统一 JDK 21、Maven、基线 SHA；至少两台电脑 TCP 预检；暂不创建正式标签。
2. M1-early：B 注册 `GET_MANIFEST`/`GET_BLOCK` 和 OFFER resolver，C 提供真实 StateStore 或测试替身，D 提供接受审批替身；执行 A+B 单文件 SHA-256 双端测试。
3. M2：接入 C 的 Persistence、D 的 Approval/Share/Preview，再验证文本、设置、授权下载和重启恢复。
4. M3：所有工厂齐全后在独立集成分支组装唯一 `Main`，执行四设备、断网、重启、并发和关闭测试。

## A 侧时序

```mermaid
sequenceDiagram
    participant Q as QuickController
    participant D as DeviceService
    participant N as NetworkNode
    participant T as TcpTransport
    participant R as Remote Peer
    Q->>D: sendText(peer, text)
    D->>N: bounded text executor
    N->>R: HELLO
    R-->>N: Hello(id,name,port)
    N->>T: TEXT_OFFER / TEXT_STATUS
    T->>R: framed JSON RPC
    R-->>T: PENDING / ACCEPTED / REJECTED
    T-->>N: DecisionReply
    N-->>Q: CompletionStage<Boolean>
```

## 需要组长处理

- 2026-12-11 已实际获取 `feat/b-transfer`（`b340a883`）、`feat/c-sync-db`（`1a3b6be2`）、`feat/d-share-ui`（`f0838052`）和 PR #1；公共契约、POM 与 CI 文件在四个分支均与 `main` 一致，未发现未批准的契约变化。
- 四个分支已在独立 worktree 合并且无冲突；全工程测试最初因 JavaFX 工具包单例出现 1 个错误、2 个跳过，已由 A 的 `pom.xml` 测试隔离修复。
- 确认四人 M0 证据后再创建 `contract-v1.1.0`，并从已批准基线建立正式 `feat/a-network`。
- B/C/D 工厂齐全后，按 `AGENTS.md` 3.2 接入正式 `Main`，不要把测试替身带入生产。
- 本表状态仍未把同机回环、测试替身或单机 SQLite 当作真实双机/四机验收。
