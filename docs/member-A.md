# 成员 A 开发与联调记录

基线 `89fb63419cdcdad1a6e7e2bdfbd553f360308a4c`，本地分支 `draft/a-network`。本记录不能代替团队验收：其他成员机器和真实双机网络尚未验证，正式标签不存在。

## 职责与状态

A 负责网络、设备、文本、快速互传与设置页面、应用组装。当前网络和页面已实现并有局部测试：F01/F02 的发现和手动连接、F05 的文本审批、F06 的选择及拖入、F07 的一对多任务提交、F28 的设置；F03 文件任务调用 B 的 `TransferService.send`，F26 文本历史调用 C 的 `StateStore.upsertHistory`。真实 B/C/D 集成和跨电脑 F01 尚未验收；实际拖放、文件选择、长时间运行和完整人工交互尚未验证。

## 类与数据流

- `NetworkModule.create` 构造 `NetworkNode`；构造阶段注册 HELLO/TEXT_OFFER/TEXT_STATUS，`start` 才监听。其他 Op 由 B/D 注册到 `router()`，A 不实现其业务。
- `JsonCodec` 使用 Gson `serializeNulls`，拒绝 Path 编码；严格解析单个对象并拒绝重复字段和过深嵌套。`Envelopes` 构造/验证信封及关联 ID；`Frames` 处理 4 字节大端长度、UTF-8 JSON 和原始负载，读取前限制 JSON 8 MiB、payload 1 MiB，使用 `readFully` 处理分段。
- `TcpTransport` 每次调用创建一个 Socket、一问一答后关闭。连接超时 3 秒，普通读取 15 秒，GET_MANIFEST 读取 120 秒。服务器有 8 个 worker 和 32 个排队连接，客户端最多 40 个并发连接；关闭时关闭监听器和跟踪的 Socket。`Router` 使用 `putIfAbsent` 防止同一 Op 重复注册；`SourceRegistryImpl` 只分派 resolver，不直接打开路径。
- `Discovery` 每 2 秒向可用 IPv4 广播地址发送，最多 2 KiB；解析使用数据报源地址，忽略自己和非法版本。`PeerDirectory` 以单调时钟跟踪活动，6 秒后返回离线；快照是不可变列表。`NetworkNode.connect` 执行 HELLO 并保存手动端点，定期重试时核对 UUID。UUID/昵称不是密码学认证；仅面向可信局域网，不提供加密或防监听。
- `TextService` 用业务 UUID 查重，接收方保存 PENDING 后异步调用 `ApprovalService`，默认 60 秒过期；重复相同请求返回原状态，参数冲突拒绝。发送方轮询并写入发送历史。重启将未确认的接收请求标记 REJECTED、发送请求标记 FAILED，并重放终态历史以修复跨写入中断；迟到审批不能逆转终态。文本只作为字符串，不执行或打开。
- `QuickController` 使用 `AppContext`，每个设备与源路径调用一次 B 的 `send`，UUID 仅表示已提交，调用 `await` 获取终态；文本调用 `sendText`。`SettingsController` 调用 `settings`/`updateSettings`。FXML 由调用方提供 controller factory 注入 AppContext；耗时工作离开 FX 线程，结果通过 `Platform.runLater` 更新。
- `StartupOptions` 验证启动参数；`DataDirectory.open` 创建目录并持有文件锁直至关闭；`ResourceScope` 逆序释放已注册资源并保留异常链；`SqliteEnvironment` 检查显式配置的 native 临时目录是否绝对且可写。这些辅助类尚未接到正式入口。

## A 的 StateStore 数据

私有 JSON 使用 Gson，绝对路径仅存本地 `net.settings`。`net.identity/self` 为 `{"id":"设备UUID"}`。`net.settings/self` 为 `{"deviceName":"名称","downloadDir":"本地绝对路径","parallelism":2,"autoSyncDefault":false}`。`net.manual/<设备UUID>` 为 `{"id":"设备UUID","name":"名称","host":"IPv4","port":45455}`。`net.text/<业务UUID>` 为 `{"id":"业务UUID","peerId":"设备UUID","peerName":"名称","text":"内容","direction":"SEND或RECEIVE","state":"PENDING、ACCEPTED、REJECTED或FAILED","time":毫秒}`。数据库操作由 C 的接口负责；存储失败不伪造成功。由于接口约定文本业务 UUID 为 key，极端情况下不同设备使用相同 UUID 会被当作冲突拒绝。

## 线程与恢复

TCP 服务端采用有界线程池；设备任务使用 4 线程、64 队列，审批完成由单线程调度器异步写入。发送文本的轮询占用一个设备任务线程，最长约 60 秒，因此大量同时等待审批时其他设备任务可能排队，需在压力联调中评估。同步 StateStore 调用发生在后台工作线程或构造/恢复线程，正式组装必须确保构造和恢复不在 FX 线程。`close` 关闭调度、发现、TCP、任务执行器，等待中的阶段以异常完成。文本记录和历史不是同一事务，重启时通过 upsert 对账；存储持续失败会记录错误并影响结果。

## 接口集成与真实设备步骤

1. B 注册 OFFER、OFFER_STATUS、TRANSFER_CONTROL、GET_MANIFEST、GET_BLOCK 和 OFFER resolver；D 注册 LIST_SHARES、ACCESS_REQUEST、ACCESS_STATUS、PREVIEW 和 SHARE resolver。测试 handler 仅验证网络能力，不代表正式文件传输或授权。
2. 两台可信局域网电脑使用独立数据目录和端口，启动完整软件；观察 UDP 发现、断开 6 秒后离线、重新上线及手动 IPv4 连接，记录网卡、地址和实际结果。同机回环不是双机广播证据。
3. B 基础实现合入后，双端实际发送单文件，比较收发 SHA-256；检查拒绝、断网、重连、任务状态及文件落盘，再进行大文件、暂停/恢复测试。
4. C/D 提供真实 StateStore、审批与主窗口后，验证中文设置和文本重启恢复、审批拒绝及真实拖放。确保网络、文件、数据库工作在后台。

## 正式组装

目前无 `app.Main`，也没有 `mvn javafx:run` 的完整启动证据。需要 B `TransferModule`、C `PersistenceModule`/`SyncModule`、D `ShareModule`/`PreviewModule`/`ApprovalModule`/`MainView`。先按 AGENTS.md 7.2 核验 SQLite native 解压环境，再按 3.2 构造并注入；后台依次启动 shares、transfers、network、sync，FX 线程显示主窗口；退出依次关闭 sync、preview、shares、transfers、network、store。`ResourceScope` 只提供逆序机制，调用者仍须按规定顺序注册；`SqliteEnvironment` 不验证目录 ACL 或初始化驱动，必须由 C 完成其契约中的安全检查，完整组装尚未实现。

## 已验证与限制

Windows 11，Temurin JDK 21.0.12.1、Maven 3.9.11；默认 PATH 仍指 JDK 17，本轮在命令进程中临时将 JDK 21 放在 PATH 前。测试涵盖原有 7 项、夹具及分段帧、重复字段、两个回环端口的 HELLO/并发/二进制、15 秒读取超时、注册表、身份及设置恢复、文本批准/拒绝/幂等/过期及迟到回调、目录锁、FXML 实际加载及多目标提交。没有真实跨设备 UDP、实际文件传输、C 的 SQLite StateStore、D 审批窗口、完整 Main、GUI 拖放或 120 秒 GET_MANIFEST 超时的验收证据。测试中的 StateStore、审批和 B handler 仅在测试目录。最终命令结果以本轮实际构建报告为准。

2026-12-09 实际执行 `mvn -B -ntp clean test` 和 `mvn -B -ntp clean package`，两次均为 26 项、失败 0、错误 0、跳过 0；后者生成 `target/peerspace-1.1.0-SNAPSHOT.jar`。构建输出包含 SLF4J 无绑定警告和 JavaFX classpath 配置警告；这不等于完整桌面软件已启动。

## 2026-12-10 最新状态检查

- 当前分支：`draft/a-network`；检查前工作区干净。
- 报告更新前的本地提交：`8fee7adaa0f674b6c738cfbd3adc0607b7b901da`；报告提交后的最终 SHA 以 `git rev-parse HEAD` 实际输出为准。
- `main` 和 `origin/main` 仍为基线 `89fb63419cdcdad1a6e7e2bdfbd553f360308a4c`；未创建或修改正式标签。
- 使用 JDK 21.0.12.1 临时环境运行 `mvn -B -ntp clean test` 与 `mvn -B -ntp clean package`，均为 26 项通过、0 失败、0 错误、0 跳过；package 生成 `target/peerspace-1.1.0-SNAPSHOT.jar`。
- GitHub API 对 `Qi0331/PeerSpace` 返回 `visibility: public`。根据交付规则，本次没有推送 `draft/a-network`；远程查询也没有该分支。仓库必须先改为 private，再重新检查敏感文件和远程分支状态后才能推送。
- 只读敏感文件检查：已跟踪文件中未发现 `.env`、私钥、证书、数据库文件或真实凭据；源码中仅有测试用的字符串 `secret` 和文档中的占位 token。该检查不替代 GitHub 历史审计。

本次检查不能把团队 M0、真实双机 UDP、完整文件传输、B/C/D 工厂、正式 `Main` 或全范围 F01–F29 验收标记为完成。

## 2026-12-10 收尾加固

本轮审查发现并修复了两个 A 侧问题：

1. 文本发送的同步 HELLO、RPC 和审批轮询原先共用四线程设备执行器；现在使用独立的 2 线程、32 队列文本执行器，手动连接、设置更新和设备探测不会被审批等待长期占用。关闭时同时取消两个执行器，并让等待中的阶段异常结束。
2. 接收审批决定写入 `StateStore` 失败时，原实现可能继续保留内存 PENDING；现在记录持久化失败并返回 `IO_ERROR`，取消过期任务，后续重试会再次尝试保存，保存恢复后才返回终态。历史写入失败只记录警告，不把业务决定伪装成失败或成功。

新增回归覆盖：4 个并发 PENDING 文本请求不阻塞连接和设置、关闭取消文本任务、审批决定持久化失败及恢复重试。完整矩阵和 Mermaid 时序图见 [member-A-acceptance.md](member-A-acceptance.md)。本轮 `mvn test` 和 `mvn clean package` 均实际达到 28 项通过，package 成功生成 JAR。

本轮只修改 A 的 `NetworkNode`、`TextService` 及其测试和 A 文档；公共契约、协议字段、POM、数据库 schema、B/C/D 目录未修改。

本轮远程交付：代码验证提交 `b73e2779c425cb4f14d822b10e1ccb66aea28575` 已推送到 `origin/draft/a-network`；Draft PR 为 [Qi0331/PeerSpace#1](https://github.com/Qi0331/PeerSpace/pull/1)，目标 `main`，未合并。该提交的 GitHub Actions `PeerSpace build` 已完成并返回 `success`。本报告的后续文档提交 SHA 以 Git 实际输出为准。

## 学习与答辩

`Frames.read` 为什么不用一次 `read`？TCP 是字节流，分段不等于消息边界，先限制长度再 `readFully` 避免截断和按不可信长度无限分配。`TcpTransport` 的 `workers`、`sockets` 和 `outgoing` 分别限制服务器处理、跟踪关闭资源和限制客户端连接。`PeerDirectory` 使用单调时间，避免系统时钟调整影响离线判断。`TextService` 保存业务 UUID 与决定，解释为什么重试不会重复弹窗、为什么晚到回调不能改变终态；`StateStore.upsertHistory` 对跨步骤崩溃提供幂等对账。`SourceRegistryImpl` 体现接口和组合：B/D 各提供 resolver，网络层不拿任意路径。可能的答辩问题：TCP 分包如何处理？UUID 为什么不是认证？收到 PENDING 后为什么不能显示成功？文件任务 UUID 与完成状态有什么区别？关闭时如何释放 Socket 和线程？应结合源码与测试回答。

## 2026-12-11 集成前审查修复（A-01–A-07）

本轮由集成工程师在 `draft/a-network` 上重新审查 A 的真实源码，确认并修复以下问题；公共契约、协议字段、数据库 schema、B/C/D 目录未改动。

| 编号 | 问题 | 修复 |
|---|---|---|
| A-01 | 发送端固定 60 秒并按 45 秒截止轮询，早于接收端 60 秒审批窗口 | `TextService.send` 使用 `approvalTimeoutMillis + 一次普通读取超时余量`（默认 60+20 秒）作为发送窗口，最后一次 RPC 结束后再判定；HELLO 和网络异常仍按实际结果记录 |
| A-02 | 接收端历史写入失败只记警告，仍返回 ACCEPTED | `finish` 先写历史再写决策；任一失败都保留 PENDING 并返回 `IO_ERROR`，恢复后重试才返回终态 |
| A-03 | 决策持久化失败记录无界保留并占用待审批配额 | 失败决策进入有界 `failed` 表（最多 256），在审批超时后释放内存配额；持久记录仍为 PENDING，可继续重试；晚到回调仍不能逆转终态 |
| A-04 | 恢复失败决策前未校验来源设备和文本内容 | `offer`/`status` 先校验方向、设备 UUID 与文本，再重试决策；无效请求不再触发历史或决策写入 |
| A-05 | 过期设备只在查询时清理，长期无人查询会无界积累 | `PeerDirectory.observe` 顺带清理过期项，并设置 512 台上限，超限淘汰最旧记录 |
| A-06 | 设置页拒绝不存在但可创建的下载目录，与 `NetworkNode` 行为不一致 | 页面只要求绝对路径和“非文件”；目录创建及可写检查由 `NetworkNode.updateSettings` 完成并返回明确错误 |
| A-07 | Quick 页面用 commonPool 二次包装服务调用，`await` 占用线程，重复点击产生重复任务，页面卸载后仍更新控件 | 直接使用服务返回的 `CompletionStage`；对同一设备+路径的并发提交去重；移除 `await` 的阻塞包装；页面离开场景后忽略迟到回调 |

新增/扩展测试：发送端跨接收端审批窗口接受、窗口内超时、传输异常；历史写入失败不可伪装成功；失败决策配额释放；无效来源不写决策；过期设备清理与容量上限；设置页接受不存在目录；重复提交合并。

测试环境：Windows 11，Temurin JDK 21.0.12.1，Maven 3.9.11。2026-12-11 实际执行 `mvn -B -ntp clean test`：38 项，失败 0，错误 0，跳过 0，耗时 36 秒。`pom.xml` 现在为每个测试类启动独立 JVM，并默认启用 `peerspace.uiTest=true`，避免 JavaFX 工具包单例和 `Platform.exit()` 互相污染，也让 C 的页面测试不再默认跳过。

仍待完成：真实双机 UDP/TCP、GUI 人工操作、B/C/D 真实工厂联调、`app.Main` 组装、T01–T18 完整证据和 M0–M4 验收。本轮不创建标签，不宣布里程碑通过。
