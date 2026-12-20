# Lucent Player

**WebAlbum 的 Android 本地版，用于浏览和播放设备上的照片、视频和音乐。**

[简体中文](README.md) · [English](README.en.md) · [下载最新版](https://github.com/Chengeeker/Lucent-Player/releases/latest) · [WebAlbum（WebDAV 版）](https://github.com/Chengeeker/WebAlbum)

## 功能特性

- **照片与视频**：授权后自动读取已开启的媒体类型。在「设置 → 媒体库 → 显示内容」可选择合并、分开或同时显示混合与独立入口。打开图片后直接从本地原文件解码，支持缩放、视频播放，以及兼容格式的 HDR 和实况照片。
- **图集**：按设备文件夹分组，以最新照片作为封面。可分别设置照片、图集和音乐的排序，也可以选择默认打开的位置。
- **媒体库规则**：可分别开启或关闭图片、视频和音乐，并为每一类设置文件夹白名单或黑名单。通过 Android 文件管理器选择目录，规则包含其子目录。
- **音乐播放**支持后台队列、迷你播放器、独立音量、倍速微调和 A–B 片段循环。整张播放专辑时，首轮按碟号和曲序播放。
- **本地歌词**支持从内嵌标签、同名文件、授权目录或手动导入读取 LRC、SPL、TTML、SRT、WebVTT 等格式。经典和沉浸歌词沿用播放页的封面配色。识别到双语歌词时，译文另起一行，只有原文逐字高亮。可在歌词页直接开关译文。注音、和声、演唱者和和弦等标记按歌曲内容自动显示。只有行时间时，可按行时长估算逐字高亮。
- **音乐专属模式**默认关闭。在「设置 → 媒体库 → 显示内容」只保留音乐时，默认仍显示歌曲列表。开启后，首页和曲库固定显示。可在「悬浮底栏显示内容」中按顺序勾选最多 3 项，支持歌手、专辑、文件夹、收藏、最近播放、流派和年份，也可以全部取消。曲库直接显示歌曲，单独记住排序。在顶栏直接搜索歌名、歌手、专辑和文件名。重新开启图片或视频会恢复普通媒体库。
- **音乐首页**点欢迎图可换封面、头像和昵称。可直接打开最近播放、最近添加和最常播放，或随机播放整个曲库。「新歌混音」可换一组，歌曲不够时可调整顺序。「今日混音」每天选出最多 30 首。点唱片封面即可播放。个人封面和听歌记录只存在本机，最近播放和播放次数可分别清空。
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
