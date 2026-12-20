<p align="center"><img src="artwork/Luma.svg" width="88" alt="轻连图标"></p>

<h1 align="center">轻连 · Luma VPN</h1>

<p align="center">Android VPN 客户端 · 1.0.5 · Android 8.0 起</p>

<p align="center"><a href="https://github.com/CREAYBOYLOVE/LumaVPN/releases/tag/v1.0.5">下载正式 APK</a> · <a href="docs/GUIDE.md">使用指南</a> · <a href="docs/ORIGINS.md">项目出处</a> · <a href="docs/PRIVACY.md">隐私说明</a></p>

轻连把日常连接需要的操作放在一个页面。点右上角 **＋** 导入订阅，保留「自动优选」，再点电源按钮。首页会先显示隧道建立进度，等代理内的 HTTPS 检测通过后再显示「已连接」。

轻连不提供网络服务或公共节点。请自备可使用的订阅或配置。应用无需注册、付费或 Root，无广告。

> **项目出处**  
> 轻连采用 [Hiddify Core v5.9.15](https://github.com/hiddify/hiddify-core/releases/tag/v5.9.15) 官方 Android 内核。网络协议与隧道处理来自 Hiddify 和 sing-box 社区。Android 客户端使用 Kotlin 与 Jetpack Compose 独立开发，包含界面、订阅管理、选线、系统 VPN 接入和网络诊断。  
> 感谢 Hiddify、SagerNet、nekohasekai 及所有上游贡献者。轻连是独立维护的衍生项目，未获上游官方背书。[源码与变更说明](docs/ORIGINS.md) · [许可原文](LICENSE.md)

## 如何开始

1. **选择安装包。** 主流 64 位 ARM 手机选 `arm64-v8a`。不确定架构时选 `universal`。请从可信来源同时获取安装包和校验值。
2. **导入配置。** 在手机浏览器里看到二维码时，可以先截图，再从「＋ → 从相册识别二维码」选择截图。相机、剪贴板、本地文件和手动添加也可用。
3. **确认后连接。** 核对导入预览。第一次连接需允许 Android 创建 VPN。需要停止时，再点一次电源按钮，或使用常驻通知里的「断开」。

## 四个页面

| 页面 | 常用操作 |
| --- | --- |
| 首页 | 连接或断开、切换线路、查看实时网速和本次累计流量 |
| 节点 | 在当前订阅内自动优选，或手动固定、筛选、收藏及测速 |
| 订阅 | 管理多个来源，按需刷新。服务商缺少流量或到期字段时显示「未提供」 |
| 设置 | 调整分流、DNS、IPv6、订阅更新和隐私选项，运行网络诊断 |

## 使用前需要了解

- 订阅地址和认证参数属于敏感信息。提交问题时请附版本号、复现步骤和脱敏结果，勿上传原始配置、二维码或节点列表。
- 端口测速只反映 TCP 建连耗时。自动优选还会参考代理 HTTPS 的成功与失败记录。即使检测通过，个别网站也可能无法访问。
- 这是个人使用的试用版本。移动数据切回 Wi-Fi 时可能短暂中断，具体限制见[测试记录](docs/TESTING.md)。

## 文档

| 想了解什么 | 入口 |
| --- | --- |
| 怎样安装、导入、更新和排错 | [使用指南](docs/GUIDE.md) |
| 本地保存了什么，哪些操作会联网 | [隐私说明](docs/PRIVACY.md) |
| 哪些功能已验证，哪些仍待测试 | [验证范围与已知问题](docs/TESTING.md) |
| 版本变化和升级注意事项 | [更新记录](CHANGELOG.md) |
| 原项目、固定版本、分工与鸣谢 | [项目出处](docs/ORIGINS.md) · [第三方组件](licenses/NOTICE.md) |
| 怎样从源码构建 Android 包 | [开发与构建](android/README.md) |

本项目沿用 [Hiddify Core 的 GPL v3 及上游附加条款](LICENSE.md)。请保留署名、来源、修改说明和相同许可，遵守非商业使用等要求。
