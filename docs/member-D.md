# 成员 D：资源共享与界面交付记录

## 本次交付概况

- 角色：D（资源共享与界面）。
- 开发分支：`feat/d-share-ui`。
- 统一基线：`89fb63419cdcdad1a6e7e2bdfbd553f360308a4c`。
- 初次预览提交：`0601c824aa3d94218fe367385320817914a7afb9`（2026-12-10）。
- 本轮完成日期：2026-12-11。
- 本轮范围：补齐 D 负责的生产模块与界面，覆盖 F13–F16、F23–F25；资源下载使用 B 的服务、订阅入口使用 C 的服务，不重写其业务。
- 公共契约、协议、POM、数据库 schema、原有基线测试及其他成员目录：均未修改。

本记录中的“完成”指 D 自身生产代码、模块测试和本机联调交付；不等于整个 PeerSpace 已组装完成或四设备验收通过。

## 1. 产出及路径所有权

| 路径 | 作用 |
| --- | --- |
| `src/main/java/com/peerspace/resource/ShareModule.java` | 契约规定的共享模块工厂 |
| `src/main/java/com/peerspace/resource/ShareServiceImpl.java` | 发布、恢复、浏览、审批协议、凭据及撤权 |
| `src/main/java/com/peerspace/resource/ResourcePaths.java` | 资源路径与重解析点检查 |
| `src/main/java/com/peerspace/preview/` | 本地/远程图片、文本、代码和文件信息服务（此前 D1 提交） |
| `src/main/java/com/peerspace/ui/shell/` | MainView、MainController、ApprovalModule、全局审批队列 |
| `src/main/java/com/peerspace/ui/resource/` | ResourceController、下载编排 ResourceActions、公共 PreviewPane |
| `src/main/resources/fxml/shell/main.fxml` | 一个主窗口、六项导航、页面容器 |
| `src/main/resources/fxml/resource/resource.fxml` | 附近共享、我的发布、文件清单及右侧预览 |
| `src/main/resources/css/app.css` | 统一浅色样式、导航、按钮、状态与等宽预览 |
| `src/test/java/com/peerspace/preview/` | 预览测试 |
| `src/test/java/com/peerspace/resource/` | 共享测试、测试替身和可选真实模块联调入口 |
| `src/test/java/com/peerspace/ui/resource/` | 下载规划与不覆盖测试 |
| `src/test/java/com/peerspace/ui/shell/` | 真实 JavaFX 窗口、FXML、导航、审批与预览交互测试 |

跨模块仅使用 `Contracts.*`。没有新增生产 Main、数据库实现、传输执行器或网络协议；测试替身全部位于 test 目录。`RealModulesSmoke` 是 test-only main，不是第二个应用入口。

## 2. 工厂与组装说明（供 A 使用）

以下已有签名完全保持 AGENTS.md：

```java
ShareModule.create(rpc, router, codec, devices, transfers, sources, store, approval);
PreviewModule.create(rpc, router, codec, sources);
ApprovalModule.create();                 // FX 线程
MainView.show(stage, appContext);         // FX 线程
```

共享模块工厂只注册 LIST_SHARES、ACCESS_REQUEST、ACCESS_STATUS 和 SHARE resolver，不监听端口。预览工厂注册 PREVIEW。`shares.start()` 在后台恢复发布和授权，完成前 handler 返回 BUSY；继续遵守 shares → transfers → network → sync 的启动顺序与契约中的逆序关闭流程。

`MainView` 为每个 FXML controller 通过 `public XxxController(AppContext)` 注入同一个上下文，不创建业务服务。已按规定路径接入六页。A/B/C 页面没有合入 D 分支时显示明确的“页面尚未合入”错误，未伪造其功能。A 组装正式应用时不需修改 D 的路由约定。

主窗口隐藏时停止 D 页面定时器并关闭全局审批队列；业务服务仍由 A 按契约生命周期关闭。`ApprovalModule.create()` 返回的实际服务也实现 AutoCloseable，便于启动失败时释放已创建审批服务。

## 3. 功能实现及原理

### F13–F15：发布与浏览

- 文件与文件夹均可主动发布、取消；发布前 UI 说明资源元数据对局域网可见，内容仍需批准。
- 复用 B 的 `TransferService.scan` 获取清单和大小快照，不另写生产扫描/哈希算法。
- 发布相同本地路径保留稳定 UUID，并发重复发布也只保留一项；取消后重新发布使用新 UUID。
- LIST_SHARES 只包含 ResourceInfo，不含绝对路径或 token；附近资源按在线设备手动浏览/刷新。
- 资源和设备 UI 使用 500ms 非阻塞服务快照刷新。资源失效、离线、空列表、等待授权和失败均有文字状态。

### F16：授权与下载

- ACCESS_REQUEST 先持久化 PENDING 并立即返回，再异步排队审批；约每 1 秒轮询 ACCESS_STATUS，网络暂时失败仍用同一业务 ID 重试。
- 同设备、同 ID、同参数不重复弹窗；同 ID 参数不同拒绝。STATUS 与凭据均核对请求设备 UUID。
- 批准使用 SecureRandom 生成 32 字节、Base64 URL-safe 无填充 token，绑定资源与设备；持续访问范围在确认框说明。
- 默认审批超时 60 秒。拒绝、窗口关闭、超时均拒绝访问；重启后 PENDING 转为 REJECTED，ACCEPTED 保留原凭据。
- 取消发布先移除持久资源，再撤销授权；即使后续清理授权记录失败，资源不存在时也不能使用旧 token，重启仍拒绝。
- 持久化失败明确抛异常；后台审批落盘失败后服务拒绝继续访问，不能把内存批准冒充已持久化成功。
- ResourceActions 按 authorize → B.manifest → 全量 FilePlan → B.download 编排下载。只负责选择不覆盖的目标名称和生成计划，不执行文件传输或写传输历史。
- 文件重名选 `文件 (1).扩展名`；目录选独立新根，保留相对结构和空目录。名称在任务终态前由页面编排器保留，避免并发选到同名；B 仍负责实际写盘时的冲突检查。
- 订阅按钮仅对目录启用，选择本地目录后调用 `context.sync().subscribe(peer, resourceInfo, localRoot, autoDefault)`，不实现 C 的同步算法。

### F23–F25：预览与文件信息

- AbstractPreviewHandler 复用元数据、文件变化检查与解码失败降级；ImagePreviewHandler 和 TextPreviewHandler 使用真实继承及多态。
- 图片只处理 PNG/JPG：先检查实际格式和契约的文件大小、长边、像素数，再以 subsampling 读取；PNG 缩略图最长边 ≤1024，负载 ≤1 MiB。
- 文本/代码按 UTF-8 有界读取，最多 64 KiB，加 1 字节探测截断，保留完整字符边界；界面等宽、只读显示，不执行 HTML 或代码。
- 不支持、损坏或超限内容降级为文件信息；文件名、类型、大小、修改时间及本地/远端来源明确显示。
- 远程必须为经 SHARE resolver 验证的资源。请求与真实路径限定在授权根；链接、Windows 目录联接点及非法相对路径拒绝。
- 接收端再次验证远端元数据、UTF-8、负载长度和真实 PNG 头/尺寸，再交给 JavaFX 显示。
- 预览服务每实例只有 1 个解码任务和 8 个排队名额。PreviewPane 只保留正在运行与最新待选请求，忽略旧结果，快速切换不会不断堆积预览任务。

### 公共 UI

- 一个 Stage、六项导航、FXML 页面容器，统一 `/css/app.css`，最小窗口 1000×650。
- 资源页分为附近共享与我的发布，右侧统一预览组件；提供文件/目录发布、取消发布、浏览、下载、远程/本地预览、订阅入口。
- 全局审批队列最多 64 项，FX 线程依次 `Alert.show()`，不使用 showAndWait 阻塞网络 worker。窗口隐藏与应用关闭也使等待结果完成为 false。
- 文件检查、扫描、RPC、数据库操作均在后台；FX 回调只更新控件，不 join/get 服务 future。

## 4. D 私有持久化格式

仍由 C 的 StateStore 实现真实 SQLite，D 不直接执行 SQL。

### `share.resources`

key 为 resource UUID，JSON 字段：

- `id`：资源 UUID；
- `path`：仅本地使用的绝对路径字符串；
- `info`：公共 ResourceInfo 的 id/name/directory/size/modifiedAt；
- `publishedAt`：首次发布时间，Unix 毫秒。

### `share.grants`

key 为访问请求 UUID，JSON 字段：

- `requestId`、`resourceId`、`peerId`：请求、资源与设备 UUID；
- `purpose`：DOWNLOAD/PREVIEW/SUBSCRIBE；
- `decision`：PENDING/ACCEPTED/REJECTED；
- `token`：仅 ACCEPTED 时有效的本地授权凭据；
- `createdAt`：Unix 毫秒。

恢复时验证记录，损坏不能假装空数据库。失去对应资源的授权和未决请求恢复为拒绝。token 不打印、不进入列表或 Git；测试仅使用占位符和临时数据。

## 5. 实际测试证据

环境：Windows 11 x64；本机 JetBrains OpenJDK 21.0.6；Maven 3.9.16。沿用仓库外的会话环境脚本，不修改系统环境变量。

```powershell
git -c credential.helper=manager fetch origin
git merge --ff-only origin/main
mvn -B -ntp clean test
git diff --check
```

完整测试结果：

```text
ContractRulesTest          5
EnvironmentSmokeTest      2
PreviewModuleTest         17
ShareModuleTest           15
ResourceActionsTest        4
ShellAndResourceUiTest     6
Tests run: 49, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

测试涵盖：文件/目录发布与并发幂等、资源列表隐私、授权设备绑定、重复请求、拒绝与实际运行超时、晚到批准不复活、取消发布与重启撤权、PENDING/ACCEPTED 恢复、存储异常、离线与关闭；下载交给 B、重名不覆盖、目录相对路径和空目录；以及原有预览和 SQLite/中文路径测试。

JavaFX 测试真实启动 toolkit，加载两份 D 的 FXML、注入 AppContext 并显示窗口，测试六导航的路由/缺失反馈、资源浏览到文本预览、等宽只读显示、审批排队/允许/关闭/超时、快速切换丢弃旧结果。实际窗口截图为 `target/d-resource-ui.png`，已目视检查布局。测试需要可用图形会话，未用跳过测试掩盖缺少 GUI 环境。

已修复测试发现的实际问题：订阅调用参数类型、controller 初始化次序、底层审批窗口隐藏后 future 不完成，以及下载目录创建前的链接检查。未修改旧测试或降低断言。

### A+B+D 真实 TCP 回环联调

只读导出其他分支的现有源码，在仓库外 work 目录编译，没有将其他成员代码复制到 D 的生产目录、提交或修改。参与版本：

- A `origin/draft/a-network`：`bfacb5883979a3ec74753d618d004e6b2674bae4`。
- B `origin/feat/b-transfer`：`b340a88315b5fdd73eb63273b98c38ddb3e3b6e2`。
- D：本分支生产模块；测试入口 `com.peerspace.resource.RealModulesSmoke`。

执行过程：

```powershell
git archive --format=zip --output=../work/a-network-smoke.zip origin/draft/a-network src/main/java/com/peerspace/network
git archive --format=zip --output=../work/b-transfer-smoke.zip origin/feat/b-transfer src/main/java/com/peerspace/transfer
# 解压到 ../work/real-module-sources；用当前 Surefire java.class.path 编译这些原样源码。
javac -encoding UTF-8 -cp <Surefire classpath> -d ../work/real-module-classes <导出的 Java 文件>
java -cp <real-module-classes + Surefire classpath> com.peerspace.resource.RealModulesSmoke <全新隔离目录>
```

实际通过 7 项检查：

```text
PASS real TCP resource browsing
PASS real TCP authorized UTF-8 preview
PASS real B file transfer completion
PASS download SHA-256 equality
PASS real B non-overwriting repeated download
PASS real B folder download with empty directories
PASS real TCP revoked credential rejected
```

该联调使用两套真实 A 网络与 B 传输实例、不同 TCP 端口/数据目录、关闭 UDP；StateStore 和自动接受的 ApprovalService 仅为 test-only 替身。不能冒充 C 的真实数据库联调、真实用户审批或两台物理电脑测试。真实 JavaFX 审批另由上述 GUI 测试验证。

## 6. 已知边界与后续组装验收

1. D 的职责代码已齐，A 的 Main 与 C 的正式持久化/同步模块不在本分支中；未擅自补写。因此不能宣称当前 D 分支可直接 `mvn javafx:run` 启动完整产品。
2. A/B 真实网络与传输回环已测；C 的 SQLite 实现、重启全链路、自动同步及四台真实设备仍需团队联调。原 EnvironmentSmokeTest 的 SQLite 中文路径探针通过，不等于 C 业务数据库已完成。
3. D 窗口和资源页已真实加载。其他四页须由各所有者合入后再验证全部六页的最终 FXML；当前缺页提示是明确错误反馈。
4. 静态路径、链接/联接点防护已测。Java 常规路径复查不能保证抵御恶意本地进程并发替换父目录的全部 TOCTOU 情况，不承诺强身份认证或传输加密。
5. RPC 连接/读取超时与 B 的在途传输关闭遵循各模块实现；D 关闭会使自身等待 future 结束，不能保证第三方阻塞调用瞬间退出。
6. 资源元数据为发布时快照，再次发布同一路径可刷新；文件内容由 B 每次清单检查，不把旧大小快照当作内容校验。
7. 授权与资源记录设置 MAX_ENTRIES 上限，超限明确报错；不会无限接收等待任务。
8. 原有 SLF4J NOP 日志提示、classpath 工程的 JavaFX unnamed-module 提示仍存在；依照统一技术栈未修改 POM、日志依赖或模块结构。
9. 本地测试与回环不代替 GitHub Actions、真实双机/四机和最终打包验收；本轮未创建 PR 或声称远端 CI 通过。

## 7. 合并与贡献说明

建议组长按 D 路径审查后合并，不修改公共契约。A 的应用组装按第 2 节注入真实服务；C 的订阅/历史页面通过公共接口复用共享授权或预览。D 不访问其他模块私有命名空间。

成员需要能解释：接口依赖与工厂注入、PreviewHandler 的继承和多态、有界线程池、JavaFX 线程回调、审批状态机与幂等、授权持久化及撤销、receiver-pull 下载编排、UTF-8 边界与图片采样、安全路径复查和实测局限。本记录是实现说明与测试证据，最终课程报告需由成员理解、审查并结合团队实测编写。

## 8. 功能设计复查与修复（2026-12-11）

复查依据为 AGENTS.md 的发布生命周期、取消发布撤权、非阻塞快照与 UI 状态要求。D 的既定功能范围均已有对应实现，复查发现并修复两处异常流程缺陷：

1. **晚到扫描使已取消资源重新发布。** 对已发布资源发起扫描刷新后，若扫描期间取消发布，旧实现会在扫描结束时再次写入资源。现对正在扫描的同一路径维护生命周期版本，取消发布递增版本；旧扫描结果明确返回 CONFLICT，不能恢复已取消资源。版本只随正在执行的扫描保留，结束后释放，不无限积累路径记录。
2. **无关设备上线清空当前浏览选择。** 更新 ComboBox 数据时原先触发了设备切换监听，清空资源列表。现将设备快照刷新与用户切换区分；同 UUID 保持选择和资源内容，地址更新同步到后续预览，只有真正切换设备或所选设备离线时才清空授权上下文及页面。

两项新增回归测试在修复前均真实失败，修复后通过；没有修改原有断言。

最新完整运行：`mvn -B -ntp clean test`，**51 项，Failures 0、Errors 0、Skipped 0，BUILD SUCCESS**。其中共享测试为 16 项，JavaFX 测试为 7 项，其他数量不变。使用全新隔离目录重新执行 RealModulesSmoke，上述 7 项真实 TCP 联调检查再次全部通过。

复查结论：D 的功能设计覆盖既定范围，主要流程与本轮发现的并发/交互问题已有验证；第 6 节列出的 C 模块、其他页面、真实多机与最终组装边界仍需团队验收，不能以此宣称整个产品已全部验收。

## 9. 第二轮独立复查（2026-12-11）

再次复查模块边界和异步回调，新增测试先复现、再修复以下问题：

- **设备名兼容性**：原 D 校验限定 255 字符，比 A 的 2 KiB 发现帧限制更严格，导致部分合法设备无法浏览共享。现允许该网络限额内的 UTF-8 设备名，并拒绝空白及控制字符；未修改 A 或公共契约。
- **长扩展名元数据**：原预览接收端将 type 限制为 64 字符，服务端却可能返回合法文件名中更长的扩展名。现与文件名上限兼容，仍验证类型长度与控制字符，未知格式可以只显示信息。
- **资源不存在时的重试**：远端明确返回 NOT_FOUND 时原客户端仍重试到约 90 秒。现将远端资源不存在作为最终错误；本地设备暂时离线及普通传输 IOException 仍可重试。另用丢失首次授权响应的测试验证业务请求 ID 不变、只审批一次。
- **本地/远程预览切换竞态**：等待远程授权时改选本地文件，旧授权结果会重新显示远程内容。现用独立的预览选择版本隔离回调，本地选择使旧远程预览失效，又不打断资源列表浏览请求。

最新 `mvn -B -ntp clean test`：**56 项，Failures 0、Errors 0、Skipped 0，BUILD SUCCESS**。分类为公共契约 5、环境探针 2、预览 18、共享 19、下载编排 4、真实 JavaFX 8。A+B+D 的 7 项真实 TCP 回环检查再次全部通过，使用全新隔离目录。

本轮没有新增功能、修改其他成员代码或调整公共契约。第 6 节的团队集成与多机验收边界保持不变；测试通过并不构成“已穷尽所有缺陷”的承诺。
