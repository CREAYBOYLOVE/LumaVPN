<p align="center"><img src="artwork/Luma.svg" alt="轻连应用图标" width="88"></p>

<h1 align="center">轻连 · Luma VPN</h1>

<p align="center">Android 手机和平板上的个人 VPN 客户端</p>

<p align="center"><a href="https://github.com/CREAYBOYLOVE/LumaVPN/releases/tag/v1.0.18">下载正式版</a> · <a href="docs/GUIDE.md">使用指南</a> · <a href="docs/PRIVACY.md">隐私说明</a> · <a href="android/README.md">从源码构建</a> · <a href="CHANGELOG.md">更新记录</a></p>

轻连可以把自己的订阅导入 Android，在节点列表中对比实际代理延迟，一键连接，也可以把选中的线路一次分享给另一台设备。手机使用底部导航，平板宽屏使用侧栏和分栏布局。

**使用前请准备自己的订阅或节点。** 应用不提供服务器，不内置公共节点，无需注册、付费或 Root，不含广告。

## 1.0.18 更新了什么

部分 Android 设备无法验证某些节点发来的证书链，表现为导入成功，测速却一直显示「未通过」。新版在系统已有可信签发机构的前提下，补齐缺失的 Sectigo R46 证书链。证书和主机名校验仍然开启，无需在系统里安装证书。

从 1.0.14 升级还可以看到首访与复用两种延迟。批量测速会复核部分失败项，恢复 VPN 时会更早尝试备用检测站。升级后可以在「节点」页选「未通过」，只重测这些线路。[查看验证范围](docs/TESTING.md)

## 下载 1.0.18

最低 Android 8.0（API 26），应用包名为 `app.luma.vpn`。本次只提供 ARM64 安装包，适用于支持 arm64-v8a 的 Android 手机和平板。

| 下载 | 适用情况 |
| --- | --- |
| [ARM64 正式版 · 53.2 MiB](https://github.com/CREAYBOYLOVE/LumaVPN/releases/download/v1.0.18/LumaVPN-v1.0.18-arm64-v8a.apk) | 首选，适用于 64 位 ARM 设备 |
| [SHA-256 校验文件](https://github.com/CREAYBOYLOVE/LumaVPN/releases/download/v1.0.18/SHA256SUMS.txt) | 校验正式 APK 和配套 Android 源码包 |
| [Android 工程源码包](https://github.com/CREAYBOYLOVE/LumaVPN/releases/download/v1.0.18/LumaVPN-Android-1.0.18-Source.zip) | 含已校验的官方 Hiddify Core AAR，可直接打开 `android/` 工程 |

已有同签名旧版可直接覆盖安装。**升级前请勿卸载**，卸载会清除本机配置和密钥。换机前可在「设置 → 加密备份」创建带密码的备份。

## 第一次连接

1. 点首页右上角的 **＋**。可以粘贴订阅链接、扫描二维码、识别相册截图、从剪贴板或本地文件导入，也可以手动添加节点。
2. 核对来源和有效节点数，再确认导入。支持常见分享链接、Base64 订阅、Clash / Meta YAML 和 sing-box JSON 中的兼容节点。
3. 保留「自动优选」，或在「节点」页选定一条线路。回到首页点电源按钮，按提示允许 Android 建立 VPN。
4. 等待显示「已连接」。应用会在建立隧道后再检查 HTTPS 连通性。再次点电源按钮即可断开，也可以使用通知、系统快捷磁贴或桌面小组件。

可导入的协议包括 VLESS、VMess、Trojan、Shadowsocks、Hysteria2、TUIC 和 WireGuard 等。具体参数和传输方式受解析器及内核限制。导入时只提取兼容的节点，订阅中的复杂策略组、脚本和远程规则不会完整继承。[查看测试范围与已知问题](docs/TESTING.md)

## 三个常用操作

### 一次测完列表中的节点

点「节点」页右上角的测速图标。默认检测当前筛选范围内的所有节点，**每批最多 64 条并发**，先完成的先显示结果。点某行的延迟可单独重测，取消批量测速会保留已完成的结果。

| 列表显示 | 怎样理解 |
| --- | --- |
| 首访 | 新建连接并通过代理收到 HTTPS 204 的耗时，包含建立连接的开销 |
| 复用 | 在同一连接上再次收到 HTTPS 204 的耗时。无法复用时不显示。两项均不衡量下载带宽 |
| 历史 | 结果已超过 24 小时或无法确认来源，建议重测 |
| 兼容 | 仅指定 h3 的 AnyTLS 配置在默认 ALPN 重试后通过，保留了证书校验 |
| 未测速 | 暂无结果，检查是否被筛选排除或中途取消 |
| 未通过 | 本次未取得预期响应，建议换个时间或网络单独重试 |
| 检测异常 | 检测环境或配置启动失败，请检查节点配置 |

### 线路故障时尽量保持在同一个国家

选择带明确国旗的节点，在「设置 → 连接」开启 **自动重连、故障时仅切换同国节点、记住上次成功节点**。线路持续不可用时，轻连只检查同一订阅内原始国旗一致的候选节点，通过本轮 HTTPS 检测后才会切换。没有明确国旗或没有通过检测的备用线路时，继续重试原节点。

国旗来自服务商标注，无法保证实际出口位置。即使在同一国家内换线，IP 地址也可能变化。希望固定一条线路时，关闭「故障时仅切换同国节点」。如需在 VPN 服务退出后阻止直连，请阅读[系统断网保护说明](docs/GUIDE.md)。

### 一张二维码分享多个节点

在「节点」页点 **多选**，勾选后点「分享」。可以生成一张二维码、复制一条合并链接，或使用系统分享。另一台设备用轻连 **1.0.12 或以上版本** 扫码或从剪贴板导入。超过单张二维码容量时，可改发合并链接或一个 JSON 文件。

**分享内容包含节点凭据。** 合并链接在本地压缩生成，持有者可以还原配置。请只发给可信的人，勿在公开 Issue 中粘贴节点、订阅、二维码、备份或原始日志。

## 技术来源与开发

轻连直接派生自 [Hiddify Core v5.9.15](https://github.com/hiddify/hiddify-core/tree/4e5a9a357003d0a995360586702fd24c53042e3f)，使用其官方 Android 内核。应用层在 [android/](android/) 目录中，使用 Kotlin、Jetpack Compose 和 Android VpnService，独立实现界面、订阅解析、节点管理、分享、网络恢复和加密存储。[Hiddify App](https://github.com/hiddify/hiddify-app) 是架构参考。本项目独立维护，未获上游官方背书。

从 Git 仓库或 GitHub 自动生成的源码包构建时，请先按 [Android 构建说明](android/README.md) 下载并校验官方 AAR。随 Release 单独提供的 Android 工程源码包已包含该文件。两种方式都不包含正式签名密钥。

感谢 Hiddify、sing-box、ray2sing 和其他上游贡献者。请遵守 [GPL v3 与上游附加条款](LICENSE.md)，包括署名、非商业使用、说明修改和相同许可等要求。[上游出处、固定版本与改动](docs/ORIGINS.md) · [第三方组件与许可](licenses/NOTICE.md) · [上游 README](https://github.com/CREAYBOYLOVE/LumaVPN/blob/v1.0.18/README.upstream.md)

反馈问题时，请提供应用版本、Android 大版本、接入网络类型、复现步骤和脱敏后的错误提示。提交前请先阅读[隐私与联网说明](docs/PRIVACY.md)。
