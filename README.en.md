# Lucent Player

**The local Android edition of WebAlbum for browsing and playing photos, videos, and music stored on your device.**

[简体中文](README.md) · [English](README.en.md) · [Latest release](https://github.com/Chengeeker/Lucent-Player/releases/latest) · [WebAlbum (WebDAV edition)](https://github.com/Chengeeker/WebAlbum)

## Features

- **Photos and videos:** Choose a combined tab, separate tabs, or both in **Settings → Media library → Display content**. The viewer decodes local originals and supports zoom, video playback, and compatible HDR and motion photos.
- **Albums:** Browse media by device folder, with the latest photo as its cover. Set independent sort orders and choose which tab opens at launch.
- **Media library rules:** Enable photos, videos, and music independently, and set a folder allowlist or blocklist for each type. Folders are selected through Android's system picker, and rules include subfolders.
- **Music playback** includes a background queue, a mini player, independent volume, fine speed adjustment and A–B looping. Playing a whole album follows disc and track order on the first pass.
- **Local lyrics** can come from embedded tags, matching files beside a track, a folder you authorize or a manual import. Formats include LRC, SPL, TTML, SRT and WebVTT. Classic and immersive lyrics share the player’s cover palette. Recognized translations sit below the original and stay still as the words light up. Word timing and the layout of the song help distinguish mixed-language lines from translations. Ambiguous lines stay intact. Toggle translations directly on the lyrics screen. Pronunciation guides, harmonies, singer names and chord cues appear when the song includes them. Line timestamps can provide estimated word timing.
- **Dedicated music mode** is off by default. Leave only music enabled in **Settings → Media library → Display content** to see the switch. Home and Library stay on the bottom bar. Choose up to three more tabs in the order you want from Artists, Albums, Folders, Favorites, Recently Played, Genres and Years. Library opens your songs directly and remembers its own sort order. Search titles, artists, albums and filenames from the top bar. Enabling photos or videos restores the standard library.
- **Music Home** lets you personalize the banner, avatar and nickname, open Recently Played, Recently Added and Most Played, or shuffle your library. Refresh the mix of recent additions or reorder smaller selections. Tap artwork to play a daily mix of up to 30 tracks. Your profile and listening history stay on your device. You can clear Recently Played and play counts separately.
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

Licensed under the [MITNC-1.0 License](LICENSE). See [NOTICE.md](NOTICE.md) for attribution and third-party notices.
