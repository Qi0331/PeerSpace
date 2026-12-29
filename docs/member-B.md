# B 组：可靠文件传输

基线：`89fb63419cdcdad1a6e7e2bdfbd553f360308a4c`。实现位于 `transfer/` 和 `ui/transfer/`；公共契约、POM 与其他成员目录未改动。

## 接口与接入

- `TransferModule.create(...)` 注册 B 拥有的 `OFFER`、`OFFER_STATUS`、`TRANSFER_CONTROL`、`GET_MANIFEST`、`GET_BLOCK` 处理器，并向 A 的 `SourceRegistry` 注册 OFFER 解析器；构造时不监听网络。`start()` 恢复本地任务。`close()` 停止执行器、保存中断状态。
- A 提供 `RpcClient`、`RpcRouter`、`Codec`、`DeviceService` 和 `SourceRegistry`；C 提供 `StateStore`；D 提供 `ApprovalService`。B 仅通过这些公共接口调用，不依赖其实现类。
- D 对 SHARE 授权后调用 B 的 `manifest`、`download`；C 构造 `DownloadSpec` 的 `FilePlan`（包括 `baseSha256`、`reuseBlocks`），B 按相同索引复用已经校验的旧块，其余块经 `GET_BLOCK` 拉取，最终整文件校验。C 仍负责差异规划和订阅状态。
- 当前默认界面由 JavaFX WebView 加载。传输中心由 `src/main/resources/web/app.js` 的 `renderTasks()` 渲染，通过 `HtmlDesktop` 调用传输服务。旧版 FXML 保留用于回归测试。

## 持久化与任务语义

- `transfer.tasks`：任务状态、方向、对端 UUID、清单、目标路径、文件计划、临时文件路径、已验证块、已提交文件、进度与网络字节。路径存为字符串，不进入网络 JSON。
- `transfer.offers`：发出/收到的 OFFER、对端 UUID、决定与取消标记。重启后未决定的请求拒绝；非终态任务标为 INTERRUPTED，用户可用原 ID 继续。
- `HistoryItem` 在完成、失败、拒绝、冲突或取消时 upsert；`networkBytes` 统计接收的块 payload（含重试），复用块不计网络流量。发送端通过 `OFFER_STATUS` 读取接收端权威状态。
- 临时文件与目标同目录；每块写盘并同步后才持久化该块完成标记。恢复时重新散列已记录块；全文件 SHA-256 匹配后尝试原子移动。若文件系统不支持原子移动则明确失败，不先删除目标文件。

## 自动化测试记录（2026-12-29）

在 Windows 11 上从 [main 的 4515254](https://github.com/Qi0331/PeerSpace/commit/4515254dc4243b055933ad2b21b58bf741bf12f7) 建立独立工作目录，使用 Microsoft OpenJDK 21.0.13.1 和 Maven 3.9.16 执行 `mvn -B -o clean test`。本机已有依赖缓存。首次构建可去掉离线参数 `-o`。

全项目共运行 **152 项**，失败、错误和跳过均为 0。下表列出的测试类计入总数。结果由 Maven 输出和 `target/surefire-reports/TEST-*.xml` 交叉核对。

| 测试类 | 通过数 | 验证内容 |
| --- | ---: | --- |
| [TransferModuleTest](../src/test/java/com/peerspace/transfer/TransferModuleTest.java) | 15 | 真实文件读写，覆盖目录、并发、暂停、取消、续传、坏块拒收、增量复用和目标保护 |
| [TwoInstanceSmokeTest](../src/test/java/com/peerspace/integration/TwoInstanceSmokeTest.java) | 2 | 本机回环联调，覆盖多接收端任务隔离及传输、共享、预览与订阅协作 |
| [SyncServiceTest](../src/test/java/com/peerspace/sync/SyncServiceTest.java) | 16 | 首次订阅、手动检查、增量更新、冲突保护与退订等 |

![Maven 日志窗口截图，筛选显示上述三个测试类及全项目汇总](b-maven-4515254.png)

### F11 断点续传回归

- `restartBetweenBlocksRetriesOnlyCurrentBlock` 在第 0 块返回后替换发送端。断言块请求序列为 `[0, 1, 1]`，共获取两次文件清单，实际数据载荷与文件大小一致，最终文件逐字节一致。
- `changedRevisionStopsBeforeRetry` 验证清单版本变化时终止，避免混用不同版本的数据。
- `secondStaleResponseStopsWithoutAnotherRefresh` 验证第二次收到 `STALE_SOURCE` 时停止，避免无限重试。

### 验证边界

传输专项使用 RPC、存储和审批测试替身。回环集成测试使用本机多个实例。跨电脑订阅更新、真实热点断连恢复和人工审批操作仍需另做真机验证。
