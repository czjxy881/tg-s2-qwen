# 第三方依赖

仓库的 MIT 许可适用于项目自身的代码。构建时下载的依赖及其许可如下。

| 依赖 | 版本 | 上游许可 |
| --- | --- | --- |
| OkHttp | 4.12.0 | [Apache License 2.0](https://github.com/square/okhttp/blob/parent-4.12.0/LICENSE.txt) |
| Okio | 3.6.0 | [Apache License 2.0](https://github.com/square/okio/blob/parent-3.6.0/LICENSE.txt) |
| Kotlin 标准库 | 1.9.10 | [Apache License 2.0](https://github.com/JetBrains/kotlin/blob/v1.9.10/license/LICENSE.txt) |
| JetBrains Annotations | 13.0 | [Apache License 2.0](https://repo.maven.apache.org/maven2/org/jetbrains/annotations/13.0/annotations-13.0.pom) |
| SpeexDSP | 1.2.1 | [Xiph.org 的 BSD 许可](https://github.com/xiph/speexdsp/blob/SpeexDSP-1.2.1/COPYING) |

语音 APK 的 `assets/licenses` 放有依赖说明、Apache 2.0 许可全文、Kotlin 的上游通知和 SpeexDSP 的 `COPYING`。D8/R8 仅用于构建。[R8 许可](https://r8.googlesource.com/r8/+/refs/heads/main/LICENSE)

电脑端配置脚本通过 pip 安装 [cryptography](https://cryptography.io/) 和 [websockets](https://websockets.readthedocs.io/)。Android SDK 和 NDK 由使用者通过 SDK Manager 安装。天猫精灵固件、QQ 音乐 HD 和千问云服务分别由其提供方维护。
