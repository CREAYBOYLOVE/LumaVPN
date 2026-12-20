# 项目出处与修改说明

[返回首页](../README.md) · [第三方组件](../licenses/NOTICE.md) · [许可原文](../LICENSE.md)

## 轻连与 Hiddify 的关系

轻连从 [Hiddify Core](https://github.com/hiddify/hiddify-core) 的 v5.9.15 源码基线开始开发。客户端直接加载该版本发布的 Android AAR，通过 `com.hiddify.core.libbox` 调用内核。当前版本保留官方 Go 内核，未修改协议或加密实现。

[Hiddify App](https://github.com/hiddify/hiddify-app/tree/365a2f567aa83558eae990219f3185a32842484f) 是架构和功能的参考项目。轻连没有打包它的 Flutter 界面。Hiddify App 中支持的订阅扩展或策略组，需要在轻连中单独验证。

## 版本追溯

| 组件 | 固定的上游源码 | 用途 |
| --- | --- | --- |
| Hiddify Core v5.9.15 | [4e5a9a357003d0a995360586702fd24c53042e3f](https://github.com/hiddify/hiddify-core/tree/4e5a9a357003d0a995360586702fd24c53042e3f) | Android 绑定、内核服务、配置校验与状态回调 |
| Hiddify sing-box | [a26e58b376987a3305b201ec87fbc8918f620ad3](https://github.com/hiddify/hiddify-sing-box/tree/a26e58b376987a3305b201ec87fbc8918f620ad3) | 上游固定子模块，提供网络协议、路由和 DNS 等能力 |
| ray2sing | [79ec56331af15a67bfaf7de1f4ed5fc64cbb4f5e](https://github.com/hiddify/ray2sing/tree/79ec56331af15a67bfaf7de1f4ed5fc64cbb4f5e) | 上游固定的配置转换子模块 |

[官方 Android 发布物](https://github.com/hiddify/hiddify-core/releases/download/v5.9.15/hiddify-lib-android.tar.gz) 中的 `hiddify-core.aar` 由[下载脚本](../android/Get-Core.ps1)校验。该脚本同时检查压缩包与解压后 AAR 的 SHA-256。子模块版本来自对应 Git 树，AAR 来自官方发布，未进行二进制可复现构建比对。

## 轻连做了哪些改动

| 范围 | 轻连实现 |
| --- | --- |
| 品牌与界面 | 独立名称、包名、图标、中文界面和四页导航 |
| Android 接入 | 使用系统 VpnService、前台服务、网络切换监听、常驻通知、快捷磁贴和桌面入口 |
| 订阅 | 本机解析常用格式，预览后保存，更新前检查内容并保留上次有效配置 |
| 连接 | 记录已验证的线路，区分隧道建立和实际联网，按地址族探测代理可用性 |
| 存储 | 使用 Android Keystore 保护本地密钥，以加密形式保存配置 |

轻连由独立开发者维护。Hiddify、sing-box 及其他上游项目的名称用于标明技术来源。感谢原作者和贡献者。请阅读 [Core 原始许可](https://github.com/hiddify/hiddify-core/blob/4e5a9a357003d0a995360586702fd24c53042e3f/LICENSE.md) 以及随项目提供的[许可副本](../LICENSE.md)。
