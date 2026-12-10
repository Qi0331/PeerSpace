# 成员 C 实现说明与交付记录

角色：**C** —— 文件同步与数据库
基线：`89fb63419cdcdad1a6e7e2bdfbd553f360308a4c`（V1.1 契约基线）
分支：`feat/c-sync-db`
覆盖功能编号：F29（SQLite + JDBC 持久化）、F26/F27（历史持久化与检索）、F17–F22（订阅与增量同步，计划层）

> 本文件按 AGENTS.md 2.1 的所有权要求编写：记录 C 的实现、命名空间私有 JSON 字段、测试证据与未完成项。

## 1. 已交付（M1）

| 文件 | 作用 |
| --- | --- |
| `persistence/PersistenceModule.java` | 契约中的固定工厂 `public static StateStore open(Path databasePath)`；负责原生库目录防护、目录创建、schema 初始化，任一步失败抛 `StoreFailure` |
| `persistence/SqliteStateStore.java` | `StateStore` 的 SQLite 实现：单连接 + 可重入锁串行化，全部参数化 SQL，`SQLException` 一律转 `StoreFailure` |
| `persistence/SqliteSchema.java` | schema v1 建表、`user_version` 版本检查与拒绝降级 |
| `persistence/SqliteNativeEnv.java` | AGENTS.md 7.2 的原生库解压目录防护（`org.sqlite.tmpdir`） |
| `resources/db/schema-v1.sql` | 建表脚本（C 拥有的 `resources/db/`） |
| `sync/SyncPlanner.java` | 订阅差异计划算法（纯逻辑，无 I/O 写入、无网络） |
| `sync/SyncPlan.java`, `sync/SyncBaseline.java`, `sync/SyncConflict.java` | 计划结果、文件基线、冲突项的不可变模型 |

## 2. 数据库设计

### 2.1 表结构（schema v1）

与 AGENTS.md 7.1 完全一致，未增删列：

- `state_entries(namespace, entry_key, json, updated_at)`，主键 `(namespace, entry_key)`，按 `(namespace, entry_key)` UPSERT。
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

| namespace | 状态 | 说明 |
| --- | --- | --- |
| `sync.baselines` | **已定稿数据结构** | 每个订阅一条记录，JSON 为 `{"revision":"...","files":[{"path":"a/b.txt","sha256":"…64位小写…","size":123,"blockHashes":["…","…"]}]}`，对应 `SyncBaseline` |
| `sync.subscriptions` | **尚未实现（M2）** | 计划字段：`peerId`、`resourceId`、`sourceToken`、`localRoot`、`autoUpdate`、`lastSyncAt`、`state`、`activeTaskId`、`remoteRevision`；落地时在此补全并固定 |

未实现前不得由其他模块写入这两个命名空间。

## 3. 订阅差异计划算法（F17–F22 的计划层）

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
| 远端为空目录 | 进 `directories`（含空目录） |

补充约定：
- 只比较**相同索引**的块，不实现滚动哈希；插入字节导致偏移时自然退化为全量（`shiftedContentFallsBackToFullDownload` 覆盖）。
- `SyncPlan.state()`：有冲突 → `CONFLICT`；有下载/建目录/删除提示 → `UPDATE_AVAILABLE`；否则 `UP_TO_DATE`。
- 基线**只在文件真正落盘并校验哈希后**才允许更新；远端删除后不清除基线，以便同一路径重新发布时区分"本地修改"与"远端恢复"。

## 4. 测试证据（真机运行）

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
Tests run: 31, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

`SqliteStateStoreTest`（13 项，真实 SQLite + 临时文件，非内存库）：

| 用例 | 覆盖点 |
| --- | --- |
| `stateSurvivesReopen` | 关闭重开后数据仍在（F26/F29 崩溃恢复前提） |
| `listIsSortedByKeyAndPutReplaces` | key 升序快照、UPSERT 覆盖旧值 |
| `removeDeletesOnlyTargetEntry` | 删除只影响目标项，删除不存在项不报错 |
| `historyUpsertReplacesSameIdentity` | 同 `(id,kind,direction)` 覆盖；不同 kind 是另一条记录 |
| `historyOrdersByTimeDescThenStableKeys` | time DESC + id/kind/direction 稳定排序 |
| `searchMatchesChineseAndEscapesWildcards` | 中文匹配、`%`/`_`/`\` 转义、设备名与文本内容参与匹配 |
| `searchValidatesLimitAndOffset` | limit 1–200、offset ≥ 0 越界拒绝、分页正确 |
| `unicodeDatabasePathWorks` | 中文目录+中文文件名下建库读写 |
| `schemaVersionIsOneAndReopenIsIdempotent` | `user_version=1`、二次打开不重建不丢数据 |
| `unknownNewerSchemaIsRejected` | 高版本库拒绝启动且不破坏数据 |
| `concurrentWritersStayConsistent` | 8 线程 × 25 次并发写入无异常、计数准确 |
| `closedStoreRejectsUseAndCloseIsIdempotent` | 关闭后调用报错、`close()` 幂等 |
| `invalidArgumentsAreRejected` | 空参数/空 JSON/null item/null path 均拒绝 |

`SyncPlannerTest`（11 项）：首次同步+空目录、内容相同不传输、块复用（3 MiB 改 1 块 → 复用 `[0,2]`）、本地修改冲突、本地缺失全量恢复、无基线冲突、远端删除仅提示、文件/目录类型冲突、偏移退化全量、revision 透传、空清单即 UP_TO_DATE。

## 5. 未完成 / 未测试 / 已知限制

- `SyncModule.create(...)` 与 `SyncService` 的真实实现**尚未提交**（订阅持久化、`check`/`sync` 编排、5–10 秒自动检查、离线恢复）。当前只交付其纯逻辑核心 `SyncPlanner`。
- `sync.subscriptions` 命名空间 JSON 字段尚未落地。
- 订阅/历史两个 FXML 页面（`ui/sync/`、`ui/history/`）未开始，依赖 D 的主窗口与 `AppContext`。
- 未与真实 A/B/D 实现联调：`SyncPlanner` 只用单元测试验证，未跑过真实双机订阅。
- 环境限制（非项目问题）：本机 Agent 沙箱不能写 `%USERPROFILE%\.m2`，构建加 `-Dmaven.repo.local=<工作区内路径>`；中文**用户名** Windows 未复现（本机用户名为 ASCII）。

## 6. 复现步骤

```powershell
# 需要 JDK 21 与 Maven 3.9.9；本机用 D:\deepseekharness\mvnps.cmd 包装
git switch feat/c-sync-db
D:\deepseekharness\mvnps.cmd clean test
```

只跑 C 的测试：

```powershell
D:\deepseekharness\mvnps.cmd test -Dtest='SqliteStateStoreTest,SyncPlannerTest'
```

## 7. 贡献说明

- 本人（成员 C）审查并理解的部分：SQLite 单连接串行化与短事务的取舍、`user_version` 拒绝降级而非重建库、LIKE 通配符转义的必要性、三方比较（远端/本地/基线）中每条分支对应的业务规则、块复用必须同索引的约束及其退化行为。
- 未修改公共契约、`pom.xml`、他人目录与已有测试；未使用测试替身冒充正式实现；未跳过或删改任何断言。
