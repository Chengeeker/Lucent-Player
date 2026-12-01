# Lucent Player

**The local Android edition of WebAlbum for browsing and playing photos, videos, and music stored on your device.**

[简体中文](README.md) · [English](README.en.md) · [Latest release](https://github.com/Chengeeker/Lucent-Player/releases/latest) · [WebAlbum (WebDAV edition)](https://github.com/Chengeeker/WebAlbum)

## Features

- **Photos and videos:** Grant media access to browse the Android media library. The viewer decodes local originals and supports zoom, video playback, and compatible HDR and motion photos.
- **Albums:** Browse media by device folder, with the latest photo as its cover. Set independent sort orders and choose which tab opens at launch.
- **Media library rules:** Set separate folder allowlists or blocklists for photos, videos, and music. Folders are selected through Android's system picker, and rules include subfolders.
- **Music:** Playback queues, background playback, a mini player, embedded artwork and lyrics, and matching `.lrc` files in accessible folders.
- **Interface and privacy:** Material Design 3 and [LucentUI](https://github.com/Chengeeker/LucentUI), with themes, floating navigation, app lock, and screenshot protection.

Use [WebAlbum](https://github.com/Chengeeker/WebAlbum) to browse media stored on a WebDAV server.

## Download and install

Download the APK from [GitHub Releases](https://github.com/Chengeeker/Lucent-Player/releases). Open the app and grant media access. To exclude folders such as recordings or caches, configure rules under **Settings → Media library**.

| Item | Requirement |
| --- | --- |
| Android | 8.0 (API 26) or later |
| APK architecture | `arm64-v8a` |
| Application ID | `com.lucent.player` |

## Development and license

The app uses Kotlin, Jetpack Compose, Media3, and Coil. See [DEVELOPMENT.md](DEVELOPMENT.md) for build instructions.

Licensed under the [MIT License](LICENSE). See [NOTICE.md](NOTICE.md) for attribution and third-party notices.
