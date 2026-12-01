# Lucent Player 开发入口

当前为 1.0.0+7，包名 `com.lucent.player`，正式 APK 仅包含 `arm64-v8a`。

- 在项目根目录用 PowerShell 执行 `& .\.local\build-release.ps1 -Offline`，可使用已缓存的 Gradle 依赖。脚本运行应用与内嵌图库模块的主机单测、Compose 依赖对齐检查及正式包构建。
- 本机脚本引用工程目录外的原始 BKS，转换用的临时 PKCS12 文件在构建结束后清理。正式包的 Gradle 输出在 `app/build/outputs/apk/release/`。
- 界面设置交互见 [docs/SETTINGS_SELECTION_SPEC.md](docs/SETTINGS_SELECTION_SPEC.md)。本机开发及验收记录在 `D:/App/开发文档/Lucent Player/`。
- 下次安装包构建使用 app/src/main/res/drawable-nodpi/lucent_player_icon.png（采用用户提供的原图）。清单、三个启动器别名及设置/关于页共用该资源；当前 1.0.0+7 APK 不包含本次图标更改。
