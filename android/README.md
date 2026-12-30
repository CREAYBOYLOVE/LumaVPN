# 轻连 Android 构建说明

[项目首页](../README.md) · [上游源码和版本](../docs/ORIGINS.md) · [验证范围](../docs/TESTING.md)

## 构建环境

使用 JDK 17、Android SDK Platform 36 和仓库内的 Gradle 8.13 Wrapper。工程使用 Android Gradle Plugin 8.13.0 和 Kotlin 2.2.10。配置 JAVA_HOME、ANDROID_HOME 和 PATH，首次构建需要联网下载依赖。这里的命令在本目录执行。

## 准备内核

如果下载的是 Release 附件 `LumaVPN-Android-1.0.18-Source.zip`，其中已经包含 `app/libs/hiddify-core.aar`，可以跳到下一步。

从 Git 仓库或 GitHub 自动生成的源码包构建时，先运行 [Get-Core.ps1](Get-Core.ps1)。需要 PowerShell 和 tar。脚本下载 Hiddify Core v5.9.15 官方 Android 归档，分别校验归档和 AAR。

~~~powershell
pwsh ./Get-Core.ps1
Get-FileHash ./app/libs/hiddify-core.aar -Algorithm SHA256
~~~

预期 AAR 摘要为 `EB965894552631C3C4102EE5A732B61F7FE8EE19F511BD682AB09F063EE75460`。校验不一致时请检查下载来源。

## 测试与调试

用 Android Studio 打开本目录，或在 Windows PowerShell 中执行以下命令。

~~~powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
~~~

在 macOS 或 Linux 上使用 `./gradlew` 替换 `.\gradlew.bat`。调试版包名为 `app.luma.vpn.debug`，产物位于 `app/build/outputs/apk/debug/`。如需运行 `:app:connectedDebugAndroidTest`，请在隔离的测试设备上为调试版授予通知和 VPN 权限。仪器测试会改写调试版配置并操作隧道。

## 本地签名构建

通过本机环境变量提供 `LUMA_STORE` 和 `LUMA_PASSWORD`。前者是签名库的绝对路径，别名为 `luma`。工程按相同密码读取签名库和私钥。请在本地妥善备份，不要把密钥、口令或真实配置提交到仓库。

~~~powershell
.\gradlew.bat :app:assembleRelease
~~~

检查 `app/build/outputs/apk/release/` 中的 ARM64、ARM32、x86_64 和通用包。发布前使用 Android SDK 的 `apksigner verify --print-certs` 校验签名。自行签名的版本不能直接覆盖官方发布的不同签名版本，日常开发建议使用调试版。

## 阅读代码

| 模块 | 入口文件 |
| --- | --- |
| 首页、平板布局、节点列表和设置 | Screen.kt、Lists.kt、SettingsPage.kt |
| 导入、二维码与合并分享 | MainActivity.kt、Sheets.kt、Profiles.kt、NodeShare.kt、ShareDialog.kt |
| VPN 服务、路由与内核接入 | Tunnel.kt、Engine.kt |
| 并发测速和连通性 | Latency.kt、Tunnel.kt |
| 本地加密、订阅更新与选线 | Store.kt、Actions.kt |

[Android 源码](app/src/main/java/app/luma/vpn/) · [JVM 测试](app/src/test/java/app/luma/vpn/) · [Android 仪器测试](app/src/androidTest/java/app/luma/vpn/)

## Android 节点证书链兼容

测速与 VPN 共用的平台证书接口增加 [Sectigo R46 交叉证书](https://www.sectigo.com/knowledge-base/detail/Sectigo-Public-Intermediates-and-Roots)。仅在系统缺少 R46、系统信任 USERTrust RSA、两张证书都在有效期内且签名验证通过时提供给内核。不会写入系统证书库。原有 TLS 主机名、证书校验和测速通过条件保持不变。

公开证书文件为 `app/src/main/resources/sectigo-r46-usertrust.pem`，对应 [Sectigo 证书层次表](https://support.sectigo.com/sfc/servlet.shepherd/version/download/068Uj00000VOKTZ) 中编号 11405654893 的交叉证书，DER SHA-256 为 `92f351bf3d54164dfa8dd8f9e1139d3150349786485d2b9eecd00e2971c1e6c5`。到期日为 2038-01-18。若签发机构提前撤销或更换证书，维护版本时应移除或重新核验该文件。
