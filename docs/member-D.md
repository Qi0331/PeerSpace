# 成员 D 开发记录

## D1：F23–F25 预览服务（2026-12-10）

- 角色：D，资源共享与界面。
- 分支：`feat/d-share-ui`。
- 基线：`89fb63419cdcdad1a6e7e2bdfbd553f360308a4c`，从 `origin/main` 创建。
- 开工依据：成员收到组长创建分支并开始开发的通知。
- 范围：先交付可独立审查的预览服务，后续小步实现共享授权、资源大厅、审批队列及主窗口。
- 公共接口、协议、数据库 schema、POM 及原测试：均未修改。

### 文件与依赖

生产代码仅位于 `src/main/java/com/peerspace/preview/`：

- `PreviewModule`：契约规定的 `create(RpcClient, RpcRouter, Codec, SourceRegistry)` 工厂。
- `PreviewServiceImpl`：实现 `PreviewService`，注册 `PREVIEW`，处理路径与远端响应校验、后台调度、关闭。
- `AbstractPreviewHandler`：复用元数据读取、文件变化检查和内容解码失败时降级逻辑。
- `ImagePreviewHandler`：PNG/JPG 格式识别、尺寸检查、采样读取、PNG 缩略图输出。
- `TextPreviewHandler`：有界 UTF-8 读取及字符边界截断。

新增测试：`src/test/java/com/peerspace/preview/PreviewModuleTest.java`。只依赖公共契约；测试中的 Codec、RPC 和授权注册表替身不进入生产代码。未合并 A/B 尚在其他远端分支中的实现。

### 行为与实现原理

1. 本地与远程预览统一经过一个后台执行器，单个运行任务、8 个排队名额；队列满返回 BUSY。UI 应异步订阅结果，不能在 JavaFX 线程等待。关闭后拒绝新请求，并使未完成调用异常完成。
2. PNG/JPG 先用 ImageReader 检查真实格式、字节大小、长边及像素数，再用 subsampling 缩小读取；缩略图最长边不超过 1024，编码输出不超过 1 MiB。伪装扩展名、损坏或超限图片降级为元数据。
3. 文本和常见代码扩展名只读取至多 64 KiB 加 1 个探测字节；UTF-8 解码器保留完整字符边界，超限设置 truncated。非法 UTF-8 降级为元数据。HTML 等仅作为纯文本，不执行。
4. 未支持格式仅返回文件信息；文件缺失、目录目标、读取前后文件身份/大小/修改时间变化明确失败。
5. 远程只允许 SHARE 类型，要求相对路径和共享凭据，经 SourceRegistry 按请求设备解析授权。单文件根名必须精确匹配；目录请求只能访问根内文件。逐级检查链接及 Windows 重解析点，读取前后复查真实路径。
6. 接收远程数据时复制负载并验证元数据、UTF-8、大小、真实 PNG 格式与缩略图尺寸；图片在尺寸检查后进行有界解码验证，不信任对方声明。返回元数据不含本地绝对路径。
7. PreviewMeta 沿用契约中的字段，来源由调用方持有的 Peer/本地上下文关联，未增加 DTO 字段。

### 实际验证

环境：Windows 11 x64，JetBrains JDK 21.0.6，Maven 3.9.16。当前 PowerShell 进程设置 JAVA_HOME 和 PATH，未修改系统环境变量。

```powershell
git fetch origin
git switch -c feat/d-share-ui origin/main
git branch --unset-upstream
mvn -B -ntp clean test
```

最后一次完整运行：

```text
ContractRulesTest:     5 passed
EnvironmentSmokeTest: 2 passed
PreviewModuleTest:   17 passed
Tests run: 24, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

覆盖中文代码、UTF-8 截断、非法编码、空文件/缺失文件、PNG 采样、JPEG 转 PNG、损坏/伪装/超长边/超字节数图片、授权目录与单文件预览、越界路径、未授权及其他设备访问、OFFER 拒绝、格式错误请求、远端伪造负载、缓冲区复制、队列上限和重复关闭。Windows 实际创建目录联接点并验证根外访问被拒，测试后移除联接点。

原有 SQLite 和中文路径环境探针仍通过。原有 SLF4J NOP 提示仍存在，本次不修改依赖。

### 未完成、未测试及限制

- 尚未提供 ShareModule、审批 UI、资源大厅、主窗口及预览显示组件；本次不能视为 D 全模块完成。
- 远程路由使用测试专用替身验证，未与 A 的真实 TCP、D 后续共享授权实现或 B 的传输实现联调，未进行真实双机测试。
- 尚未验证 JavaFX 界面运行、快速切换预览时旧结果忽略和等宽文本显示；这些在 UI 实现阶段完成。
- 静态链接及联接点拦截已实测；普通 Java 路径检查不能提供针对恶意本地进程并发替换父目录的完整原子性保障，不能声称已消除全部 TOCTOU 风险。
- 后台 RPC 的连接/读取超时由 A 的 RpcClient 负责；关闭服务会完成调用方 future，运行中的第三方 RPC 是否立即停止依赖其超时与中断行为。
- 无契约变更请求，无新增功能；数据库命名空间尚未使用。

### 合并说明

本次仅新增 D 所有权路径，可独立构建；建议按 F23–F25 小范围审查并合入。A 组装应用时使用规定工厂，向 PreviewModule 注入同一个 SourceRegistry；D 的 SHARE resolver 后续负责凭据、设备绑定和取消发布撤权。完整应用入口仍由 A 负责。
