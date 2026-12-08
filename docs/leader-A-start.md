# 组长 A 开工清单（V1.1）

本清单与 AGENTS.md 一起使用。产品范围 F01–F29 不变；A 的直接职责 F01/F02/F05/F06/F28，协作 F03/F07/F26；负责 A 的两个页面、网络、统一组装、PR 与集成。不是让 A 代替 B/C/D 完成其业务。使用 AI 辅助须符合课程独立完成要求。

## 1. 今天先做 M0，而非直接写业务

- 四人确认 A/B/C/D 分工、可用时间和教师展示预约；共享仓库建议 private。解压本 ZIP，打开含 pom.xml 的根目录，不要新建四套项目。若 V1.0 已入库，则将本包差异作为 A 的基线修订 PR 合入，不覆盖他人代码。
- Windows PowerShell（先确认已安装 JDK 21、Maven、Git）：

```powershell
java -version
javac -version
mvn -version
git --version
mvn clean test
```

`mvn -version` 也要显示 Java 21。任何命令失败、测试被跳过/失败时先修；不能以纯 javac 验证替代 Maven。EnvironmentSmokeTest 是真实 SQLite 驱动探针与 JavaFX 类加载检查，不是 GUI 测试。

若 SQLite 本地库加载失败且怀疑非 ASCII 临时路径，选个人拥有权限的 ASCII 路径（例 `D:\PeerSpaceNative`，须先确认可用且权限受保护，不是硬编码要求）。在新的 PowerShell 中示例：

```powershell
$native = 'D:\PeerSpaceNative'
New-Item -ItemType Directory -Force $native
# 目录 ACL 由本人确认，不向不可信用户开放写入
mvn "-Dorg.sqlite.tmpdir=$native" clean test
```

若需要真实启动也使用该属性，可在新 PowerShell 会话中设置 `$env:JDK_JAVA_OPTIONS = '-Dorg.sqlite.tmpdir=D:\PeerSpaceNative'`（仅示例无空格路径，保留既有 JVM 参数；关闭该会话或恢复旧值即可撤销），然后运行 Maven/Java；不得全局改变系统 temp。若仍失败，保留原始错误、OS/架构/JDK/驱动版本与路径信息（对外分享时去掉用户名等隐私），C 排查，A 不批准失败环境。默认目录可用无需设置。中文用户名风险尚未实测，不等同必然崩溃。

## 2. 创建共享仓库和固定基线

本地所有测试通过后，首次建仓示例（已有仓库不要重复 git init 或覆盖历史）：

```powershell
git init -b main
git add .
git diff --cached --stat
git status
git commit -m "chore: PeerSpace contract v1.1 baseline"
git remote add origin <实际仓库URL>
git push -u origin main
```

把示例 URL 替换为你刚创建的空仓库 URL。邀请 B/C/D；开启 GitHub Actions，检查 `windows-jdk21`；可用时保护 main（PR、非作者审查、通过 CI，不直接推业务代码）。不把 DB、下载目录、token、日志放入仓库。

四人先 clone main、分别执行 `mvn clean test` 并回报 OS、JDK/Maven 版本、提交 SHA、测试数和失败项。至少两台真实电脑提前测试 45455 TCP 互通：在一台上运行仅绑定可信局域网的临时 TCP listener（如 PowerShell `TcpListener`），另一台 `Test-NetConnection -ComputerName <对端IPv4> -Port 45455`，结束立即关闭 listener；若端口冲突换测试端口并记录；遵守防火墙策略，不关闭防火墙。未确认真实互通不能把手动 IP 当万能备选。四台实际演示机都跑环境探针；如果不是最终演示机，M3 补测。

M0 确认通过后：

```powershell
git rev-parse HEAD
git tag -a contract-v1.1.0 -m "M0 verified contract baseline"
git push origin contract-v1.1.0
git switch -c feat/a-network
```

将 tag/commit SHA 与角色分支发给所有人；各自从该 tag 建立分支 `feat/b-transfer`、`feat/c-sync-db`、`feat/d-share-ui`，不是复制文件另建工程。若 M0 尚未通过，可并行审阅契约、设计测试，但不要基于未冻结签名大规模实现。

## 3. A 的实施顺序（每一小步都有测试）

| 顺序 | A 的交付 | 通过条件 |
|---|---|---|
| A1 | `network/`：Codec、帧读取/写入、RpcRouter、错误处理 | 分段 readFully、非法/超长长度、截断帧、错误 requestId、重复注册、超时均测试 |
| A2 | NetworkModule、PeerServer、RpcClient、HELLO、DeviceService、SourceRegistryImpl | 两个独立端口、两个独立数据根的实例互相 HELLO；注册表无授权不返回路径；关闭释放端口；测试替身仅 test |
| A3 | UDP 广播/监听、6秒离线、手动连接、UUID 持久化 | 两台真实电脑发现；同机关闭发现走回环；离线/错端口/重复 UUID；无 UI 阻塞 |
| A4 | **M1-early：与 B 合并最小单文件路径** | 真实 TCP 双端传一个文件并核对 SHA-256；C/D 未就绪仅 test harness 替身，不得声称正式 UI/审批已完成 |
| A5 | 文本发送/确认/历史与设置，Quick/Settings 页面 | 中文文本、拒绝、超限、幂等、设置重启；拖拽与一对多调用 B 接口，A 不实现文件传输 |
| A6 | `app/Main` 统一组装真实工厂与生命周期 | C/D/B 工厂齐全才直接引用；M2 全工程 javafx:run 真实运行；关闭资源 |
| A7 | 持续集成与总验收 | T01–T18 全部真实证据，四机演示及最终 commit/tag |

A1–A3 期间 B/C/D 并行开发，不等 UI 完整。与 B 提前约定最小集成点：GET_MANIFEST+GET_BLOCK，接收端落盘，后续 OFFER/真实审批。A 只实现契约里归 A 的消息；不得重写 B 的传输、C 的 DB 或 D 的资源/UI。

## 4. 组长 PR 审查

- 小 PR、清楚的 F 编号、基线 SHA、改动文件、实际命令与结果；`git diff` 特别检查 pom、contract、测试、异常和边界校验。只审查并批准属于作者的改动；跨所有权改动由对应负责人审查。测试不准删断言、跳过、改期望掩盖缺陷；不吞异常、不硬编码测试数据、不提供生产假实现。
- 合并后立即跑 `mvn clean test`，必要时回退该 PR 而不是改坏公共接口。M1-early 后持续小步集成，不等全部功能写完。公共契约变更需按 AGENTS.md 先审批再合入并同步四人。
- 跟踪课内实际贡献；每个人理解自己的代码。保留真实测试报告和局限，答辩重点网络、可靠传输、增量同步。

## 5. 给 A 的 Agent 的启动提示（只进行 A1）

> 你是 PeerSpace 成员 A 的编程辅助。先读取根目录 AGENTS.md、README.md、pom.xml、docs/leader-A-start.md、contract 全部代码及 fixtures。检查 Git SHA、分支和 JDK/Maven，执行 mvn clean test 并报告真实结果；未完成 M0 时不得声称已验收。仅在 feat/a-network 中实现 A1：Codec、TCP 帧编解码、RpcRouter 及必要的 network 内部辅助类，遵守现有 v1 线协议。先列出文件计划与异常测试，再实现并实际运行测试。不得改公共接口、依赖、他人目录、现有测试以掩盖失败；不新增功能、不写 Main、不实现 B/C/D 业务。报告 diff、测试、未解决事项；任何契约缺口先报告。由我审核后再进入 A2。
