# B 组：可靠文件传输

基线：`89fb63419cdcdad1a6e7e2bdfbd553f360308a4c`。实现位于 `transfer/` 和 `ui/transfer/`；公共契约、POM 与其他成员目录未改动。

## 接口与接入

- `TransferModule.create(...)` 注册 B 拥有的 `OFFER`、`OFFER_STATUS`、`TRANSFER_CONTROL`、`GET_MANIFEST`、`GET_BLOCK` 处理器，并向 A 的 `SourceRegistry` 注册 OFFER 解析器；构造时不监听网络。`start()` 恢复本地任务。`close()` 停止执行器、保存中断状态。
- A 提供 `RpcClient`、`RpcRouter`、`Codec`、`DeviceService` 和 `SourceRegistry`；C 提供 `StateStore`；D 提供 `ApprovalService`。B 仅通过这些公共接口调用，不依赖其实现类。
- D 对 SHARE 授权后调用 B 的 `manifest`、`download`；C 构造 `DownloadSpec` 的 `FilePlan`（包括 `baseSha256`、`reuseBlocks`），B 按相同索引复用已经校验的旧块，其余块经 `GET_BLOCK` 拉取，最终整文件校验。C 仍负责差异规划和订阅状态。
- D 主界面按契约加载 `/fxml/transfer/transfer.fxml`，用 controller factory 注入 `AppContext`。控制器构造函数为 `TransferController(AppContext)`，页面每 500 ms 读取不可变任务快照；按钮通过异步 `control` 操作。

## 持久化与任务语义

- `transfer.tasks`：任务状态、方向、对端 UUID、清单、目标路径、文件计划、临时文件路径、已验证块、已提交文件、进度与网络字节。路径存为字符串，不进入网络 JSON。
- `transfer.offers`：发出/收到的 OFFER、对端 UUID、决定与取消标记。重启后未决定的请求拒绝；非终态任务标为 INTERRUPTED，用户可用原 ID 继续。
- `HistoryItem` 在完成、失败、拒绝、冲突或取消时 upsert；`networkBytes` 统计接收的块 payload（含重试），复用块不计网络流量。发送端通过 `OFFER_STATUS` 读取接收端权威状态。
- 临时文件与目标同目录；每块写盘并同步后才持久化该块完成标记。恢复时重新散列已记录块；全文件 SHA-256 匹配后尝试原子移动。若文件系统不支持原子移动则明确失败，不先删除目标文件。

## 本地验证

`mvn clean test` 在 Windows / JDK 21 下通过。B 的测试用仅位于 `src/test` 的 RPC、Store、Approval 等替身，实际读写文件并覆盖：中文文件、目录和空目录、暂停继续、取消清理、重启续传、坏块拒收、相同位置块复用及并发上限。M0 原有测试保持不变。

## 联调与限制

- 当前基线只有公共接口，没有 A/C/D 的生产实现和应用入口；尚未完成真实 TCP 双机传输、真实 SQLite 状态库、真实审批弹窗或运行 JavaFX 主界面。测试替身不是生产实现。
- A/B 首次联调需验证：真实 HELLO/RPC 分帧、OFFER 审批轮询、单文件落盘后两端 SHA-256 一致；随后接入 C/D 真实工厂，再测断网、重启、授权失效、Windows 联接点与目标竞争写入。
- UI 的 FXML 已随模块提供，待 D 的 MainView 实际加载；当前 Maven 测试只验证编译与资源打包，不证明 GUI 已启动。
