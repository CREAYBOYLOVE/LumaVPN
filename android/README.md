# 构建轻连 Android 客户端

[项目首页](../README.md) · [上游来源](../docs/ORIGINS.md) · [验证范围](../docs/TESTING.md)

## 工程入口

在 Android Studio 中打开本目录 `android/`。使用 JDK 17、Android SDK 36、Build Tools 36。工程自带 Gradle 8.13 Wrapper，使用 Android Gradle Plugin 8.13.0、Kotlin 2.2.10 和 Jetpack Compose。

客户端直接调用 Hiddify Core 发布的 Android AAR。构建客户端无需 Flutter、Go 或 NDK。上游 Go 工程与客户端有各自的构建流程。

## 从源码运行

设置 `JAVA_HOME` 和 `ANDROID_HOME`，首次构建允许访问 GitHub、Google Maven 和 Maven Central。在本目录执行以下 PowerShell 命令。

```powershell
./Get-Core.ps1
./gradlew.bat testDebugUnitTest assembleDebug
```

[Get-Core.ps1](Get-Core.ps1) 从上游 v5.9.15 获取压缩包并校验两层摘要。若已有校验过的 AAR，放在 `app/libs/hiddify-core.aar` 即可。校验失败时停止构建，先核对来源和版本。

- AAR 的 SHA-256 为 `eb965894552631c3c4102ee5a732b61f7fe8ee19f511bd682ab09f063ee75460`。
- macOS 或 Linux 可通过 `pwsh ./Get-Core.ps1` 获取 AAR，再运行 `sh gradlew testDebugUnitTest assembleDebug`。
- Debug 包名为 `app.luma.vpn.debug`，与正式版存储分离。APK 生成在 `app/build/outputs/apk/`。

## 自动化测试

JVM 用例位于 [ProfilesTest.kt](app/src/test/java/app/luma/vpn/ProfilesTest.kt)。[EngineTest.kt](app/src/androidTest/java/app/luma/vpn/EngineTest.kt) 会读写 Debug 数据库。仅连接隔离测试设备或模拟器后再执行以下命令。

```powershell
./gradlew.bat connectedDebugAndroidTest
```

测试使用本地回环地址或保留测试域名。样本只用于验证程序，不是可用代理服务。

## 构建自己的签名版本

在本机或 CI 密钥管理中配置 `LUMA_STORE` 为密钥库路径、`LUMA_PASSWORD` 为密钥库和密钥的密码，别名为 `luma`。随后运行 `./gradlew.bat assembleRelease`。未提供签名配置时不能将未签名构建直接作为正式包安装。

独立签名无法覆盖轻连发布页中的安装包。自行维护分支时请使用独立包名，并妥善保存签名材料。不要上传密钥、凭据、订阅、个人日志或本地路径配置。

## 按功能找代码

以下文件位于 [app/src/main/java/app/luma/vpn](app/src/main/java/app/luma/vpn)。

| 文件 | 职责 |
| --- | --- |
| MainActivity.kt、Sheets.kt | 权限、导入、系统选择器、扫码和备份 |
| Screen.kt、Lists.kt、SettingsPage.kt | 首页、节点、订阅和设置 |
| Profiles.kt、Store.kt | 配置转换、去重、异常更新保护、评分和加密存储 |
| Engine.kt、Tunnel.kt | 内核配置、Android 平台绑定、VPN 服务、联网检测和恢复 |
| Actions.kt | 磁贴、快捷方式、桌面小组件和后台更新 |

升级内核前核对 [Hiddify Core 发行页](https://github.com/hiddify/hiddify-core/releases)、子模块和许可。同步下载地址、摘要与版本说明，再回归导入、连接、切换和隐私相关行为。
