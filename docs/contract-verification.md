# 基线验证记录 V1.1.0

本次从原始 V1.0 ZIP 解包修订，保留原始 ZIP 不动。F01–F29、现有公共接口/DTO 签名、网络协议 v1、协议夹具、依赖版本和原有测试均未改变。POM 项目版本升级到 1.1.0-SNAPSHOT；新增预览常量与纯元数据校验方法、单元测试、环境探针、Windows CI、组长开工清单。业务功能仍未实现。

## 本环境真实完成的验证

OpenJDK 21.0.12.1，Linux。javac 编译 Contracts、ContractRules、PeerSpaceContractSmoke 成功，运行下列纯 JDK smoke 共 15 条 PASS：

```text
PASS preview exact limits
PASS preview rejects oversize and invalid metadata
PASS empty file block count
PASS last block boundary
PASS SHA-256 known vector
PASS wire fixture manifest revision
PASS valid Unicode relative path
PASS reject ../x
PASS reject /x
PASS reject C:/x
PASS reject a\b
PASS reject a//b
PASS reject a/./b
PASS reject NUL.txt
PASS reject x. 
PASS terminal state semantics
```

另外，Python 检查 POM XML、F01–F29 连续且唯一、网络夹具字节完全相同、Contracts.java 原接口/DTO 内容不变（只新增预览常量和版本注释）、原有 JUnit 测试逐字保留，全部通过。未声称新测试运行成功。

复现：

```powershell
javac -encoding UTF-8 -d target/contract-smoke src/main/java/com/peerspace/contract/Contracts.java src/main/java/com/peerspace/contract/ContractRules.java docs/PeerSpaceContractSmoke.java
java -cp target/contract-smoke PeerSpaceContractSmoke
```

## 仍须由四人实际验证

- 当前容器没有 Maven，不能执行 `mvn clean test`；新增 JUnit（包括 EnvironmentSmokeTest）、依赖解析、SQLite 原生库与中文目录、JavaFX 类加载、Windows CI 均未在本环境运行。
- 未在真实中文用户名的 Windows 上复现 SQLite 加载故障；官方资料支持 `org.sqlite.tmpdir` 属性机制，具体锁定版本的兼容性须以 M0 实测为准。
- 图片元数据限制的纯逻辑已验证，真实图片解析、缩略图解码与内存行为由 D 开发后测试；不是完整预览实现。
- 未创建 GitHub 仓库、执行远端 CI、双机/四机网络、GUI、业务代码或打包测试。不可把本包称为可运行软件或宣称 M0 已通过。

按 `docs/leader-A-start.md` 开始，先完成 M0 再冻结标签。任何失败必须报告真实输出，不跳过测试。
