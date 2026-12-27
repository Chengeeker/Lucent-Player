# Lucent Player 开发入口

项目使用 JDK 21 和 Android SDK 37.2。用 Android Studio 配置本机 SDK，或在 `local.properties` 中设置 `sdk.dir`。正式 APK 仅包含 `arm64-v8a`。

## APK 构建

APK 默认由 GitHub Actions 的 [Android preview](.github/workflows/android-preview.yml) 工作流编译。将待验提交推送到 `codex/preview-*` 分支，或在 Actions 手动运行工作流并选择目标提交所在的分支。

下载 Actions 生成的未签名 ARM64 APK 和 `SHA256SUMS`。核对摘要后在本机使用已有签名签署，再验证包名、版本、ABI、证书和 16 KiB 对齐。签名材料留在本机。

## 开发检查

界面设置交互见 [设置交互规范](docs/SETTINGS_SELECTION_SPEC.md)。关于页的 MITNC-1.0 许可资源与根目录 [LICENSE](LICENSE) 一致。
