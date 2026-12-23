<div align="center">

  <img src="docs/auralis-logo.webp" alt="Auralis logo" width="240" />

  # Auralis

  **Your music. Your mood. Your space.**

  A modern, open-source Android music player with online music discovery, synced lyrics, dynamic artwork-based theming, queue management, offline downloads, and background playback.

  [![Android CI](https://github.com/vansh12125/Auralis-Android/actions/workflows/android.yml/badge.svg)](https://github.com/vansh12125/Auralis-Android/actions/workflows/android.yml)
  [![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com/about/versions/oreo)
  [![Kotlin](https://img.shields.io/badge/Kotlin-Compose-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
  [![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

  **[Download Latest APK](https://github.com/vansh12125/Auralis-Android/releases/latest/download/Auralis-v0.3.4.apk) · [All Releases](https://github.com/vansh12125/Auralis-Android/releases) · [Download Source](https://github.com/vansh12125/Auralis-Android/archive/refs/heads/main.zip)**

</div>

---

## Overview

Version **0.3.4** introduces full custom playlists with JSON import/export and Spotify link or Exportify `.csv` file import, tuned ExoPlayer buffering and lazy preloading for low-RAM devices, a built-in equalizer with audio effects, and full-screen blurred synced lyrics. Auralis also includes multi-source music discovery and playback through its provider layer, with Piped available as a YouTube fallback backend.

Auralis is an Android music player project built with Kotlin and Jetpack Compose. It brings online music discovery and a personal music library together in one customizable interface. Playback runs through AndroidX Media3, so music can continue while the app is in the background.

> Auralis is an independent, community-style project. It is not affiliated with, endorsed by, or an official client of YouTube, YouTube Music, Spotify, or Google.

## Features

- **In-app updates** — checks GitHub Releases for newer versions and can download the APK and open Android's installer. Android still requires the user to confirm installation. CI reuses a stable signing identity so later APK updates can install over the existing app.

- **Discover music** — browse curated search-based shelves for trending tracks, music videos, new releases, and album/mix searches.
- **Search** — search online tracks, see suggestions, and open a result directly. NewPipe is primary; Piped is attempted if NewPipe fails or returns no results.
- **Provider fallback** — stream resolution retries through Piped public API instances if NewPipe cannot resolve a track. The provider layer is isolated so another extractor can be added without rewriting the player.
- **Player** — artwork, track and channel information, timeline seeking, 10-second skip, shuffle, repeat, speed control, and playback queue.
- **Queue management** — play next, add to queue, remove items, clear upcoming tracks, and jump to a queued track.
- **Video mode** — play a compatible available video stream in the player.
- **Offline downloads** — save supported audio streams for offline playback, with download status and progress.
- **Library** — keep favourites and import audio files stored on the device.
- **Synced lyrics** — fetch timed lyrics through LRCLIB and support locally stored LRC lyrics.
- **Dynamic themes** — artwork-driven colour theming, multiple colour themes, accent colours, and layout preferences.
- **Volume controls** — adjust device volume and Auralis playback volume separately.
- **Media notification** — previous, play/pause, next, favourite, and repeat controls.
- **Background playback** — Media3 media session, media notification, audio focus handling, and pause-on-headphone-disconnect behaviour.
- **Low-memory mode** — adapts selected image and layout behaviour on low-RAM devices.

Feature availability depends on the source stream and the Android device. Search-based discovery shelves are not an official real-time chart feed.

## Screenshots

Screenshots will be added as the interface stabilizes. The logo above is the project-provided Auralis brand artwork.

## Download and install

### Latest version — v0.3.4

**[Download Auralis v0.3.4 APK](https://github.com/vansh12125/Auralis-Android/releases/latest/download/Auralis-v0.3.4.apk)**

1. Download the APK using the link above.
2. Open the downloaded APK on your Android device.
3. If prompted, allow your browser or file manager to install unknown apps.
4. Continue with the Android installation prompt.

For release notes, previous versions, and GitHub's automatically generated source archives, visit the **[Auralis Releases page](https://github.com/vansh12125/Auralis-Android/releases)**.

> **Build type:** This version is currently distributed as a debug APK. It is suitable for testing, but it is not a Play Store-signed production build. Android may ask you to allow installation from the app used to open the APK.

## Build from source

### Requirements

- Android Studio with Android SDK 36
- JDK 17
- Android Gradle Plugin 9.3.1 / Gradle 9.5.0 (the CI workflow uses Gradle 9.5.0)
- Internet access to resolve Maven and JitPack dependencies

### Clone

```bash
git clone https://github.com/vansh12125/Auralis-Android.git
cd Auralis-Android
```

Open the folder in Android Studio and allow Gradle to sync. Then run the **app** configuration on an Android device or emulator.

To build from a terminal with Gradle 9.5.0 installed:

```bash
gradle --no-daemon assembleDebug
```

The APK is generated at:

```
app/build/outputs/apk/debug/app-debug.apk
```

Minimum Android version: **Android 8.0 (API 26)**.

## Technology

| Area | Technology |
|---|---|
| Language | Kotlin |
| UI | Jetpack Compose, Material 3 |
| Playback | AndroidX Media3 / ExoPlayer / MediaSession |
| Artwork | Coil |
| Online extraction | Provider manager, NewPipe Extractor (YouTube, SoundCloud, Bandcamp), Piped API fallback |
| Downloads | Android DownloadManager |
| Async work | Kotlin coroutines |

## Privacy

- No Auralis account is required.
- Favourites, preferences, imported-library references, and lyrics are stored locally on the device.
- Online search and stream extraction make network requests to NewPipe Extractor services or, for YouTube fallback, a public Piped API instance. Public Piped instances are independently operated third-party services.
- Downloads are stored in the app-specific Music directory.
- Auralis does not claim to provide an official YouTube API integration.

## Credits and acknowledgements

Auralis is an independent project. It uses and acknowledges the work of these upstream projects:

- **[NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor)** — media metadata and stream extraction. Copyright and licensing remain with the NewPipe contributors; GPL-3.0.
- **[NewValve](https://github.com/shalva97/NewValve)** by **shalva97** — OkHttp-backed NewPipe Extractor downloader integration. GPL-3.0.
- **[Piped](https://github.com/TeamPiped/Piped)** by TeamPiped — public API fallback for search metadata and stream resolution. Auralis uses the API; it does not bundle the Piped server.
- **[AndroidX Media3](https://github.com/androidx/media)** by the Android Open Source Project / Google — media playback and session APIs. Apache-2.0.
- **[Jetpack Compose](https://developer.android.com/compose)** by the Android Open Source Project / Google — declarative Android UI toolkit. Apache-2.0.
- **[Coil](https://github.com/coil-kt/coil)** — image loading for Kotlin and Android. Apache-2.0.
- **[Kotlin](https://kotlinlang.org/)** by JetBrains and the Kotlin contributors — programming language and tooling.
- **Auralis logo** — artwork supplied by the Auralis project owner for this project.

See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for license and attribution details. Third-party names and trademarks belong to their respective owners.

## Licensing

Auralis is distributed under the **GNU General Public License v3.0 or later**. The project includes GPL-licensed NewPipe/NewValve components; see [LICENSE](LICENSE). Third-party dependencies retain their own copyright and license terms.

## Responsible use

Auralis is a player interface, not a content-hosting service. You are responsible for complying with the applicable laws, platform terms, and rights of content owners. Only save or redistribute content when you have permission or another valid legal basis. Availability and compatibility of third-party streams and public API instances can change without notice. The Piped fallback improves resilience but does not guarantee playback when YouTube changes its systems or all public instances are unavailable.

## Contributing

Issues and pull requests are welcome. Please include:
- Device model and Android version
- A clear reproduction sequence
- Relevant logs or screenshots (remove personal information)
- The commit or APK version being tested

## Project status

Auralis is under active development. CI confirms that the app compiles and packages; it does not guarantee every online source, stream, download, or device-specific behaviour works at runtime.
