# 轻连 · Luma VPN for Android

This Android client is based on [Hiddify Core v5.9.15](https://github.com/hiddify/hiddify-core/tree/v5.9.15) at 4e5a9a357003d0a995360586702fd24c53042e3f. Credit to Hiddify, the sing-box maintainers and their contributors. This independent personal project has no upstream endorsement. See the [original license](https://github.com/hiddify/hiddify-core/blob/v5.9.15/LICENSE.md) and ../LICENSE.md for GPL v3 and the upstream additional conditions, including non-commercial use, attribution and share-alike. The new Android source is provided on the same terms.

轻连 1.0.9 使用官方 hiddify-lib-android.tar.gz 内的 AAR。新增 Kotlin、Compose 界面、VpnService 平台适配、加密 DataStore、订阅解析、快捷操作和测试。没有修改 Go 内核。未复制 Hiddify App 的 Flutter 客户端。完整交付包含 AAR，Git 开发分支不追踪该二进制文件。

## 1.0.9 · AnyTLS 兼容重试

部分订阅仅为 AnyTLS 指定 h3，服务端可能拒绝这组 ALPN 参数。节点测速先使用原配置。只有原请求未通过且 ALPN 列表仅含 h3，才会用临时副本移除此项限制再试一次。不会改写订阅、分享链接、服务端名称或证书校验。带 REALITY、ECH 的配置以及其他协议不参与此兼容逻辑。

兼容请求也必须通过 HTTPS 204 检查。通过后显示「兼容」，24 小时内可优先使用该方式连接。连接验证失败且底层网络可用时，同一节点可切换配置再验证一次。失败仍按原有策略处理。手动测速会重新从原参数开始。兼容重试会增加部分失败线路的等待时间和流量。

## 1.0.8 · 稳定性修复

检测异常会暂时降低自动优选权重，保留上一次有效的 HTTPS 记录。节点和订阅统计只计入最近 24 小时内最新一次有效的 HTTPS 检测，超过时限或旧版来源不明的结果标为历史。已连接时，周期联网验证成功会更新当前节点的检测时间与延迟。其他节点仍按需测速。

订阅下载完成后重新核对旧配置和目标地址。已删除或已变更的订阅不会被旧任务覆盖。若当前订阅被暂停、删除或当前节点被更新移除，服务会停止并提示重新选择，避免自动使用其他服务商。需要断开后仍阻止直连时，请事先在 Android 系统设置中开启始终开启的 VPN 和阻止非 VPN 连接。

## 1.0.7 · 红蓝蛛网主题

首页、图标、导航和列表采用红蓝配色。节点页右上角对筛选结果进行 HTTPS 实测，点单行的延迟可以重测。应用按节点去重，最多同时检测四条线路，逐条显示结果。点叉号取消，已完成的结果会保留。切换页面不会终止测速，关闭活动会取消未完成部分。

测试通过 Hiddify Core 的独立出站发起，使用本机回环上的固定目标转发，未创建额外 VPN 或开放通用代理。请求经过各自的代理访问 cp.cloudflare.com 或 www.google.com 的 HTTPS 204 检测地址。每个目标限时五秒，第一个成功即停止。毫秒数是成功请求耗时，包含连接、TLS 和响应，不含排队和内核启动。检测不会连续在后台循环耗电。

“未测速”表示还没有记录，“未通过”表示本轮没有拿到有效的 HTTPS 204，可能受节点、网络、认证或检测站点影响。“检测异常”表示检测环境或配置启动失败。旧版未区分来源的记录显示“历史”。测速成功只反映本次代理链路，不保证完整 VPN 路由、DNS 和所有网站都可用。

## Build

Use JDK 17, Android SDK 36 and the Gradle 8.13 wrapper from this directory. Set ANDROID_HOME, JAVA_HOME and PATH. Run `./gradlew testDebugUnitTest assembleDebug`. For signed release set LUMA_STORE to an absolute keystore path with alias luma, LUMA_PASSWORD to its password, then run `./gradlew assembleRelease`. Do not commit private credentials. Use a disposable emulator with notification and system VPN consent granted to the debug app for the service tests in `./gradlew connectedDebugAndroidTest`.

If using the Git checkout, restore the official core binary with `pwsh ./Get-Core.ps1`. Verify the AAR SHA-256 EB965894552631C3C4102EE5A732B61F7FE8EE19F511BD682AB09F063EE75460. No server or personal subscription is included.
