# Lucent Player 开发入口

项目使用 JDK 21 和 Android SDK 37.2。用 Android Studio 配置本机 SDK，或在 `local.properties` 中设置 `sdk.dir`。正式 APK 仅包含 `arm64-v8a`。

在项目根目录使用 PowerShell 运行主机测试和 Compose 依赖检查。

```powershell
.\gradlew.bat :app:testDebugUnitTest :lucent-ui:testDebugUnitTest :app:verifyComposeAlignment
```

签名配置见 [app/build.gradle.kts](app/build.gradle.kts)。正式构建使用 `LUCENT_PLAYER_KEYSTORE` 和 `LUCENT_PLAYER_KEY_PASSWORD`，输出位于 `app/build/outputs/apk/release/`。自用构建可在本地配置自己的签名。

界面设置交互见 [设置交互规范](docs/SETTINGS_SELECTION_SPEC.md)。关于页的 MIT 许可资源与根目录 [LICENSE](LICENSE) 一致。
