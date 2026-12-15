# PeerSpace

PeerSpace 是面向可信局域网的桌面文件共享工具。两台电脑打开应用后，可以互传文件、文件夹和文本，也可以发布资源、申请预览、订阅文件夹并查看传输历史。

## 启动

使用 JDK 21、Maven 和可用的图形桌面。在仓库根目录执行以下命令。

```shell
mvn -v
mvn javafx:run
```

确认 Maven 使用 Java 21。首次启动需要下载依赖。默认入口是 `com.peerspace.app.Main`，通过 JavaFX WebView 加载随应用打包的 [HTML、CSS 和 JavaScript](src/main/resources/web)。旧版 FXML 保留用于回归测试。

## 两台电脑互传

1. 两台电脑接入可互通的局域网，分别启动 PeerSpace，在「设置」中确认设备名称和下载目录。
2. 在「快速互传」选择对方设备。自动发现使用 UDP 45454，也可以手动填写对方 IPv4 地址和 TCP 端口，默认端口为 45455。
3. 拖入文件或文件夹并发送。接收方确认后，到「传输中心」查看进度和最终结果。
4. 需要持续更新时，在「共享资源」发布文件夹，由另一台设备申请订阅。同步为单向更新，取消订阅会保留本地文件。

设备名称和 UUID 用于识别设备。请核对审批请求，只向可信设备授权。默认数据目录为用户主目录下的 `.peerspace`。同机多实例需分别指定独立的 `--data-dir=绝对路径` 和 `--tcp-port=端口`，可用 `--no-discovery` 关闭广播发现。

## 构建与验证

```shell
mvn clean test
mvn clean package
```

自动化测试包括 SQLite 恢复、双实例回环联调和桌面页面加载。真实四机发现、人工审批与断网恢复需要在目标局域网另行验收。

## 协作资料

- [工程约定、成员分工与验收用例](AGENTS.md)
- [公共 Java 接口](src/main/java/com/peerspace/contract/Contracts.java) 与 [协议样例](docs/contract-wire-fixtures.json)
- 成员开发记录 [A](docs/member-A.md) · [B](docs/member-B.md) · [C](docs/member-C.md) · [D](docs/member-D.md)
