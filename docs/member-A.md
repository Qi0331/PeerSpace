# 成员 A 开发记录（未完成）

本分支基于 `89fb63419cdcdad1a6e7e2bdfbd553f360308a4c`。M0 的其他成员环境、真实双机及正式标签尚无本次验证证据。此记录不是完整交付报告。

## 当前代码

- `network/JsonCodec.java`：Gson 对象编解码，禁止通过 Path 适配器编码本地路径。
- `network/Frames.java`：4 字节大端长度、UTF-8 对象与有界原始载荷的读写；先验证长度再分配，用 `readFully` 处理分段。
- `network/Envelopes.java`：部分请求和响应信封校验，包括版本、类型、UUID、响应关联和载荷类型。尚未提供完整错误映射和信封构造，不能作为完整 A1。
- `network/Router.java`：线程安全地注册和分派处理器；重复注册失败。
- `network/SourceRegistryImpl.java`：按来源类型分派注册的 resolver，自身不打开文件；未注册或不完整引用返回空。
- `app/StartupOptions.java`：解析三项启动参数；不初始化目录或启动应用。
- `ProtocolPrimitivesTest`、`StartupOptionsTest`：夹具帧、分段、长度和截断、对象限制、重复注册、请求 ID 和启动参数的局部测试。

## 尚未实现

完整 A1 信封构造、协议错误映射和全面异常验证；A2 TCP 服务和客户端、`NetworkModule`、HELLO、关闭管理；A3 UDP 与设备管理、持久化；A4 测试替身和真实 B 联调；A5 文本、审批、历史、快速互传和设置页面；A6 数据目录独占、SQLite 环境检查、生命周期和正式入口；A7 完整审查和验收。F01、F02、F05、F06、F28 均未完成，F03、F07、F26 的 A 侧协作尚未完成。

正式组装需要 B `TransferModule`、C `PersistenceModule` 和 `SyncModule`、D `ShareModule`、`PreviewModule`、`ApprovalModule`、`MainView` 的真实实现，之后按 AGENTS.md 3.2 的顺序接入。当前没有完整 Main，也没有验证 `javafx:run`。真实双机 UDP、双端文件传输和 GUI 均未验证。

## 已运行的验证

Windows 11，Maven 3.9.11 使用 JDK 21.0.12.1：基线 `mvn -B -ntp clean test` 7 项通过；加入上述代码后 `mvn -B -ntp clean package` 13 项通过、0 失败、0 跳过。命令行 `java` 与 `javac` 当前指向 JDK 17，和 Maven 使用的 JDK 21 不一致，应在后续运行纯 Java 命令前明确选用 JDK 21。SQLite 探针打印 SLF4J 无绑定警告，测试成功。

## 学习线索

`Frames.read` 用 `DataInputStream.readFully` 保证 TCP 分段不会被误认为完整消息，同时先检查长度限制；`Router.register` 和 `SourceRegistryImpl.register` 用 `putIfAbsent` 在并发时保证同一键只能注册一次；`StartupOptions.parse` 在创建任何运行资源前验证参数。它们尚未连接成运行中的网络，因此不能据此推断线程或 Socket 生命周期正确。
