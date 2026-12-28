# 第三方组件与鸣谢

[项目首页](../README.md) · [源码版本和修改说明](../docs/ORIGINS.md) · [项目许可](../LICENSE.md)

感谢 Hiddify、SagerNet、nekohasekai 以及下列项目的维护者与贡献者。轻连使用 Hiddify Core 的 Android 发布物。各组件版权归原作者所有。

| 组件 | 用途 | 许可与来源 |
| --- | --- | --- |
| [Hiddify Core v5.9.15](https://github.com/hiddify/hiddify-core/tree/v5.9.15) | 网络内核与 Android 绑定 | [原始许可及附加条款](../LICENSE.md) |
| [Hiddify sing-box](https://github.com/hiddify/hiddify-sing-box) | 网络协议和路由 | [许可声明](sing-box.txt) |
| [ray2sing](https://github.com/hiddify/ray2sing) | 上游转换模块 | [CC0 1.0](ray2sing.txt) |
| [Kotlin](https://github.com/JetBrains/kotlin) 2.2.10、[AndroidX](https://github.com/androidx/androidx) | Compose、Material 3、DataStore 和生命周期 | [Apache 2.0](Apache-2.0.txt) |
| [ZXing](https://github.com/zxing/zxing) 3.5.3 | 本地二维码识别与生成 | [Apache 2.0](Apache-2.0.txt) |
| [OkHttp](https://github.com/square/okhttp) 4.12.0、[Gson](https://github.com/google/gson) 2.10.1 | 网络请求和序列化 | [Apache 2.0](Apache-2.0.txt) |
| [SnakeYAML](https://bitbucket.org/snakeyaml/snakeyaml) 2.3、[Zip4j](https://github.com/srikanth-lingala/zip4j) 2.11.5 | YAML 解析和加密备份 | [Apache 2.0](Apache-2.0.txt) |
| [JUnit](https://github.com/junit-team/junit4) 4.13.2、[JSON-java](https://github.com/stleary/JSON-java/tree/20240303)、[AndroidX Test](https://github.com/android/android-test) | 仅测试 | 见各上游项目许可 |

[Android 依赖树](android-dependencies.txt) 展示 Release 解析结果，本地 JAR 和 AAR 另见上表。[Core 模块声明](Hiddify-go.mod)与 [sing-box 模块声明](sing-box-go.mod)包含构建、测试和条件依赖，不代表每一项都编入 APK。未独立审计全部传递依赖。
