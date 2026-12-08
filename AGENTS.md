# PeerSpace | 项目开发计划书与多 Agent 统一工程契约

**版本：1.1.0 · 需求冻结 · M0 验证通过后冻结基线并启动并行开发**  
**项目：基于局域网的跨设备文件共享与同步系统**  
**用途：四名开发者及其编程 Agent 的共同开发规范（非期末完成报告）**

> 本文件和同一基线提交中的 `src/main/java/com/peerspace/contract/` 是共同依据。每个 Agent 必须先读取它们，再开发被分配的模块。不要自行补充功能、重新选技术栈、复制公共 DTO 或实现另一套传输协议。规范不能替代实际集成测试；必须以同一个 Git 仓库和通过联调的提交为准。

## 0. 开工规则（所有人必读）

1. 组长 A 先在本地运行 `mvn clean test`（含真实 SQLite JDBC 环境探针），审阅变更并提交本包到唯一共享 Git 仓库的 `main`，邀请四人加入。四人确认 Java 21、Maven、公共契约、各自分工；CI（如可用）及四机 M0 环境预检通过后，A 才创建标签 `contract-v1.1.0`、记录提交 SHA 并通知三人开工。每人从该提交或其后已批准的 `main` 开分支。失败先修正，不得只发文档让 Agent 猜接口；禁止四个 Agent 分别生成四个完整工程。组长执行清单见 `docs/leader-A-start.md`。
2. 公共契约以 `Contracts.java` 的实际签名为准，`ContractRules.java` 为共享格式辅助代码。本文件定义业务行为和协议语义；若发现二者冲突，停止相关实现，提交契约变更请求，不能自行猜测。所有接口、枚举、字段名称、消息类型、路径和默认端口属于跨模块契约。
3. 每个 Agent 只写自己拥有的路径；公共契约、POM、应用组装由 A 管理。C 管理数据库实现及 schema；D 管理主界面和公共 CSS。跨模块需求以接口提出，不直接修改他人的代码。可先使用测试替身，不可把假实现当作正式功能。
4. 每个 Agent 开始前报告：角色、基线 commit SHA、负责 F 编号、允许写入的目录和依赖接口。结束时报告：新增/修改文件、实际运行的命令与结果、未测试项、契约变更请求及合并说明。
5. 老师的正式评分方案要求独立完成、禁止作弊，且明确成员贡献。各成员需理解并审查自己负责的实现、能够解释源码及技术难点；本文件不构成教师对 AI 代写的授权，AI 辅助方式须遵守课程规则，必要时向教师确认并如实说明。

## 1. 项目定位与冻结需求

PeerSpace 是日常使用的桌面效率工具；在可互通的局域网内发现设备、互传文件与文本、浏览主动发布的共享资源、单向订阅文件夹。优先 Windows，所有设备运行同一份程序；没有独立服务器、云账号、房主或全局协作状态。项目组为四人。功能只有下表 29 项；编号是后续 issue、测试、报告的追踪依据。

| ID | 模块 | 需求与最小验收行为 | 主责 |
|---|---|---|---|
| F01 | 快速互传 | UDP 自动发现在线设备，超时移除/标记离线 | A |
| F02 | 快速互传 | 手动输入 IPv4、TCP 端口进行 HELLO 握手 | A |
| F03 | 快速互传 | 一个或多个文件分别发送；接收者明确接受/拒绝 | B，A界面 |
| F04 | 快速互传 | 目录递归传输，保留相对结构及空目录 | B |
| F05 | 快速互传 | 纯文本（包括网址、代码），接收确认，历史中可复制 | A |
| F06 | 快速互传 | 拖入文件/目录并选择接收者 | A |
| F07 | 快速互传 | 一次选多台设备，生成各自独立任务 | A+B |
| F08 | 可靠传输 | 显示进度、有效字节数及当前网络速度 | B |
| F09 | 可靠传输 | 多个文件任务并发，遵守本机设置的上限 | B |
| F10 | 可靠传输 | 暂停、继续、取消；发送方和接收方可操作 | B |
| F11 | 可靠传输 | 断网后从已验证的块恢复，不从零重传 | B |
| F12 | 可靠传输 | 接收完毕后整文件 SHA-256 一致才落盘 | B |
| F13 | 资源共享 | 主动发布/取消发布单个文件 | D |
| F14 | 资源共享 | 主动发布/取消发布文件夹 | D |
| F15 | 资源共享 | 浏览附近在线设备发布的资源元数据 | D |
| F16 | 资源共享 | 访问须经发布者确认；获授权后直接下载 | D+B |
| F17 | 文件夹订阅 | 首次完整同步（含空目录），保存订阅及基准清单 | C+B |
| F18 | 文件夹订阅 | 自动发现源目录新增、修改和删除 | C+B |
| F19 | 文件夹订阅 | 支持自动更新与手动检查/更新 | C |
| F20 | 文件夹订阅 | 未变化文件不传输，只处理新增/修改文件 | C |
| F21 | 文件夹订阅 | 旧副本存在时仅请求不同块，验证重建文件 | C+B |
| F22 | 文件夹订阅 | 本地修改冲突不覆盖；发布者上线后重新检查 | C+B |
| F23 | 快速预览 | 本地与获授权的远程 PNG/JPG 预览 | D |
| F24 | 快速预览 | 文本/代码按 UTF-8 有界读取及等宽显示 | D |
| F25 | 快速预览 | 文件名、类型、大小、修改时间及来源 | D |
| F26 | 历史与设置 | 文件、文本、同步结果重启后可查询 | C，各模块写入 |
| F27 | 历史与设置 | 文件名、设备名、文本搜索 | C |
| F28 | 历史与设置 | 设备昵称、下载目录、并发数、默认自动同步设置 | A |
| F29 | 历史与设置 | SQLite + JDBC 本地持久化 | C |

**禁止扩展：** 不做独立工作空间、房间、团队成员、任务看板、独立收件箱、聊天、完整历史版本/恢复、复杂统计、双向同步、自动合并、注册账号、系统托盘、悬浮窗口、手机/Web、云服务、公网穿透、PDF/Office/音视频渲染。文本、链接、代码统一为纯文本；历史可复制。取消订阅/发布等操作是已确认功能的生命周期，不属于新模块。

课程依据：《Java 课程项目大作业考核评分方案》第1–3页：原则四人，Java 宿主语言、面向对象、推荐数据库和 GUI；评分考虑业务流程、技术深度、实用性、数据流畅、知识点覆盖、创新点。第10/11/17/18章课程材料分别对应 I/O、多线程、JDBC、TCP/UDP。项目设计覆盖十类知识点，实际得分与覆盖以代码和演示为准，不设虚构评分权重。

## 2. 全局技术与目录规范

- JDK 21；Maven 单模块，UTF-8；JavaFX 21.0.5 + FXML + CSS；Gson 2.11.0；SQLite JDBC 3.46.1.0；JUnit 5.11.3。版本是本方案选定的兼容性基线，不代表最新版本。以随包 `pom.xml` 为准，禁止自行升级/换库；不使用 `module-info.java`，采用 classpath 工程。
- 包名统一 `com.peerspace`。工程只允许一个应用入口 `com.peerspace.app.Main`。每台机器单独本地数据库，所有文件通过 TCP 直传；UDP 仅设备发现。
- 默认数据根目录 `${user.home}/.peerspace/`；数据库 `peerspace.db`；下载默认 `${user.home}/Downloads/PeerSpace/`，不存在则创建，失败必须提示。日志/临时文件留本地，不入 Git。设备 UUID 首次生成后持久保存，不因 IP 改变而变化。
- 启动参数（由 A 实现）：`--data-dir=绝对路径`、`--tcp-port=端口`、`--no-discovery`。默认 TCP 45455、UDP 45454。同机测试不同数据根、TCP 端口且关闭 UDP，手动连接 127.0.0.1。禁止同一数据目录并发启动两个实例。
- UI 状态读取用不可变快照；所有网络、哈希、数据库和文件操作离开 JavaFX 线程；UI 更新回到 FX 线程。异步接口返回 `CompletionStage`，不得在 FX 线程 `join/get`。
- Java 记录（record）用作公共 DTO；集合在跨线程发布前复制为不可变集合；本地 `Path` 不得直接进入网络 JSON。所有时间戳为 Unix 毫秒（long），字节数 long，块编号从 0 开始。公共接口失败以异常完成，不返回伪造成功。

### 2.1 目录与写入所有权

| 路径（相对仓库根） | 所有者 | 说明 |
|---|---|---|
| `AGENTS.md`, `pom.xml`, `.gitignore`, `README.md`, `docs/contract-*`, `docs/leader-A-start.md`, `.github/workflows/` | A | 契约、依赖、构建和启动 |
| `src/main/java/com/peerspace/contract/` | A（四人评审） | 冻结公共接口和协议 DTO |
| `src/main/java/com/peerspace/app/`, `network/` | A | 组装、网络、设备、文本、协议编解码 |
| `src/main/java/com/peerspace/transfer/` | B | 文件传输与断点、块服务 |
| `src/main/java/com/peerspace/sync/`, `persistence/` | C | 订阅算法、数据库 |
| `src/main/java/com/peerspace/resource/`, `preview/` | D | 发布、授权、预览 |
| `src/main/java/com/peerspace/ui/quick/`, `ui/settings/` | A | 快速互传、设置 |
| `src/main/java/com/peerspace/ui/transfer/` | B | 传输页面 |
| `src/main/java/com/peerspace/ui/sync/`, `ui/history/` | C | 订阅、历史页面 |
| `src/main/java/com/peerspace/ui/shell/`, `ui/resource/` | D | 主窗口、资源页面、全局确认弹窗 |
| `src/main/resources/fxml/quick/`, `fxml/settings/` | A | 各页面 FXML |
| `src/main/resources/fxml/transfer/` | B | 传输页面 FXML |
| `src/main/resources/fxml/sync/`, `fxml/history/` | C | 订阅、历史 FXML |
| `src/main/resources/fxml/shell/`, `fxml/resource/`, `css/`, `icons/` | D | 主窗口和统一样式 |
| `src/main/resources/db/` | C | 建表、迁移脚本 |
| `src/test/java/com/peerspace/<本模块包>/` | 对应模块 | 单元/契约测试；`integration/` 由 A 协调 |
| `docs/member-A.md` 至 `docs/member-D.md` | 各自 | 实现说明、测试证据、交付记录 |

不得直接依赖另一个模块的内部实现类。跨模块通过 `Contracts.*` 接口调用；唯一例外是 A 的 `app` 组装入口调用各模块公开工厂。禁止循环依赖和在公共接口中引入 JavaFX 控件、数据库 Connection、Socket 等实现细节。

## 3. 架构与共同 Java API

### 3.1 依赖方向

```text
JavaFX 各页（A/B/C/D） → AppContext 中的接口
 A Network ── 提供 RpcClient / RpcRouter / Codec / DeviceService
 B Transfer ── 依赖 A 的 RPC + C 的 StateStore + SourceRegistry
 C Sync ── 依赖 A 的 DeviceService + B 的 TransferService + D 的 ShareService
 D Share ── 依赖 A 的 RPC + B 的 TransferService.scan + C 的 StateStore
 D Preview ── 依赖 A 的 RPC + D 的共享授权/路径验证
 C Persistence ── 只实现 StateStore，不依赖业务实现
 A App ── 统一构造并注入，管理启动、关闭
```

B 不直接调用 D 的实现：A 创建 `SourceRegistry`，B 注册 OFFER 资源解析器，D 注册 SHARE 资源解析器；B 的 `GET_MANIFEST/GET_BLOCK` 通过注册表解析授权路径。这样 D 可以使用 B 的扫描能力而不会产生构造循环。没有全局同步数据库。

### 3.2 必须实现的工厂入口（精确签名）

下列是实现类的约定，均为 `public static`。工厂负责构造和注册 RPC handlers，不立即开启网络监听；测试可直接注入替身。类名和参数顺序不得自行调整。类型均来自 `Contracts.*`，`Path` 来自 `java.nio.file`。

```java
// A: com.peerspace.network.NetworkModule
Network create(StateStore store, ApprovalService approval,
               Path dataDir, int tcpPort, boolean discoveryEnabled);
// A: com.peerspace.network.SourceRegistryImpl
// public SourceRegistryImpl(); implements SourceRegistry
// B: com.peerspace.transfer.TransferModule
TransferService create(RpcClient rpc, RpcRouter router, Codec codec,
    DeviceService devices, SourceRegistry sources, StateStore store,
    ApprovalService approval, Path dataDir);
// C: com.peerspace.persistence.PersistenceModule
StateStore open(Path databasePath);
// D: com.peerspace.resource.ShareModule
ShareService create(RpcClient rpc, RpcRouter router, Codec codec,
    DeviceService devices, TransferService transfers, SourceRegistry sources,
    StateStore store, ApprovalService approval);
// D: com.peerspace.preview.PreviewModule
PreviewService create(RpcClient rpc, RpcRouter router, Codec codec,
    SourceRegistry sources);
// C: com.peerspace.sync.SyncModule
SyncService create(DeviceService devices, TransferService transfers,
    ShareService shares, Codec codec, StateStore store);
// D: com.peerspace.ui.shell.ApprovalModule (在 FX 线程构造)
ApprovalService create();
// D: com.peerspace.ui.shell.MainView (在 FX 线程调用)
void show(javafx.stage.Stage stage, AppContext context);
```

组装顺序：先按 7.2 核验 SQLite 本地库解压目录（A 配置启动环境，C 在 open 内负责初始化防护），再 C `PersistenceModule.open` → D `ApprovalModule.create` → A `NetworkModule.create` + `SourceRegistryImpl` → B `TransferModule.create` → D `ShareModule.create` → D `PreviewModule.create` → C `SyncModule.create` → 构造 `AppContext`。先 `shares.start()` 恢复发布及授权（工厂注册解析器，start 加载状态），再 `transfers.start()` 恢复持久化任务（暂不主动通信，未找到在线设备的任务保持 INTERRUPTED），然后 `network.start()`，最后 `sync.start()` 恢复订阅；未恢复完成的 handler 返回 BUSY，不接收新任务；后台启动完成再显示主界面。数据库和恢复工作不得阻塞 FX 线程，启动失败显示明确错误并关闭已初始化资源。关闭顺序：sync、preview、shares、transfers、network、store；取消后台调度、关闭 Socket/Executor、保存有效进度，最后关闭数据库。所有 `close()` 可重复调用并有界退出。

### 3.3 公共接口的行为约定

实际 Java 定义位于 `src/main/java/com/peerspace/contract/Contracts.java`，以下为必须遵守的调用语义。

| 接口 | 调用语义 |
|---|---|
| `Codec` | Gson 同一实例配置 `serializeNulls()`，字段名原样，枚举名原样、UUID 标准字符串、严格 JSON 对象；禁止序列化网络以外的本地 Path 类型；持久化 Path 用 String DTO |
| `RpcClient.call` | 同步阻塞方法，仅后台线程；成功返回 body JSON 与原始 payload；网络错误 IOException，远端错误 RpcFailure；调用方关闭/超时由 A 实现 |
| `RpcRouter.register` | 构造阶段每个 Op 恰好注册一次，重复注册立即失败；handler 在后台执行，不同步等待弹窗 |
| `SourceRegistry` | 一个 SourceKind 一个 resolver；未授权或不存在返回 empty；调用者转为 NOT_AUTHORIZED/NOT_FOUND，严禁通过任意绝对路径访问 |
| `ApprovalService.confirm` | 任意线程调用；D 将请求排队并在 FX 线程显示确认；明确允许 true，拒绝/关闭/超时 false；不阻塞 RPC worker；弹窗不显示秘密 token |
| `StateStore` | 同步、线程安全、短事务；仅后台调用；失败抛 StoreFailure，不能吞掉数据库异常 |
| `DeviceService.peers/find/settings/localId` | 非阻塞快照；peers 仅在线其他设备，find 按 UUID 返回当前可连接 endpoint；设置持久化并即时应用 |
| `DeviceService.connect/sendText/updateSettings` | 后台异步；connect 返回 HELLO 确认后的 Peer；sendText 返回最终接收结果（拒绝 false，通信异常 exceptional）；updateSettings 成功后生效 |
| `TransferService.send` | 每个源路径+接收设备一个任务；返回持久化并排队后的 UUID，不表示传完；向目标提交 OFFER |
| `TransferService.scan` | 本地目录/文件构建 Manifest，固定分块、SHA-256；不可读、超限、扫描期间文件变化需明确失败/重试 |
| `TransferService.manifest` | 向获授权的源请求当前清单，验证完整结构和 revision |
| `TransferService.download` | receiver 拉取模型；按 DownloadSpec 创建并持久化任务，返回 ID；重复相同 ID/spec 不创建第二任务，不同 spec 同 ID 报错 |
| `TransferService.await` | 返回指定任务最终状态；PAUSED/INTERRUPTED 非终态，未知 ID 异常；若任务已终态立刻返回；无需阻塞线程等待 |
| `TransferService.control` | 本地任务直接控制；QUICK 的发送端远程调用接收端；状态不合法则明确拒绝；取消是终态 |
| `TransferService.transfers` | 非阻塞不可变快照；包括发送和接收任务（不必加载全部历史） |
| `ShareService.publish/unpublish` | 异步发布单文件/目录；保存稳定资源 UUID、路径及元数据；取消发布撤销该资源所有访问凭据 |
| `ShareService.browse/authorize` | 查询远程资源列表；authorize 发起一次访问确认、轮询结果，批准后返回 SourceRef，否则异常完成；不得自动批准陌生设备 |
| `ShareService.localResources` | 本机主动发布资源的不可变快照，不含任意私有路径 |
| `SyncService.subscribe` | 授权后建立持久订阅，排队首次同步，返回订阅 ID；不代表首次同步已结束 |
| `SyncService.check/sync` | check 比较清单并更新状态；开启自动更新时可排队下载；sync 显式更新。每订阅同一时刻最多一个运行任务，重复触发合并 |
| `SyncService.setAutoUpdate/unsubscribe/subscriptions` | 设置持久化；取消订阅先取消相关运行任务再清除关系，保留文件；snapshots 非阻塞 |
| `PreviewService.local/remote` | 有界预览；失败降级为元数据或异常，UI 给出原因；远程使用已获授权的 SourceRef |

所有 handler 输入都要做非空、类型、长度、枚举、数值和路径校验，不能假设 Gson 构造的 record 已经合法。公共 DTO 中 `byte[]`、List、Map 等可变内容不跨线程共享可变引用。

## 4. 网络协议 v1（A 维护，B/C/D 必须复用）

### 4.1 设备发现和连接

UDP 45454，IPv4 局域网广播，每 2 秒发一次 UTF-8 JSON（不超过 2 KiB），内容如下。接收时忽略自己 UUID，使用实际 datagram 源 IP 而不是对方声称的 IP；6 秒无广播/成功 HELLO/RPC 则标记离线。手动连接保存 endpoint，可定期 HELLO（例如每 2 秒）保持在线；失败 6 秒后离线，不能仅根据最后一次发现永久在线。网卡多时广播到可用接口，手动连接作为发现失败备选。网络隔离时手动 IP 也无法解决。

```json
{"v":1,"type":"DISCOVERY","id":"00000000-0000-0000-0000-000000000001","name":"Laptop-A","port":45455}
```

TCP 默认 45455。每个 RPC 使用一个短连接、一问一答、关闭连接；不引入长连接心跳、推送总线或 UDP 文件传输。每个数据块一个请求，多个任务可并发；每个任务内部按顺序请求块。这是为了降低协议与断点实现复杂度，非极限吞吐方案。

### 4.2 帧格式与通用信封

请求和响应各由 `4 字节大端有符号 int JSON长度` + `N 字节 UTF-8 JSON` + `payloadLength 字节原始负载` 组成。读取必须 `readFully`，禁止依赖 `available()`、换行、TCP 包边界或一次 read 的长度。JSON 长度范围 1–8 MiB，payload 0–1 MiB；先验证长度再分配内存；请求 payloadLength 一律 0，成功响应仅 GET_BLOCK/PREVIEW 允许非零，其他响应为 0。每连接只处理一条请求。限制服务器同时打开的连接/worker/等待队列，读取超时后释放连接，拒绝超长或截断帧；禁止无限排队或按未验证的长度分配内存。无有效信封直接关闭，能解析 requestId 的错误按错误信封返回。连接超时 3 秒，普通读取超时 15 秒，GET_MANIFEST 可放宽至 120 秒；大量扫描时可 BUSY 后退避重试。线程池与排队必须有上限。

```json
{"v":1,"requestId":"00000000-0000-0000-0000-000000000010","op":"HELLO","fromId":"00000000-0000-0000-0000-000000000001","fromName":"Laptop-A","replyPort":45455,"payloadLength":0,"body":{}}
```

```json
{"v":1,"requestId":"00000000-0000-0000-0000-000000000010","ok":true,"error":null,"message":"","payloadLength":0,"body":{"id":"00000000-0000-0000-0000-000000000002","name":"Laptop-B","port":45455}}
```

错误示例：`{"v":1,"requestId":"…","ok":false,"error":"NOT_AUTHORIZED","message":"未获访问授权","payloadLength":0,"body":{}}`（省略号仅文档示意，真实 UUID 必须有效）。响应 requestId 必须等于请求 ID；错误码对应 `ErrorCode`。`RpcContext.remote.host` 由 TCP socket 源 IP 确定，`replyPort/fromId/fromName` 来自信封并校验；这些字段不是身份认证。成功的 HELLO 返回本机 ID/name/port；手动连接的目标身份以 HELLO 返回为准；后续重试按预期 UUID 确认设备，不能仅凭 IP 自动认定身份。所有消息名、JSON 字段名大小写固定。`body` 是 JSON 对象而不是双重编码的 JSON 字符串；内部 `bodyJson` 由 A 转换。示例和测试夹具见 `docs/contract-wire-fixtures.json`。

### 4.3 消息类型及处理权

| Op | 发送方 → 接收方 | 请求 body DTO | 成功 body DTO / payload | 处理人 |
|---|---|---|---|---|
| HELLO | 任意设备→目标 | Empty | Hello | A |
| TEXT_OFFER | 文本发送→接收 | TextOffer | DecisionReply | A |
| TEXT_STATUS | 文本发送→接收 | IdRequest | DecisionReply | A |
| OFFER | 文件发送→接收 | OfferInfo | DecisionReply | B |
| OFFER_STATUS | 文件发送→接收 | IdRequest（offer/task ID） | TransferView（接收视角） | B |
| TRANSFER_CONTROL | 文件发送→接收 | ControlRequest | TransferView（接收视角） | B |
| GET_MANIFEST | 下载者→源设备 | ManifestRequest | Manifest | B |
| GET_BLOCK | 下载者→源设备 | BlockRequest | BlockReply + 原始块字节 | B |
| LIST_SHARES | 浏览者→发布者 | Empty | ResourceList | D |
| ACCESS_REQUEST | 浏览/订阅者→发布者 | AccessRequest | AccessReply | D |
| ACCESS_STATUS | 浏览/订阅者→发布者 | IdRequest（访问请求 ID） | AccessReply | D |
| PREVIEW | 浏览者→发布者 | PreviewRequest | PreviewMeta + 原始预览字节 | D |

没有任何额外同步网络消息：C 使用 D 的授权和 B 的清单/块请求来完成订阅。`OFFER`、`TEXT_OFFER`、`ACCESS_REQUEST` 返回 PENDING 后异步弹窗，调用方约每 1 秒轮询，不能阻塞网络 worker 等用户操作。拒绝/超时结果保留用于重试。同一发起设备+业务 UUID 重复请求返回同一决定，不重复弹窗；同 ID 不同参数拒绝。重启后未确认的 PENDING 请求标为拒绝/失败，已批准请求保留原决定及凭据；取消/超时的审批回调不能重新创建任务。所有 STATUS/CONTROL 请求必须核对原始发起设备 ID 与不可预测的业务 UUID，不能允许其他设备查询或控制；ID 不是强认证。审批默认 60 秒，发送者等待审批时轮询可容忍短暂网络故障。AccessReply 仅 ACCEPTED 时携带 SourceRef，其他时 `source:null`。

授权凭据：B 快速发送的 OFFER token 与 D 共享授权 token 都由 `SecureRandom` 生成 32 字节并 Base64 URL-safe 无填充编码；只通过获准的网络交互传递，不在 UDP/LIST_SHARES/普通日志中出现。每个 token 绑定 source kind/id、获准设备 UUID；OFFER 冻结到发送时 revision，SHARE 允许读取该资源后续版本。发布者在审批中明确说明持续访问直到取消发布；订阅授权需要允许后续自动获取，因此持久化 token，取消发布撤销全部关联 token。其他访问也可使用同一批准取得的 token，但不因设备 UUID/IP 自动发放新 token。访问控制不等于加密或强身份验证：仅面向可信局域网，不承诺防监听或主动中间人攻击。取消发布后对后续请求立即拒绝；正在传输的当前块可结束，下一个请求必须拒绝。

### 4.4 文本与快速发送流程

**文本（A）：** `TextOffer(id,text)`；UTF-8 不超过 64 KiB，非空；接收者确认后持久化接收历史（以 id 幂等）；发送方最终 ACCEPTED 后写发送历史，REJECTED 或失败按实际状态记录。文本不作为文件，不通过 GET_BLOCK。历史可复制，不执行命令或打开链接。

**文件（B）：** `send(peer,path)` 扫描源、生成 ID/token/固定 revision，持久化发送任务和授权源；向接收端发 OFFER（id=source.id，kind=OFFER）。接收端记 WAITING_APPROVAL、返回 PENDING，审批后在下载目录选择无冲突目标并创建相同 ID 的接收任务。接收端调用 GET_MANIFEST，确认 `revision == OfferInfo.revision`，再 GET_BLOCK 拉取。发送端每秒查询 OFFER_STATUS 映射状态、网络字节及进度；控制指令通过 TRANSFER_CONTROL 发给接收端，返回接收端权威状态。暂停停止派发下一个块；取消终止任务并清除该任务临时文件；拒绝/取消/失败/冲突/完成为终态。发送端不向接收端直接写入文件，所有文件传输（包括资源下载、订阅）统一使用 receiver pull。网络断开时发送端显示 INTERRUPTED，恢复后重新发现同 UUID、查询原任务；发送端不能在没有接收端确认时声称完成。审批之前可取消接收请求，审批晚到不得重新创建已取消任务。

直接资源下载：D 取得授权 token、调用 B.manifest、创建全量 DownloadSpec（kind=RESOURCE，id 新 UUID），B 拉取；C 订阅同样调用 download，只是计划包含差异块。发布源端不额外建立对每次拉取的完整发送任务（避免为资源下载/订阅另造会话），历史以发起下载设备的记录为准；直接快速发送则双方记录。

## 5. 文件清单、传输和同步（B/C/D 共用）

### 5.1 清单格式与文件路径

清单 Manifest 对应一个源（单文件或目录）。目录的 `rootName` 是顶层目录名，entries 路径相对源目录，不含根目录；显式包含每个子目录（包括空目录），根目录自身不作为 entry。单文件 `directory=false`，只有一个 FILE entry，path 等于 rootName。空目录的 entries 为空。`Entry` 的 FILE size 为非负 long，modifiedAt 为毫秒，sha256 与 blockHashes 为小写 64 位十六进制字符串。DIRECTORY size=0，sha256=null，blockHashes=[]；mtime 仍为 long。固定块大小 1,048,576 字节（1 MiB），最后一块可小于该值，0 字节文件没有块但仍有空内容 SHA-256。路径采用 `/` 分隔，禁止绝对路径、空段、`.`/`..`、反斜杠、控制字符、Windows 非法/保留名。大小写冲突、文件与目录前缀冲突、重复路径、超限均拒绝；Unicode 保留原样，不偷偷改名或正规化。默认每个文件最多 16 GiB、清单最多 10,000 entries 且 JSON <=8 MiB；超限明确提示，不默默截断。根名只能单路径段。具体参数是初始工程限制。

Revision：使用公共 `ContractRules.revision(manifest)`；按 path 的 Java String 顺序排序，UTF-8 编码，SHA-256 计算；输入包括 sourceId、rootName、directory、每条 entry 的 kind/path/size/modifiedAt/sha256/blockHashes，忽略 revision 字段自身。生产方计算，接收方重算校验。相同内容但 mtime 改变可产生新 revision，C 仍须用内容哈希判定是否需要传输。`ContractRules` 只负责部分格式检查，B 必须校验整个清单（排序前重复、大小写碰撞、父目录、哈希数量及格式、合法根路径等），不能仅凭 revision 认为安全。

### 5.2 安全读取与版本固定

本地源路径由 B 的 OFFER resolver 或 D 的 SHARE resolver 提供，不接受网络请求中的绝对路径。扫描/读取不跟随符号链接、目录联接点或指向根外的路径；实际打开前检查真实路径位于已授权根内，Windows 上处理重解析点和大小写碰撞；拒绝可疑路径。接收端同样在创建目录、打开临时文件、正式替换前重新验证目标路径及现有父目录，不跟随链接。公共辅助方法 `resolveInside` 不是完整防护；真实路径和并发替换检查由模块负责。源文件可能在传输期间变化：B 对 GET_MANIFEST 做稳定扫描（读前后长度、mtime 检查，必要时重试），缓存有效清单；GET_BLOCK 必须匹配 sourceId/revision/path/index，并读取后验证块哈希，变化或缓存失效则返回 STALE_SOURCE，绝不传输与该版本不符的内容。缓存应有上限；恢复时重新请求清单，重新验证版本；不能每个块都全目录重哈希。

### 5.3 DownloadSpec 及写盘规则

- `destinationRoot` 是本机目标目录。QUICK/RESOURCE 目录下载时，调用方/接收端在默认下载目录下选择一个不存在的根目录（如 `资料 (1)`）；清单相对路径写入该根。单文件以下载目录为根，FilePlan.targetPath 可选安全的同名重命名。SUBSCRIPTION 使用用户指定的专用本地目录。首次订阅若目录已有同名内容不能静默覆盖。
- `FilePlan.remotePath` 必须是 manifest 中 FILE，`targetPath` 是相对于 destinationRoot 的目标路径。`baseSha256=null` 表示目标必须不存在；非 null 表示目标现有内容必须与该哈希一致。`reuseBlocks` 为索引去重、升序的可复用块，必须对应当前清单相同块位置；空列表代表全量下载。C 决定复用计划；B 在读取旧块时再次校验块哈希。目标出现、被修改、基础哈希不一致返回 CONFLICT。空文件同样创建并校验。`createDirectories=true` 时创建 manifest 中目录，若与文件或链接冲突拒绝。
- 每任务按块拉取；`GET_BLOCK` 请求 index，响应 BlockReply.index、size、sha256 及原始字节，接收端校验长度、块 SHA-256、manifest 对应 hash。`doneBytes` 是完成且验证的目标文件字节（含本地复用块），`networkBytes` 是实际收到的文件 payload 字节累计（含重试，不计 JSON），`bytesPerSecond` 是近期网络字节速率。`totalBytes` 为本任务计划文件总长度，不是远程整个目录长度。进度=doneBytes/totalBytes，空任务在成功完成时为100%。不得把复用字节计作网络流量。
- 临时文件放在目标文件同目录下的独占 `.peerspace-<taskUUID>-<随机名>.part`，避免与其他任务相撞；本地持久化路径必须验证属于任务和目标目录。每块写入后记录有效块/偏移（先写入并同步持久化，再记录），重启/恢复时验证已记录块内容，不信任 DB 的 offset 或临时文件长度；只复用验证通过的块。B 使用 RandomAccessFile/NIO 可定位写块。正常暂停保留，明确取消删除本任务临时文件；断网保留。任务元数据和源 token 本地持久化，跨重启恢复不得产生重复任务；找不到源时 INTERRUPTED 并等用户继续。接收端可按同 UUID 找回当前 endpoint；每次重试使用 DeviceService.find 获取最新地址，核验远端 UUID，而不是长期使用 DownloadSpec 中的旧 IP。
- 完成前整文件 SHA-256 验证，与 manifest 匹配才提交。替换前再次检查目标基准哈希及安全路径；尝试同文件系统原子移动，不能保证时保守失败或在保留原文件的前提下回滚，不先删除原文件。目标不存在的普通传输不得覆盖；更新目标仅允许 baseSha256 一致的订阅任务。文件校验错误保留原文件并明确失败；源版本变化必须重新拉清单/计划，不把旧数据拼到新版本。目录任务不是全目录原子事务；已成功文件可保留，错误记录明确，重试时避免覆盖无关文件。
- B 管理有界传输执行器（并发设置 1–4，默认 2），单任务顺序块传输。断点有效进度不是发送方已写 socket 的字节。状态机：WAITING_APPROVAL→QUEUED→RUNNING→VERIFYING→COMPLETED；RUNNING/QUEUED 可 PAUSED，网络断开 INTERRUPTED，恢复经 QUEUED；可到 CANCELLED/REJECTED/FAILED/CONFLICT；VERIFYING 中取消需在提交前协作检查，已提交文件不回滚。终态不允许 resume，新尝试用新 ID；INTERRUPTED/PAUSED 可用原 ID。QUICK 的双方状态由接收端为准；源端任务终态可清理不再使用的 OFFER token。

### 5.4 单向文件夹订阅（C）

1. 用户从共享目录选择订阅，D 授权 SUBSCRIBE，C 保存 `(subscriptionId, peerId, resourceId, sourceToken, localRoot, autoUpdate, lastSyncAt)`。源为唯一权威，B/D 不需要记录全局订阅者清单或运行房主。
2. 首次获取完整清单，按目录路径生成全量计划，复用 B.download；本地目标如已存在且内容相同可记为已同步，不同则标记冲突，绝不覆盖。C 保存成功文件的最后同步 SHA-256、相对路径、远程 revision/块信息作为基线。
3. 自动变化检测采用每 5–10 秒检查一次在线订阅的当前 manifest（后台、单订阅防重入、源端扫描缓存可按变化失效）。这是 F18 的必要实现，`WatchService` 可作为减少扫描的内部优化，但不是额外功能，也不是唯一可靠来源；必须能检测子目录新增、修改、删除。手动模式自动检查只标 UPDATE_AVAILABLE，不下载；自动模式排队同步。网络断开标 OFFLINE，不循环弹窗；重新发现同 UUID 检查。源取消发布/授权失效提示用户，不能反复无授权拉取。
4. 比较旧基线、当前本地内容与远程清单：远端新增且本地不存在→全量；本地哈希等于远端→不传；本地与上次基线一致而远端变化→比较固定块哈希，生成 reuseBlocks；本地副本缺失→全量恢复；本地存在不同内容且不等于基线→CONFLICT；远端删除→提示并保留本地副本，不自动删除。文件/目录类型冲突同样保留并提示。没有基线而本地存在不同内容→冲突。C 可提示用户手动移动/改名本地冲突文件后重新同步，不实现合并编辑器或一键强制覆盖。
5. 增量同步只比较相同索引块哈希，不实现滚动哈希或任意位置去重。插入字节导致偏移时可能需要重传大量块，允许全量回退。若没有可复用块按全量计划。远端删除后保留旧基线，以便同一路径重新发布时区分本地修改。重建使用临时文件、完整校验。源 revision 变化时丢弃不匹配的旧计划并重新检查。
6. 每订阅最多一个活跃下载任务。C 记录 taskId 后调用 await；网络中断且源版本仍相同可调用 resume；如果源版本已变，取消旧未完成任务、重新计划。同步取消/取消订阅保留已落盘内容；不得由两个同步任务同时更新同一个本地根，订阅根不能互相重叠，发布源和本机订阅目标不能重叠形成循环写入。
7. 目录部分成功时，对每个实际文件核验与该次 manifest 的哈希是否匹配，再更新该文件基线；不能因为一项失败把成功更新误判为本地冲突。全部需要更新的文件完成、无冲突且最新 revision 未变时 UP_TO_DATE；否则保持相应 UPDATE_AVAILABLE/CONFLICT/ERROR。删除提示可以作为保留副本的提示，不阻止其他文件同步。记录每轮开始/最终状态和实际网络字节（从 B 任务统计取得）。F21 的展示使用局部原位修改的大文件，比较实际 payload，不承诺所有文件都节省或加速。

## 6. 资源共享、预览和 UI（D 及页面负责人）

### 6.1 资源大厅

D 保存本地资源 UUID、名称、类型、绝对本地路径（仅本地）、发布时间/修改时间及大小快照。发布时由用户明确选择文件或目录，提示资源名称、大小等元数据对局域网内 PeerSpace 设备可见，内容仍需批准。LIST_SHARES 返回 ResourceList，绝不返回本地绝对路径、凭据或文件内容。共享列表可按在线设备定期刷新/手动刷新；无中心索引。用户取消发布后停止授权新请求并撤销旧 token。已下载副本保留。源离线时不能下载/预览；订阅者仍能查看本地副本。

ACCESS_REQUEST 包含唯一请求 ID、resourceId、purpose（DOWNLOAD/PREVIEW/SUBSCRIBE）。D 返回 PENDING，使用 ApprovalService 排队审批；批准后生成/保存 token，ACCESS_STATUS 返回 SourceRef(SHARE,id,token)。拒绝、过期、不存在均明确处理；授权结果仅对原请求设备返回；重复请求不重复弹窗。D 的 resolver 检查 token+资源+远端 ID，访问限定为已发布根。发布者取消发布后所有旧 token 失效。D 远程下载通过 B.manifest/B.download，不能自己实现另一种文件传输。

### 6.2 快速预览

本地直接读取；远程仅通过 PREVIEW 请求，先授权，再验证 SourceRef、相对文件路径及真实路径（不得为目录或 OFFER；远程预览仅 SHARE）。单文件 path 等于 rootName；目录 path 为清单中的 FILE 相对路径。`PreviewMeta` 返回 name,type（文件扩展名或通用类型）、size、modifiedAt、kind、truncated；原始 payload 对 IMAGE_PNG 为 PNG 缩略图（最长边<=1024像素、<=1MiB）、TEXT_UTF8 为<=64 KiB UTF-8 文本（不得截断在 UTF-8 字符中间）、METADATA_ONLY 为 0 字节。仅 PNG/JPG 图像解码；本地和远程源统一使用 `Contracts.MAX_PREVIEW_*` 与 `ContractRules.previewImageAllowed`：原始文件≤32 MiB、宽高各≤8192、总像素≤16,000,000，先使用 ImageIO 的 ImageReader 识别实际格式并调用 getWidth/getHeight，使用 long 计算像素数，超过任一限制、头部损坏、不支持格式均返回 METADATA_ONLY；禁止先 ImageIO.read 或 JavaFX Image 解码原图再检查。通过后在单设备有界后台队列中一次最多解码一张，使用 ImageReadParam.setSourceSubsampling 尽可能在读取时缩小图像；最终编码 PNG 最长边≤1024 且≤1 MiB，否则降级。关闭 ImageInputStream、dispose reader、释放图像引用，禁止 readAllBytes 原始大图。接收远程缩略图也要核对实际 PNG 头、尺寸、负载长度与类型，不能信任远端的 PreviewMeta；验证后才在 FX 线程显示有限缩略图。快速切换预览应忽略旧请求结果，错误有提示。不可执行文件中的代码、HTML、宏。其他格式显示元数据，下载后可用系统关联程序打开。错误不能阻塞主界面。

### 6.3 页面与资源路径（固定）

D 主界面为一个 Stage，左侧六项导航，中间切换页面，右侧资源详情由 D 设计。不是六个独立程序，不为预览单设导航。主窗口建议最小 1000×650；统一简洁浅色 CSS，提供空/加载/失败/离线状态和清晰反馈。UI 不负责网络协议或 SQL。UI 列表与进度可用 JavaFX Timeline 每 500ms 拉服务快照；耗时调用全部异步。

| 页面 | FXML（resources 下） | controller 全名后缀 | 主责 |
|---|---|---|---|
| 主窗口 | `fxml/shell/main.fxml` | `ui.shell.MainController` | D |
| 快速互传 | `fxml/quick/quick.fxml` | `ui.quick.QuickController` | A |
| 共享资源 | `fxml/resource/resource.fxml` | `ui.resource.ResourceController` | D |
| 我的订阅 | `fxml/sync/subscription.fxml` | `ui.sync.SubscriptionController` | C |
| 传输中心 | `fxml/transfer/transfer.fxml` | `ui.transfer.TransferController` | B |
| 历史记录 | `fxml/history/history.fxml` | `ui.history.HistoryController` | C |
| 设置 | `fxml/settings/settings.fxml` | `ui.settings.SettingsController` | A |

所有 controller 都在 `com.peerspace` 前缀下，必须有 `public XxxController(AppContext context)` 构造函数，FXML 写对应 `fx:controller`。D 用 FXMLLoader 的 controller factory 注入同一个 AppContext，禁止自己 `new` 服务或数据库。全局 CSS `/css/app.css`；各页如需增加局部样式，写在自身 FXML 内或向 D 提交需求，不擅自更改全局 CSS。D 负责全局审批队列和资源预览组件；C 历史页通过 `context.preview().local` 复用预览数据，不直接访问 D 的内部类。历史文本支持复制；本地文件已不存在时提示，不显示虚假预览。

## 7. 数据持久化（C 唯一拥有 schema）

### 7.1 统一持久化接口

每台设备一个 SQLite 文件，仅 C 实现连接、初始化、迁移、参数化 SQL、事务与线程安全。为避免多个模块各写 schema，V1 采用通用本地状态表加结构化历史表；各业务模块负责自己的命名空间 JSON，不直接操作数据库。C 实现 `StateStore`，A/B/D 使用接口，测试使用内存替身。所有数据是本机私有状态；不得把数据库同步给其他设备。

```sql
CREATE TABLE IF NOT EXISTS state_entries (
  namespace TEXT NOT NULL,
  entry_key TEXT NOT NULL,
  json TEXT NOT NULL,
  updated_at INTEGER NOT NULL,
  PRIMARY KEY(namespace, entry_key)
);
CREATE TABLE IF NOT EXISTS history (
  id TEXT NOT NULL,
  kind TEXT NOT NULL,
  direction TEXT NOT NULL,
  peer_id TEXT NOT NULL,
  peer_name TEXT NOT NULL,
  title TEXT NOT NULL,
  state TEXT NOT NULL,
  time INTEGER NOT NULL,
  total_bytes INTEGER NOT NULL,
  network_bytes INTEGER NOT NULL,
  text_content TEXT,
  local_path TEXT,
  PRIMARY KEY(id, kind, direction)
);
CREATE INDEX IF NOT EXISTS idx_history_time ON history(time DESC);
PRAGMA user_version = 1;
```

`state_entries` 用 `(namespace, entry_key)` upsert，`list` 返回按 key 排序的快照；history 按 `(id,kind,direction)` upsert、按 time DESC 再按 id/kind/direction 稳定排序；查询 title、peer_name、text_content 的文字包含匹配，参数化 LIKE 并转义 `%`、`_`、`\`，空查询返回全部；`limit` 1–200，`offset>=0`。SQLite PRAGMA busy_timeout=5000；串行 DB 执行或受锁单连接，确保并发安全；事务短小，不跨网络或文件操作。每个模块不能要求 C 在单次 SQLite 事务中回滚文件系统写入，恢复时以真实文件校验为准。schema 升级仅 C 经 A 审批后迁移，不删除用户数据库。

| namespace | 所有者 | key 和用途 |
|---|---|---|
| `net.identity` | A | `self`：持久设备 UUID |
| `net.settings` | A | `self`：名称、下载目录字符串、并发数、默认 autoSync |
| `net.manual` | A | peer UUID：手动连接 endpoint（启动重新验证） |
| `net.text` | A | 文本请求 UUID：接收决定/发送状态及内容，幂等恢复 |
| `transfer.tasks` | B | task UUID：状态、方向、源/目标、计划、临时文件、已验证块、计数、revision |
| `transfer.offers` | B | offer UUID：源路径、目标设备 UUID、token、revision、审批状态 |
| `share.resources` | D | resource UUID：本地发布路径及元数据 |
| `share.grants` | D | 访问请求 UUID：resourceId、peerId、token、purpose、审批决定 |
| `sync.subscriptions` | C | subscription UUID：peer/resourceId、token、localRoot、auto、activeTaskId、lastSyncAt、状态 |
| `sync.baselines` | C | subscription UUID：最近验证成功的文件路径/hash/块信息、remote revision、删除提示 |

命名空间私有 JSON 的字段由拥有者定义并在自己的 `docs/member-*.md` 记录；其他模块不得读取/修改。公共历史结构 `HistoryItem` 必须一致：文件/文本方向 SEND/RECEIVE，SYNC 为 RECEIVE；任务/消息 id 稳定；每一轮同步历史使用独立 UUID，B 文件历史为 HistoryKind.FILE，C 同步汇总为 SYNC（搜索可显示两类，不把二者加总为实际网络流量）。`text` 仅文本历史，`localPath` 仅本地路径（没有则 null）。终态写入、失败/取消也记录。所有字段的数据类型与上表 DTO 一致；本地 token 不打印、不入 Git，DB 不上传。可使用单个状态 JSON 原子保存关联状态，跨表故障恢复需幂等对账。

### 7.2 Windows 中文路径与 SQLite 本地库兼容性（A/C）

- SQLite JDBC 的本地库解压目录与数据库文件目录是两件事。中文用户名不是必然故障，但必须提前验证。C 在首次驱动初始化、`Class.forName("org.sqlite.JDBC")` 或 `DriverManager.getConnection` 前处理 `org.sqlite.tmpdir`。优先尊重已配置的 JVM 属性，确认目录是现有/可创建、绝对、可写且非不可信共享目录；需要兼容规避时由用户指定自己可写、受权限保护的纯 ASCII 路径。不得强制所有电脑使用 `C:\Temp`，不得全局重写 `java.io.tmpdir`，不得随意降低目录 ACL/关闭防护。默认临时目录如实测可用则保持；如 Windows 环境路径非 ASCII 且出现本地库加载问题，明确提示配置 ASCII 解压目录并重启 JVM。配置无效必须报错，不能偷偷切到内存数据库或假成功。C 负责错误链和目录检查，A 负责启动参数/环境与四机实测；无需增加设置页面。
- M0 必须运行真实 `EnvironmentSmokeTest`：SQLite native 加载、中文目录/文件名下创建数据库、写入中文、关闭重开读取，验证 Gson 中文与 JavaFX 类路径可用。它不是业务数据库实现，也不能证明 JavaFX GUI 或最终 schema 已完成。M2/M3 再用真实 `PersistenceModule.open` 测试四机、重启、配置错误及可写 ASCII 解压目录。环境没有中文用户名时，中文数据库路径可模拟，但不能冒充真实中文用户环境。
- 官方参考：<https://github.com/xerial/sqlite-jdbc/blob/master/USAGE.md> 与 <https://github.com/xerial/sqlite-jdbc/blob/master/src/main/java/org/sqlite/SQLiteJDBCLoader.java>（属性机制；锁定版本仍须实测）；<https://docs.oracle.com/en/java/javase/21/docs/api/java.desktop/javax/imageio/ImageReader.html>（图片头和采样接口）。

## 8. 四人工作包与接口验收

| 人员 | 工厂/产出 | 依赖（允许替身） | 交付门槛 |
|---|---|---|---|
| A 组长 | NetworkModule、SourceRegistryImpl、RPC 帧/路由、发现、HELLO、文本、设置、Quick/Settings、Main、POM | C StateStore、D ApprovalService、B TransferService、其他工厂 | discovery/HELLO 双实例；帧分段读取、越界拒绝、重复路由、文本接受/拒绝、设置持久化、统一启动 |
| B 传输 | TransferModule、OFFER/STATUS/CONTROL/GET_MANIFEST/GET_BLOCK、扫描、传输状态、临时文件、Transfer UI | A RPC/Codec/Registry/Device；C Store；D Approval | 空文件/空目录、并发、暂停/续传/取消、源变化、哈希、差异计划重建、路径冲突；不实现 UDP/数据库/同步规划 |
| C 同步与 DB | PersistenceModule、SyncModule、schema、Subscription/History UI | A Device/Codec；B Transfer；D Share | SQLite 重启数据、历史检索、订阅首传、文件差异、块复用计划、离线恢复、冲突保留；不另造网络传输 |
| D 资源与 UI | ShareModule、PreviewModule、ApprovalModule、MainView、Resource UI、CSS | A RPC/Registry；B scan/download；C Store | 发布/取消、资源授权、清单访问边界、远程预览限额、FXML 主窗口及资源列表；不自建数据库或任务系统 |

单元测试时可用实现公共接口的 Fake/Stub，仅置于 `src/test/java`。A 在初始 main 提交公共契约后，各模块可独立编译并测试；应用组装尚未完成时 `javafx:run` 暂不可用是正常的，不能宣称全工程已运行。禁止提交生产 fake、空实现冒充完成，或为让测试通过修改契约、删除测试。B 在 transfer 内部实现有真实复用的 `AbstractTransferTask`、`SendTask`、`ReceiveTask`（共享状态/进度/生命周期；子类执行发送或接收的不同流程）；D 在 preview 内部实现 `AbstractPreviewHandler`、`ImagePreviewHandler`、`TextPreviewHandler`（共享元数据、限制和失败处理；子类各自解码/读文本）。均为模块内部设计，不增加公共接口或功能。不要让 record 继承父类或为每人强行造父类；编写测试证明复用行为与多态调用。若确有更合理的等价继承结构，先由 A 和相应负责人确认并记录。

## 9. 开发阶段与合并流程

以里程碑代替未经确认的日期。可参考四周，但团队实际可用时间/人员经验未知，组长需按实际答辩日期安排。阶段顺序不得颠倒。

| 阶段 | A | B | C | D | 通过条件 |
|---|---|---|---|---|---|
| M0 契约基线 | 建共享仓库、锁定版本/签名/分支 | 审阅传输计划 | 审阅存储/同步 | 审阅 UI/授权 | 四人同一 commit；各自 `mvn clean test` 通过（含 SQLite 探针）；至少两台真实机器 TCP 互通预检；CI 若可用通过后冻结标签 |
| M1 独立模块 | HELLO/RPC/发现、手动连接 | 扫描、GET_BLOCK、基本传输 | SQLite/历史接口、同步计划单测 | 共享授权、主窗口、预览单测 | A+B 实际双端单文件；C DB 重启；D 路由可授权 |
| M2 核心联调 | 文本、设置、整合启动 | 完整 OFFER、并发、控制、续传 | 初次订阅、文件差异 | 资源大厅下载、预览 | 全工程 `mvn clean test`、`mvn javafx:run`；真实设备完成互传和资源下载 |
| M3 全范围 | 网络异常、集成测试 | 增量块执行、恢复 | 自动/手动订阅、块计划、冲突 | 统一 UI、错误反馈 | F01–F29 验收；至少四设备真实联调、重启与断网测试 |
| M4 交付 | 组装打包与答辩 | 测试证据 | 数据/同步报告 | 截图与体验 | 锁定最终 commit/tag，软件/源码/报告同版本 |

Git：共享 `main` 只接受审查后的 PR；角色分支 `feat/a-network`、`feat/b-transfer`、`feat/c-sync-db`、`feat/d-share-ui`，也可基于当前 main 为每个小任务开子分支。每个 PR 小范围、可构建，标题带 F 编号。开始前 `git fetch origin`，合并最新 main（或仅对本人私有分支 rebase）；解决冲突时不得直接删除另一模块代码。公共契约变更必须提交 `docs/contract-change-<编号>.md`（旧/新签名、原因、受影响模块、兼容方式、测试、审批），A 与受影响成员确认后先合入公共契约 PR，再各分支更新。禁止 force-push 共享分支。公共文件有冲突由所有者处理。

合并门槛（A 负责）：每个 PR 必须查看 `git diff` 与测试变化，确认改动只在所有者目录、没有未批准契约变化、没有删除断言/跳过测试/将异常吞掉/伪造成功/硬编码样例/关闭安全校验。新增测试覆盖正向及至少一个相关异常路径；合理修改测试须单独解释预期行为变化并由 A 审批。不得用 `-DskipTests`、`-Dmaven.test.skip=true` 或忽略非零退出码取得验收。`.github/workflows/build.yml` 提供 Windows JDK 21 的 `mvn clean test` 自动检查；A 在 GitHub 可用权限下设置 main 分支保护、禁止直接推送业务改动、要求 PR 审查及该检查通过。若仓库方案不支持分支保护，A 手工执行同样门槛并留存记录。CI 不能代替真实四机网络与 GUI 测试。

**M1-early 是强制早期集成点：** A 完成 HELLO、帧、路由；B 完成单文件清单/块拉取；C 提供真实 StateStore 或在集成测试中使用测试专用替身；D 的审批暂未齐全时只在测试中注入明确接受的替身。即刻合并相关小 PR，运行双实例回环测试并在两台电脑传一个文件、比较 SHA-256（如生产 UI 尚未实现，用 test-only harness，记录局限）。不得等待所有功能完成。随后接入真实 C/D，实现真实接收确认和端到端发送，再继续断点、同步等复杂功能。

合并顺序不是等四个巨型 PR 完成：M0 公共契约先入库；M1 C 持久化、A 网络、B 基础传输、D 共享可按依赖逐步合入；M2 D/C 业务联调与 UI、A 组装最后接入所有实现。小 PR 合并后每次运行 `mvn clean test`。A 在各工厂未齐全前不要提交引用缺失类的 Main；可以先在测试中验证网络，不提交无法编译的应用入口。最后用真实接口完成组合，删除临时测试以外的替身。

### 9.1 每个 Agent 的交付模板

```text
角色：A / B / C / D
基线 SHA：
本次提交 SHA / PR：
覆盖功能编号：
实际修改文件：
接口/协议/DB 是否变更：否；若是，附批准的变更编号
运行命令及真实输出摘要：
未完成 / 未测试 / 已知限制：
复现步骤（含需要的其他模块）：
贡献说明（本人审查与理解的部分）：
```

组长不接受“代码看起来正确”“理论上可以运行”作为验收证据；没有运行的测试标未验证。

## 10. 集成验收矩阵（组长汇总实际证据）

| 测试 ID | 功能 | 操作及判定标准 |
|---|---|---|
| T01 | F01/F02 | 四台真实设备自动发现；关闭 UDP 后手动 IPv4 连接；退出 6 秒左右离线；错端口明确错误 |
| T02 | F03/F06 | 拖入 2 个文件，接受一个、拒绝另一个；接受文件 SHA-256 一致，拒绝没有正式文件 |
| T03 | F04 | 多级目录含空目录、0字节、中文名；目录树和每文件 SHA 一致 |
| T04 | F05 | 中文、URL、代码文本，确认后历史可复制；拒绝不写接受记录；超 64KiB 有提示 |
| T05 | F07/F09 | 一次发给 3 台设备，每个独立任务；并发设置 2 时最多两个本机下载任务同时运行（发送 offer 不算下载 worker，源端 RPC worker 另有限额），第三排队；一个失败不影响其他 |
| T06 | F08/F10 | 传输时速度/进度持续更新；暂停后不再请求新块；继续完成；取消后无残留正式文件（已提交的其他文件保留） |
| T07 | F11/F12 | 传 100MiB+ 文件中途断网；保留已验证块；恢复同一 ID 继续，最终整文件哈希一致；重启接收程序也验证恢复 |
| T08 | F12 | 人为篡改临时块或源文件；块/整体校验拒绝，原目标不被破坏；旧 revision 不能用于新文件 |
| T09 | F13–F16 | A 发布单文件、目录；B 浏览、未经批准下载/预览被拒；批准后下载；取消发布后旧 token 拒绝；不可读取根外路径 |
| T10 | F17/F20 | 首次订阅完整文件夹；后续新增一个文件，未修改文件零 payload；远端删除只提示，本地保留 |
| T11 | F18/F19 | 源子目录修改；自动模式在检查周期及扫描耗时后更新；手动模式仅提示，点击更新才下载 |
| T12 | F21 | 构造 16MiB 文件，原位修改一个完整 1MiB 块；同步 payload 约 1MiB（无重试时精确 1MiB），最终 hash 一致；记录协议开销另计，测试插入偏移可回退全量 |
| T13 | F22 | 订阅者自己改文件、源也改；提示冲突且保留本地哈希；源离线保留数据，上线重新检查；源变化时不继续旧计划 |
| T14 | F23–F25 | 预览 PNG/JPG、中文文本、代码；远程须授权；超限文件大小/像素/长边、损坏图、伪装扩展名、远程伪造缩略图均拒绝或仅信息显示；连续切换预览不堆积解码；不执行内容 |
| T15 | F26/F27/F29 | 重启后记录、发布、订阅、设置仍在；历史搜索含中文/百分号/下划线；已删除本地文件显示缺失；并发 DB 写入无错误；四台电脑实际打开关闭重开数据库，中文路径与 ASCII 本地库目录兼容性预检记录 |
| T16 | F28 | 修改名称、下载目录、并发数、同步默认值，重启仍保留；异常目录/并发值拒绝 |
| T17 | 横向 | 恶意路径（../、绝对路径、符号链接/目录联接点、大小写碰撞）、超长帧、非法 JSON、错误 token 均拒绝，无目标外写入；源变化与同名覆盖安全 |
| T18 | 横向 | 网络、哈希、DB 后台执行期间界面可响应；六页面 FXML 均加载；关闭软件端口和线程释放，重启可用 |

真实双机/四机测试必须在确认可互通的局域网进行。校园 Wi-Fi 可能有客户端隔离，提前测试 TCP；备选合规手机热点/独立路由器；同机 4 个实例作为调试及展示备用，不能冒充真实四机联调。建议记录环境、文件大小、SHA-256、实际网络 payload、耗时、测试结果/截图；性能只报告实测，不承诺固定速率。可用 `mvn clean test`、`mvn javafx:run`。M0 包尚无 Main 时只运行测试；最终必须在四人环境验证依赖解析、JavaFX、SQLite native 库、打包及运行。

## 11. 课程答辩与交付计划

围绕三个技术难点讲解：UDP 发现和 TCP 帧协议；并发可靠传输、临时文件与哈希恢复；单向文件夹订阅及固定分块增量同步。十类知识点对应：设备/资源/任务类对象；消息处理的抽象和多态（实现中可在 network 或 transfer 内部使用抽象基类，不强行让 record 继承）；接口实现；异常；多线程；I/O；Socket/Datagram；JavaFX/FXML；JDBC；泛型、集合、Lambda。基础接口和 record 本身不等于已经实现继承，实际源码按第8节落实有意义的类继承，并用测试/类图解释。技术创新是独立实现和组合应用，不声称发明这些算法。

答辩建议顺序：自动发现 → 文件/文本互传 → 暂停/断点续传 → 资源发布与预览 → 文件夹订阅并修改局部块 → 展示历史及真实测试对比。展示时长由教师安排，不预设为正式六分钟。

按教师《Java 大作业开发报告基本格式》组织最终报告：项目概述（成员与实际贡献、知识点和创新）、业务需求与基本模块、系统设计与实现（架构、类图可选、协议、数据库字典及重点源码）、系统测试、项目展望（未解决问题）。提交源码、统一运行说明、可运行软件/打包方式、开发报告、必要演示材料、教师预约表。预约与实际展示时间由组长按教师资料确认。不要将本开发计划书伪装成已完成的项目报告。

## 12. 待核实条件与变更边界

目前已经冻结的是 F01–F29 和排除功能；本文件新确定的端口、限额、依赖版本、API、JSON 帧、数据库方案、四人分工和里程碑属于工程契约选择，尚未在团队真实环境验证。A 在 M0 全部验证后固定，遇到问题只走契约变更流程，不擅自扩大或削减功能。实际工期、设备、人员水平、校园网络、教师 AI 使用规则未知。随附骨架只提供公共接口与辅助代码、测试/协议样例，不是可运行成品；完整集成能力需依赖四人实现与实际联调。

**最终目标：同一仓库、同一契约、独立模块、逐步合并、真实验收。**
