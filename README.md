<p align="center"><img src="artwork/Luma.svg" alt="轻连" width="88"></p>

<h1 align="center">轻连 · Luma VPN</h1>

<p align="center">Android 8.0 起 · Kotlin 与 Jetpack Compose · Hiddify Core 5.9.15</p>

轻连把导入订阅、选择节点和建立 VPN 放在手机上完成。无需注册、付费或 Root，没有广告，也不提供服务器或内置公共节点。使用前请准备自己的订阅或兼容配置。

## 下载 1.0.9

| 文件 | 适用场景 |
| --- | --- |
| [ARM64 正式版](https://github.com/CREAYBOYLOVE/LumaVPN/releases/download/v1.0.9/LumaVPN-v1.0.9-arm64-v8a.apk) | 大多数近年的 64 位 ARM 安卓手机 |
| [通用正式版](https://github.com/CREAYBOYLOVE/LumaVPN/releases/download/v1.0.9/LumaVPN-v1.0.9-universal.apk) | 不确定手机架构时使用 |
| [SHA-256 校验值](https://github.com/CREAYBOYLOVE/LumaVPN/releases/download/v1.0.9/SHA256SUMS.txt) | 检查 APK 下载是否完整 |

从同签名旧版升级时，直接覆盖安装即可。卸载会清除本机订阅和密钥，换机前请先在「设置」中创建密码保护的备份。[查看发布页](https://github.com/CREAYBOYLOVE/LumaVPN/releases/tag/v1.0.9) · [更新记录](CHANGELOG.md)

## 第一次使用

1. **导入。** 点首页右上角的「＋」，可以粘贴链接、扫码、识别相册截图、读取剪贴板、选择文件或手动添加。核对来源与有效节点数，确认后保存。
2. **连接。** 保留「自动优选」或在「节点」中手动选择。点首页电源按钮，同意 Android 的 VPN 授权。隧道建立后还会进行 HTTPS 验证，请等到显示「已连接」。
3. **管理。** 在「订阅」查看更新时间、流量与到期信息。服务商未返回的字段会显示「未提供」。更新遇到空配置、解析错误或数量异常时保留旧节点。
4. **断开。** 再点一次电源按钮，或使用系统磁贴和通知。如果需要在隧道停止后继续禁止直连，请在 Android 系统 VPN 设置中启用始终开启和阻止非 VPN 连接。

## 节点测速怎么看

点「节点」右上角的表盘测试当前筛选范围，点某行右侧的结果可单独重测。最多四条线路并发。点叉号可取消，已完成的结果会保留。测试会消耗少量流量。

| 显示 | 含义 |
| --- | --- |
| 毫秒数和时间 | 该代理上一次收到 HTTPS 204 响应的耗时和检测时间。包含建连、TLS 和响应，不计排队时间，也不代表下载带宽 |
| 历史 | 超过 24 小时或旧版本无法确认来源的记录 |
| 兼容 | 原配置未通过，AnyTLS 兼容重试通过了 HTTPS 检查 |
| 未测速 | 当前还没有结果。请确认筛选条件或是否中途取消 |
| 未通过 | 本次没有收到预期响应。可点「未通过」后再次测速，或切换网络对照 |
| 检测异常 | 检测环境或配置启动失败，可单条重试并检查配置 |

**1.0.9 的 AnyTLS 修复。** 部分订阅仅为 AnyTLS 填写了 `h3`，服务端可能因此拒绝 TLS 协商。轻连先按原参数测速，只有失败后才对符合条件的节点用默认 ALPN 再试一次。服务端名称、认证信息、证书校验与原始订阅保持不变。兼容结果通过后，连接可在 24 小时内优先复用。此处理不会改变 Hysteria2、TUIC 或其他协议的 ALPN。参见 [ALPN 协商规范](https://www.rfc-editor.org/rfc/rfc7301.html#section-3.2)。

两种网络下都超时或拒绝连接时，请核对服务商状态、端口及线路限制。单次检测失败无法证明服务器永久不可用。检测成功也不能保证每个应用都能联网。

## 来源与许可

本仓库派生自 [Hiddify Core v5.9.15](https://github.com/hiddify/hiddify-core/tree/4e5a9a357003d0a995360586702fd24c53042e3f)，Android 客户端调用其官方 AAR，保留上游 Go 内核及 sing-box 网络实现。轻连独立开发了界面、订阅处理、Android VpnService 集成、加密存储、测速和诊断。[Hiddify App](https://github.com/hiddify/hiddify-app) 是架构参考。感谢 Hiddify 与 sing-box 社区。本项目独立维护，未获上游官方背书。

使用和分发请遵守 [GPL v3 与上游附加条款](LICENSE.md)，包括署名、非商业使用、说明修改和相同许可等要求。[完整出处及版本](docs/ORIGINS.md) · [第三方组件](licenses/NOTICE.md) · [上游 README](https://github.com/CREAYBOYLOVE/LumaVPN/blob/codex/luma-android/README.upstream.md)

## 文档

- [安装、导入和常见问题](docs/GUIDE.md)
- [隐私与联网说明](docs/PRIVACY.md)
- [验证范围与已知问题](docs/TESTING.md)
- [Android 工程、内核下载与构建](android/README.md)

反馈问题时，请只提供应用版本、系统大版本、网络类型和脱敏后的现象。请勿公开订阅链接、节点、二维码、密钥、备份或原始日志。
