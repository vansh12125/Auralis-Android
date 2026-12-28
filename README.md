<div align="center">

  <img src="docs/auralis-logo.webp" alt="Auralis logo" width="240" />

  # Auralis

  **Your music. Your mood. Your space.**

  A modern, open-source Android music player for music discovery, Shazam-style song recognition, video playback, synced lyrics, playlists, downloads, and a customizable listening experience.

  [![Android CI](https://github.com/vansh12125/Auralis-Android/actions/workflows/android.yml/badge.svg)](https://github.com/vansh12125/Auralis-Android/actions/workflows/android.yml)
  [![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com/about/versions/oreo)
  [![Kotlin](https://img.shields.io/badge/Kotlin-Compose-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
  [![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

  **[Download Auralis v0.4.2](https://github.com/vansh12125/Auralis-Android/releases/download/v0.4.2/Auralis-v0.4.2.apk) · [Release Notes](https://github.com/vansh12125/Auralis-Android/releases/tag/v0.4.2) · [All Releases](https://github.com/vansh12125/Auralis-Android/releases) · [Source Code](https://github.com/vansh12125/Auralis-Android/archive/refs/heads/main.zip)**

  [![Get it on Orion Store](https://raw.githubusercontent.com/RookieEnough/Orion-Store/main/assets/orion-badge.png)](https://rookieenough.github.io/Orion-Data/app/?id=auralis-android)

</div>

---

## Overview

**Auralis v0.4.2** introduces Shazam-style music recognition with free acoustic fingerprinting, animated listening feedback, robust microphone permission and audio handling, rich match metadata, streaming-service links, and a local history of recent identifications.

Auralis is an Android music player built with Kotlin and Jetpack Compose. It combines online music discovery with a personal music library, customizable playback, queue management, and background listening. Playback is powered by AndroidX Media3.

> Auralis is an independent project. It is not affiliated with, endorsed by, or an official client of YouTube, YouTube Music, Spotify, or Google.

## Screenshots

The screenshots below show Auralis running on Android, including its main screens and playback features.

### Home and discovery
![Auralis home screen](docs/screenshots/home.png)

### Search and channel discovery
![Auralis search screen](docs/screenshots/search.png)

### Full-screen audio player
![Auralis audio player](docs/screenshots/audio-player.png)

### Full-screen video player
![Auralis video player](docs/screenshots/video-player.png)

### Synced lyrics
![Auralis lyrics](docs/screenshots/lyrics.png)

### Video and data settings
![Auralis video and data settings](docs/screenshots/video-data-settings.png)

### Queue and playlists
![Auralis queue and playlists](docs/screenshots/queue-playlists.png)

### Channel page
![Auralis channel page](docs/screenshots/channel-page.png)


## What's included

### Music recognition
- **Shazam-style recognition** — identify music playing around you from the Search header or empty search bar, using a dedicated AMOLED Mochy-themed screen and pure-Kotlin acoustic fingerprinting without paid API keys.
- **Recognition results** — view track artwork and metadata, then Play, Play Next, Queue, Save, add to playlists, Download, open Lyrics, share or copy details, and follow enriched links to Shazam, YouTube, YT Music, Spotify, Apple Music, and JioSaavn.
- **Recent identifications** — keep up to 20 local recognition results, with individual delete and clear-all actions.
- **Microphone safety** — optional microphone hardware, runtime permission guidance, denial recovery, and safe playback pause/resume around recognition.

### Music discovery and library
- **Discover music** — browse search-based shelves for trending tracks, music videos, new releases, and album or mix searches.
- **Search** — find songs, topics, and channels. Open channel pages with channel information, songs, and videos, or launch music recognition from the waveform action.
- **Music-first ranking** — prioritizes official audio, music videos, Topic/label channels, and music-platform results while keeping other results available.
- **Search filters** — narrow results to All, Songs, Videos, or Channels; All separates music results from other results.
- **Provider fallback** — NewPipe is the primary extractor; Piped public API instances are used as a fallback for supported searches and stream resolution.
- **Personal library** — save favourites and import audio files stored on your device.
- **Playlists** — create and manage custom playlists, import/export playlist JSON, and import Spotify playlist links or Exportify CSV files.

### Audio and video playback
- **Separate audio and video playback** — video playback is decoupled from the audio player to help audio continue smoothly while video buffers or changes quality.
- **Full-screen player** — portrait 9:16 presentation for audio and video, with blurred artwork depth in audio mode and a translucent Lyrics, Queue, and EQ dock.
- **Landscape video** — 16:9 aspect-fit and Fill display options, with display-cutout support.
- **Landscape swipe gestures** — swipe on the left side to adjust brightness and on the right side to adjust volume, with on-screen indicators and brightness restoration when exiting.
- **Playback controls** — seek, 10-second skip, playback speed, shuffle, repeat, queue controls, playlist actions, Like, and Share.
- **Background playback** — Android Media3 media session, media notification, audio focus handling, and pause-on-headphone-disconnect behaviour.
- **Offline downloads** — save supported audio streams for offline playback, with download status and progress.
- **Equalizer** — built-in equalizer and audio effects.

### Lyrics
- **Multi-source lyrics** — synced and plain lyrics from LyricsPlus, LRCLIB, BetterLyrics, JioSaavn, NetEase, Kugou, YouTube Captions (JSON3), and lyrics.ovh.
- **Karaoke-style sync** — smooth, character-accurate lyric highlighting with word/syllable timing from supported LyricsPlus and BetterLyrics responses.
- **Ambient lyrics backdrop** — artwork-driven gradients and depth blur, simplified automatically in Lite Mode.
- **Redesigned lyrics controls** — tap the lyrics canvas to toggle playback controls, with source, sync offset, refresh, and manual-edit options.
- **Improved track matching** — uses JioSaavn and iTunes artist information to improve matching for label-uploaded and Bollywood tracks.
- **Fast track switching** — deduplicates in-flight lookups, cancels outdated requests, and avoids caching temporary offline errors.

### Data saver and network optimization
- **Data Saver** — configurable mobile video cap of 240p and Wi-Fi cap of 360p.
- **Adaptive quality** — automatic quality selection considers estimated downstream bandwidth and can step down to 144p when playback stalls.
- **Compact streams** — prioritizes lower-bitrate WebM, VP9, and AV1 streams when available.
- **Video & data settings** — inspect connection status and estimated speed; configure codec priority, compact buffering, auto-lower on slow speed, off-screen video pausing, default quality, mobile and Wi-Fi quality caps, and clear the video stream cache.

### Interface and customization
- **Dynamic themes** — artwork-driven colour theming, colour themes, accent colours, and layout preferences.
- **Queue management** — play next, add to queue, remove items, clear upcoming tracks, and jump to a queued track.
- **Volume controls** — adjust device volume and Auralis playback volume separately.
- **Low-memory mode** — adapts selected image and layout behaviour on low-RAM devices.
- **Smooth navigation** — bottom navigation responds to swipe and drag gestures on release.

Feature availability depends on the source stream and Android device. Stream formats, lyrics, and third-party services can change or become unavailable.

## Download and install

### Latest version — v0.4.2

<https://github.com/vansh12125/Auralis-Android/releases/download/v0.4.2/Auralis-v0.4.2.apk>

1. Download the APK on your Android device.
2. Open the downloaded APK.
3. If Android asks, allow your browser or file manager to install unknown apps.
4. Confirm the Android installation prompt.

- **Minimum Android:** Android 8.0 (API 26)
- **Package:** `com.aeri.android`
- **Version:** `0.4.2`
- **Optional permission:** `RECORD_AUDIO` for music recognition; microphone hardware is not required for installation.

> **Build type:** The distributed APK is a debug-signed testing build, not a Play Store production-signed build. Android may ask you to allow installation from the app used to open the APK.

For previous versions and release notes, visit the **[Auralis Releases page](https://github.com/vansh12125/Auralis-Android/releases)**.

## Build from source

### Requirements
- Android Studio with Android SDK 37
- JDK 17
- Gradle 9.6.0 (the CI workflow uses Gradle 9.6.0)
- Internet access to resolve Maven and JitPack dependencies

### Clone

```bash
git clone https://github.com/vansh12125/Auralis-Android.git
cd Auralis-Android
```

Open the folder in Android Studio and allow Gradle to sync. Then run the **app** configuration on an Android device or emulator.

To build from a terminal with Gradle 9.6.0 installed:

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
| Online extraction | NewPipe Extractor, Piped API fallback |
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

Auralis is a player interface, not a content-hosting service. You are responsible for complying with applicable laws, platform terms, and content owners' rights. Only save or redistribute content when you have permission or another valid legal basis. Availability and compatibility of third-party streams and public API instances can change without notice. The Piped fallback improves resilience but does not guarantee playback when YouTube changes its systems or all public instances are unavailable.

## Contributing

Issues and pull requests are welcome. Please include:
- Device model and Android version
- A clear reproduction sequence
- Relevant logs or screenshots (remove personal information)
- The commit or APK version being tested

## Project status

Auralis is under active development. CI confirms that the app compiles and packages; it does not guarantee every online source, stream, download, or device-specific behaviour works at runtime.
