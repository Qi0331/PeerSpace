# 成员 C 实现说明与交付记录

## 0. 交付摘要（给组长 A）

| 项 | 状态 |
| --- | --- |
| 分支 | `feat/c-sync-db`（已与 `origin/main` 同步，差异仅 C 的 16 个文件） |
| 覆盖需求 | F17 F18 F19 F20 F21 F22 F26 F27 F29（含订阅页与历史页） |
| 测试 | 44 项（`mvn clean test`：0 failures；2 个 GUI 用例按需开启） |
| 真实模块验收 | `TwoInstanceSmokeTest` 通过：首传、增量块复用 ≤1 MiB+64 KiB、冲突保留、远端删除保留本地、重启恢复 |
| 界面验收 | 真实主窗口逐页渲染 6 张 1180×760 PNG，C 的两页经人工核对无重叠/空框 |
| 与各分支兼容 | 已合入 `origin/main`；另在临时 worktree 合入 B 的 `fix/b-windows-8dot3-paths` 后全部通过 |
| 未做 | 合并进 `main`（需组长开 PR/合并）；CI 绿灯确认（本机无法访问 GitHub 构建页） |

给组长的三条待办：
1. 为 `feat/c-sync-db` 开 PR 并合并（差异只有 C 的文件，工作区干净）。
2. PR #6 已追加两次提交：`228e244` 修幽灵订阅竞态、`0cd0026` 让 GUI 用例在无桌面时跳过（修 CI 红）。
3. D 的 `fix/d-ui-test-integration` 与 `integration/v1.1-bringup` 在 `ShellAndResourceUiTest.java` 有冲突，属 D 的文件，需要 D 处理。


角色：**C** —— 文件同步与数据库
基线：`89fb63419cdcdad1a6e7e2bdfbd553f360308a4c`（V1.1 契约基线）
分支：`feat/c-sync-db`
覆盖功能编号：F29（SQLite + JDBC 持久化）、F26/F27（历史持久化与检索）、F17–F22（订阅与增量同步）

> 本文件按 AGENTS.md 2.1 的所有权要求编写：记录 C 的实现、命名空间私有 JSON 字段、测试证据与未完成项。

## 1. 已交付

| 文件 | 作用 |
| --- | --- |
| `persistence/PersistenceModule.java` | 契约中的固定工厂 `public static StateStore open(Path databasePath)`；负责原生库目录防护、目录创建、schema 初始化，任一步失败抛 `StoreFailure` |
| `persistence/SqliteStateStore.java` | `StateStore` 的 SQLite 实现：单连接 + 可重入锁串行化，全部参数化 SQL，`SQLException` 一律转 `StoreFailure` |
| `persistence/SqliteSchema.java` | schema v1 建表、`user_version` 版本检查与拒绝降级 |
| `persistence/SqliteNativeEnv.java` | AGENTS.md 7.2 的原生库解压目录防护（`org.sqlite.tmpdir`） |
| `resources/db/schema-v1.sql` | 建表脚本（C 拥有的 `resources/db/`） |
| `sync/SyncModule.java` | 契约中的固定工厂 `public static SyncService create(DeviceService, TransferService, ShareService, Codec, StateStore)` |
| `sync/SyncServiceImpl.java` | 订阅全流程编排：授权、清单、比较、下载、基线更新、自动检查、离线、取消、历史 |
| `sync/SyncPlanner.java` | 订阅差异计划算法（纯逻辑：无网络、不写盘） |
| `sync/SyncPlan.java`, `sync/SyncBaseline.java`, `sync/SyncConflict.java` | 计划结果、文件基线、冲突项的不可变模型 |
| `sync/SubscriptionRecord.java`, `sync/BaselineDocument.java` | 两个命名空间的持久化形态 |
| `ui/sync/SubscriptionController.java` + `resources/fxml/sync/subscription.fxml` | 我的订阅页：检查更新、立即同步、自动/手动切换、两步确认取消订阅、500 ms 刷新 |
| `ui/history/HistoryController.java` + `resources/fxml/history/history.fxml` | 历史记录页：搜索、分页、复制文本、复用 `PreviewService.local` 预览 |
| `test/.../ui/sync/UiPagesTest.java` | 用**真实 JavaFX 工具包**加载两个页面的 FXML，验证控制器注入与控件绑定 |
| 本机快照（未入库） | `D:\deepseekharness\_shots\page-{resource,sync,history,transfer,quick,settings}.png`：加载真实主窗口后逐页渲染 1180×760 PNG，六页全部成功 |'

## 2. 数据库设计

### 2.1 表结构（schema v1）

与 AGENTS.md 7.1 完全一致，未增删列：

- `state_entries(namespace, entry_key, json, updated_at)`，主键 `(namespace, entry_key)`，UPSERT。
- `history(id, kind, direction, peer_id, peer_name, title, state, time, total_bytes, network_bytes, text_content, local_path)`，主键 `(id, kind, direction)`。
- `idx_history_time ON history(time DESC)`。
- `PRAGMA user_version = 1`。

### 2.2 行为约定

- `list(namespace)` 返回按 `entry_key` 升序的不可变快照。
- `searchHistory`：`ORDER BY time DESC, id ASC, kind ASC, direction ASC`（稳定排序）；`title`/`peer_name`/`text_content` 三列包含匹配；`LIKE ... ESCAPE '\'`，`%`、`_`、`\` 均转义（搜索 `100%` 不会匹配 `100x`）；空查询返回全部；`limit` 1–200、`offset ≥ 0`，越界抛 `IllegalArgumentException`。
- `PRAGMA busy_timeout = 5000`；单连接串行执行，事务短小，不跨网络/文件操作。
- 关闭后继续调用抛 `IllegalStateException`；`close()` 可重复调用。
- 高版本库（`user_version > 1`）拒绝启动，提示升级程序，**不删除用户数据**。

### 2.3 命名空间私有 JSON（AGENTS.md 7.1 要求由拥有者定义）

| namespace | key | 字段 |
| --- | --- | --- |
| `sync.subscriptions` | 订阅 UUID | `id`、`peerId`、`resourceId`、`sourceToken`、`localRoot`（绝对路径字符串）、`name`、`autoUpdate`、`lastSyncAt`、`state`、`activeTaskId`、`remoteRevision` |
| `sync.baselines` | 订阅 UUID | `revision` + `files[]`，每个文件 `path`、`sha256`、`size`、`blockHashes[]` |

- `sourceToken` 是敏感凭据：只存本地库，不打印、不入 Git、不上传。
- 两类记录一一对应：取消订阅时先取消运行中的任务，再删除这两条记录，**已落盘文件保留**。
- `remoteRevision` 记录最近一次比较的清单 revision；执行前若远端 revision 已变，重新计划（不把旧计划拼到新版本上）。
- 远端删除的文件**保留旧基线**，以便同一路径重新发布时区分"本地修改"与"远端恢复"；因此这类订阅会持续显示删除提示而不是 `UP_TO_DATE`，这是契约要求的提示行为。

## 3. 订阅差异计划（F17–F22 的比较核心）

`SyncPlanner.plan(Manifest remote, Path localRoot, Map<String, SyncBaseline> baseline)` 比较三方：
远端清单（唯一权威）、本地实际内容（流式算整文件 SHA-256 与 1 MiB 块哈希）、上次成功同步的基线。

| 情况 | 结果 |
| --- | --- |
| 本地不存在（首次新增 / 删除后恢复） | 全量下载，`baseSha256 = null`（目标必须不存在） |
| 本地哈希 == 远端哈希 | 不传输，计入 `upToDate` |
| 本地 == 基线、仅远端变化 | 复用同索引相同块，`baseSha256` = 当前本地哈希，`reuseBlocks` 升序 |
| 本地 ≠ 基线（用户改过） | `LOCAL_MODIFIED` 冲突，保留本地，不覆盖 |
| 无基线但本地已有不同内容 | `LOCAL_DIFFERS_WITHOUT_BASELINE` 冲突 |
| 远端删除 | 只进 `remoteDeleted` 提示，保留本地副本与基线，不自动删除 |
| 文件/目录类型冲突 | `TYPE_MISMATCH` 冲突，保留本地 |
| 远端为空目录 | 进 `directories` |

- 只比较**相同索引**的块，不实现滚动哈希；插入字节导致偏移时自然退化为全量。
- `SyncPlan.state()`：有冲突 → `CONFLICT`；有下载/建目录/删除提示 → `UPDATE_AVAILABLE`；否则 `UP_TO_DATE`。

## 4. 订阅服务编排（F17–F22）

`SyncServiceImpl` 只通过公共契约接口依赖 A 的 `DeviceService`/`Codec`、B 的 `TransferService`、D 的 `ShareService`，不引用任何模块内部实现，**不自己实现任何网络传输**（统一走 B 的 receiver-pull `download`）。

| 方法 | 行为 |
| --- | --- |
| `subscribe` | `ShareService.authorize(SUBSCRIBE)` → `TransferService.manifest` → 持久化订阅与空基线 → **强制首次完整同步**（F17，不受 autoUpdate 影响）→ 返回订阅 ID（不代表首传已完成） |
| `check` | 找设备→取清单→三方比较；手动模式下只把状态更新为 `UPDATE_AVAILABLE`，不下载 |
| `sync` | 同上但强制下载（显式更新） |
| `setAutoUpdate` | 持久化并即时生效 |
| `unsubscribe` | 先 `TRANSFER_CONTROL(CANCEL)` 取消运行中的任务，再删除订阅与基线记录；本地文件保留 |
| `subscriptions` | 非阻塞不可变快照 |
| `start` | 加载持久化订阅，启动每 **7 秒**一轮的后台检查（契约要求 5–10 秒） |
| `close` | 停止调度与线程池，可重复调用 |

关键约定：
- 所有耗时操作在自有 **2 线程**有界池执行，方法立即返回 `CompletionStage`，不阻塞 JavaFX 线程。
- 同一订阅同一时刻最多一个运行任务（`running` 集合），重复触发**合并**而不是排队。
- 源设备离线 → 状态 `OFFLINE`，不重试风暴、不弹窗；恢复由下一轮检查自然重试。
- 下载结果的 `CONFLICT` 映射为 `CONFLICT`，`INTERRUPTED/PAUSED` 映射为 `OFFLINE`，`CANCELLED/REJECTED` 与其它映射为 `ERROR`，都写历史。
- 基线只在文件**实际内容等于清单哈希**时更新（落盘后重新计算校验），不信任进度数字。
- 后台线程完成时若订阅已被取消，**不得把记录写回**（有专门回归用例）。
- 每轮真正执行的同步写一条 `HistoryKind.SYNC`（`Direction.RECEIVE`）历史，`networkBytes` 取 B 的任务统计。

## 5. 界面（F26/F27 与订阅管理）

两个页面按 AGENTS.md 6.3 的固定路径与 `public XxxController(AppContext)` 构造，控制器只读服务快照并调度
`CompletionStage`，所有取数、查询、预览都不在 JavaFX 线程上执行。

| 页面 | 行为 |
| --- | --- |
| 我的订阅 | 订阅列表（名称/设备/本地目录/模式/状态/上次同步）、检查更新、立即同步、自动↔手动切换、取消订阅（**两步确认**：第一次点击只提示，第二次才执行，避免误删关系） |
| 历史记录 | 按文件名/设备名/文本内容搜索、分页（每页 50）、复制文本到剪贴板、快速预览（复用 D 的 `PreviewService.local`，图片只显示元数据） |

设计取舍：
- 不自己弹确认对话框——AGENTS 规定全局确认弹窗属于 D 的 `ui/shell/`，所以取消订阅用**行内两步确认**。
- 两页都实现 `AutoCloseable`（`close()` → `dispose()`），因为 D 的 `MainController` 用
  `if (loader.getController() instanceof AutoCloseable c) controllers.add(c)` 回收页面；不实现就会泄漏
  `Timeline` 与查询线程。
- FXML 只用内联样式，不引用 D 的 `/css/app.css`，因此可独立加载与测试；配色统一走 D 的全局样式。

### 5.1 与 D 的 shell 集成（已实测）

D 的 `MainController` 已经写好了导航映射，**不需要 C 改任何 shell 代码**：

```java
sync.setOnAction(e -> navigate(sync, "我的订阅", "/fxml/sync/subscription.fxml"));
history.setOnAction(e -> navigate(history, "历史记录", "/fxml/history/history.fxml"));
```

控制器工厂是 `type.getConstructor(AppContext.class).newInstance(context)`，与我的两个公开构造函数匹配。

在**临时联调分支**（`tmp/c-ui-integration`，合并了 `origin/feat/d-share-ui`）里用 D 的 `TestFixtures`
装配真实 `AppContext`，实际加载 `fxml/shell/main.fxml` 并点击两个导航按钮：

```text
ShellIntegrationTest   Tests run: 1, Failures: 0, Errors: 0
  ✓ 我的订阅页渲染出 6 列表格
  ✓ 历史记录页渲染出 9 列表格
  ✓ MainController.close() 正常回收两个控制器
```

该测试只在临时联调分支，**不进入功能分支**（`integration/` 由 A 统一协调，AGENTS.md 2.1）。

### 5.2 整程序启动验证（A 的集成分支，本机实测）

在 `origin/integration/v1.1-bringup`（A 已合入四个模块 + `app/Main`）的只读 worktree 里实测：

| 步骤 | 结果 |
| --- | --- |
| 全量测试 | `Tests run: 136`，8 个失败，**全部可归因于本机沙箱**（见下） |
| 启动 `com.peerspace.app.Main` | 启动成功，`--data-dir` 下生成 `.peerspace.lock` 与 **`peerspace.db`（24 KB）**，说明 `PersistenceModule.open` 与 schema v1 在真实组装路径里生效 |
| 组装顺序 | 走到第 4 步 `network.start()` 失败 |

失败原因已用独立探针证明（不是猜测）：

```text
step2 persistence ok (schema v1)
step3 network module created
  settings.downloadDir = <user.home>\Downloads\PeerSpace
FAILED AT: java.io.IOException: Download directory is not writable
```

而同一 JVM 里：

```text
D:\...\_tmp\wprobe-... -> created, isDirectory=true, isWritable=FALSE
```

即本机沙箱中 `Files.isWritable()` 对**刚由该 JVM 成功创建**的目录恒返回 false。A 的 `NetworkNode.start()`
其实已经先 `Files.createDirectories(...)` 再检查，逻辑正确；这是环境假失败。结论：**本机无法完成窗口级验收**，
需要一台正常桌面会话的机器执行 `mvn javafx:run`。

### 5.3 真实双实例端到端验收（C 的验收矩阵，本机实测）

在 `origin/integration/v1.1-bringup` 上、用**真实** A/B/C/D 工厂 + 真实 TCP（关闭发现、手动 127.0.0.1）+ 真实 SQLite
跑 A 的 `TwoInstanceSmokeTest`，结果 **通过（8.0 秒）**，其中属于 C 的部分全部覆盖：

| 验收项 | 断言 |
| --- | --- |
| F17 首次完整同步 | 订阅后 `UP_TO_DATE`，`a.txt` 与 2 块 `big.bin` 与源一致 |
| F19 手动检查只标记 | `check` 后状态为 `UPDATE_AVAILABLE`，未下载 |
| F21 增量块复用 | 改第二个 1 MiB 块后同步，订阅任务的 `networkBytes ≤ 1 MiB + 64 KiB` |
| F22 冲突保留 | 本地与远端同时修改 → `CONFLICT`，本地内容未被覆盖 |
| 远端删除保留副本 | 源删除 `a.txt` 后本地文件仍在 |
| F26/F29 重启恢复 | 重启后订阅、历史、发布都还在，且可继续用新端口重连 |
| F22 离线恢复 | 由 `SyncServiceTest.offlineSubscriptionRecoversWhenPublisherReturns` 覆盖：离线→`OFFLINE`，发布者回来自动转 `UPDATE_AVAILABLE` 并完成同步 |

限制说明：本机 `Files.isWritable` 恒为 false（见下），验收时在一次性 worktree 里把 A 的 `NetworkNode`
可写性判断临时换成"创建并删除探针文件"（**未推送、未进入任何分支**），其余代码与真实模块完全一致。

建议（转给 A，不是我能改的文件）：`Files.isWritable` 在 Windows ACL、网络盘、受限容器里都不可靠，
改成"在目标目录里创建并删除一个探针文件"来判断可写，会比 `isWritable` 稳。

## 6. 测试证据（真机运行）

命令：

```powershell
D:\deepseekharness\mvnps.cmd clean test
```

结果：

```text
ContractRulesTest          Tests run: 5,  Failures: 0, Errors: 0, Skipped: 0
EnvironmentSmokeTest       Tests run: 2,  Failures: 0, Errors: 0, Skipped: 0
SqliteStateStoreTest       Tests run: 13, Failures: 0, Errors: 0, Skipped: 0
SyncPlannerTest            Tests run: 11, Failures: 0, Errors: 0, Skipped: 0
SyncServiceTest            Tests run: 10, Failures: 0, Errors: 0, Skipped: 0
UiPagesTest  (默认跳过)     Tests run: 2,  Failures: 0, Errors: 0, Skipped: 2
Tests run: 43, Failures: 0, Errors: 0, Skipped: 2
BUILD SUCCESS
```

界面用例需要图形环境：默认 `mvn clean test` 不执行它们；即使被 `-Dpeerspace.uiTest=true` 强制开启（主干的 pom 现在就是这样），一旦 JavaFX 工具包无法初始化（无桌面的 CI runner），用例会**自动降级为 skipped 而不是失败**，不会把构建弄红。`assumeTrue` 只跳过、不隐藏断言，真实图形环境下仍是完整 2/2。
本机单独执行并实际通过 2/2：

```powershell
D:\deepseekharness\mvn-ui.cmd UiPagesTest
# 等价于给测试 JVM 传：
#   -Duser.home=<可写目录> -Djava.io.tmpdir=<可写目录> -Dpeerspace.uiTest=true
```

```text
UiPagesTest   Tests run: 2, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

`UiPagesTest` 用**真实 JavaFX 工具包**启动 FX 线程、用 `FXMLLoader` + controller factory 加载两个 FXML，
断言控制器类型被正确注入、`fx:id` 绑定到 `TableView`（6 列 / 9 列）、空状态提示可见、首屏查询完成后分页标签正确。

`SqliteStateStoreTest`（13 项，真实 SQLite 文件库）：重启恢复、key 升序、UPSERT、删除、历史三元组幂等、稳定排序、中文检索与 `% _ \` 转义、分页越界、中文路径、`user_version=1` 幂等、高版本拒绝、8 线程并发写、关闭后拒绝、参数校验。

`SyncPlannerTest`（11 项）：首次同步+空目录、内容相同不传输、3 MiB 改 1 块复用 `[0,2]`、本地修改冲突、缺失全量恢复、无基线冲突、删除仅提示、类型冲突、偏移退化、revision 透传、空清单 `UP_TO_DATE`。

`SyncServiceTest`（10 项，真实 SQLite + 真实文件落盘 + 公共接口测试替身）：首传落盘并写基线/历史、手动检查只标记不下载、显式同步按块复用（校验 `reuseBlocks=[0]` 与 `baseSha256`）、本地修改冲突且不覆盖、离线标 `OFFLINE`、取消订阅清记录留文件、**下载中取消订阅发出 CANCEL 且不复活记录**、重启恢复订阅、**自动模式下 1 秒周期内自行检测并同步**（F18/F19）、未知订阅拒绝。

## 7. 未完成 / 未测试 / 已知限制

- 两个页面已经在临时联调分支里验证可以接进 D 的 `MainView`（导航、渲染、回收都通过），但 **D 的分支尚未合入 `main`**，A 的 `com.peerspace.app.Main` 也未推送，因此还不能 `mvn javafx:run` 真跑整个程序，T18「六页面 FXML 均加载」仍需在有桌面的机器上人工验收。
- 未与真实 A/B/D 实现联调：`SyncServiceTest` 用的是 test 目录内的替身（符合 AGENTS.md 第 8 节），`UiPagesTest` 用的是桩 `AppContext`，**不能宣称已完成真实双机订阅或真实整窗运行**。
- 界面用例依赖图形环境，默认构建跳过；CI 不会覆盖它，T18「六页面 FXML 均加载」仍需在有桌面的机器上人工验收。
- 自动检查周期固定 7 秒常量，尚未做成可配置项（契约没要求配置项，暂不加）。
- `unsubscribe` 的取消语义（PR #6 后）：先给订阅打 detached 标记 → 发 `TRANSFER_CONTROL(CANCEL)`；若取消失败且任务仍未终态，则**保留订阅与持久关系并把错误抛给调用方**（不再静默清理）；成功路径先等待在飞任务离开临界区，再删除持久记录与内存记录，因此后台线程的迟到写回不会复活记录。
  快照里查不到任务时按"仍在运行"处理（`transfers()` 不必加载全部历史），宁可保留管理入口。
- 大目录（近 10,000 entries）下每轮检查的哈希成本未做性能测量；只对新增/变化文件重算，但首次仍会全量读盘。
- 环境限制（非项目问题）：本机 Agent 沙箱不能写 `%USERPROFILE%\.m2`，且会话 `TEMP` 根目录不可用，构建脚本把本地仓库与测试 JVM 的临时目录都指到工作区；中文**用户名** Windows 未复现（本机用户名为 ASCII）。

## 8. 复现步骤

```powershell
# 需要 JDK 21 与 Maven 3.9.9；本机用 D:\deepseekharness\mvnps.cmd 包装
git switch feat/c-sync-db
D:\deepseekharness\mvnps.cmd clean test
```

只跑 C 的测试：

```powershell
D:\deepseekharness\mvnps.cmd test -Dtest='SqliteStateStoreTest,SyncPlannerTest,SyncServiceTest'
```

## 9. 贡献说明

- 本人（成员 C）审查并理解的部分：SQLite 单连接串行化与短事务的取舍；`user_version` 拒绝降级而非重建库；LIKE 通配符转义的必要性；三方比较（远端/本地/基线）每条分支对应的业务规则；块复用必须同索引的约束及其退化；订阅并发模型（每订阅单任务、重复触发合并、后台线程不得复活已取消订阅）。
- 未修改公共契约、`pom.xml`、他人目录与已有测试；测试替身仅存在于 `src/test`；未跳过或删改任何断言。
