# Lucent Player

**WebAlbum 的 Android 本地版，用于浏览和播放设备上的照片、视频和音乐。**

[简体中文](README.md) · [English](README.en.md) · [下载最新版](https://github.com/Chengeeker/Lucent-Player/releases/latest) · [WebAlbum（WebDAV 版）](https://github.com/Chengeeker/WebAlbum)

## 功能特性

- **照片与视频**：授权后自动读取已开启的媒体类型。在「设置 → 媒体库 → 显示内容」可选择合并、分开或同时显示混合与独立入口。打开图片后直接从本地原文件解码，支持缩放、视频播放，以及兼容格式的 HDR 和实况照片。
- **图集**：按设备文件夹分组，以最新照片作为封面。可分别设置照片、图集和音乐的排序，也可以选择默认打开的位置。
- **媒体库规则**：可分别开启或关闭图片、视频和音乐，并为每一类设置文件夹白名单或黑名单。通过 Android 文件管理器选择目录，规则包含其子目录。
- **音乐**：本地播放队列、后台播放、迷你播放器、内嵌专辑图与歌词，以及媒体库可访问的同目录同名 `.lrc`。
- **纯音乐模式**默认关闭。在「设置 → 媒体库 → 显示内容」只保留音乐即可开启。首页每天从本机歌曲选出最多 30 首，点封面就能听。可按歌名、歌手、专辑和文件名搜索，按专辑、歌手或文件夹浏览，收藏歌曲和查看最近播放。重新开启图片或视频会恢复普通媒体库。
- **界面与隐私**：基于 Material Design 3 和 [LucentUI](https://github.com/Chengeeker/LucentUI)，支持主题、浮动底栏、应用锁和截图保护。

设备上的媒体由 Lucent Player 读取。需要连接 WebDAV 服务器时，使用 [WebAlbum](https://github.com/Chengeeker/WebAlbum)。

## 下载与安装

从 [GitHub Releases](https://github.com/Chengeeker/Lucent-Player/releases) 下载正式 APK。安装并打开应用后，按系统提示授权媒体访问。需要排除录音、缓存等目录时，进入「设置 → 媒体库」设置文件夹规则。

| 项目 | 要求 |
| --- | --- |
| Android | 8.0（API 26）或以上 |
| APK 架构 | `arm64-v8a` |
| 应用包名 | `com.lucent.player` |

## 开发与许可

项目使用 Kotlin、Jetpack Compose、Media3 和 Coil。构建方式见 [DEVELOPMENT.md](DEVELOPMENT.md)。

项目采用 [MIT 许可证](LICENSE)，来源及第三方声明见 [NOTICE.md](NOTICE.md)。
