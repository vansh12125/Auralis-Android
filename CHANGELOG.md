## What's New in Auralis v0.4.2

### Music Recognition (Shazam-Style)
- **Dedicated Recognition Screen**: Tap the waveform button in the Search header or empty search bar to identify songs playing around you, styled to match Auralis's pure AMOLED **Mochy** theme.
- **Animated Listening UI**: Features a spring-press center orb, live microphone-reactive pulsing ripple rings (StartOffset continuous waves), an animated 5-bar equalizer while listening, progress ring, smooth AnimatedContent transitions, and a dynamic album-art ambient gradient when a match is found.
- **Free Acoustic Fingerprinting**: Pure-Kotlin Shazam-compatible signature generator (ShazamSignature.kt) with no paid API keys or extra Gradle dependencies, supporting progressive lookups (~4s, ~7s, ~11s) and sample-rate fallback (16 kHz → 44.1 kHz → 48 kHz).
- **Complete Permission Handling**: Handles RECORD\_AUDIO runtime prompts, rationale explanations, permanently denied detection with an **Open App Settings** shortcut, missing-microphone detection, and automatic permission re-checking on resume.
- **Validation, Error Recovery &amp; Audio Safety**: Checks internet connectivity, microphone availability/busy state, read errors, room silence / too-quiet audio, rate limits (429), timeouts, server errors, malformed JSON, and safe microphone release on stop/cancel. Automatically pauses Auralis playback while listening and resumes if canceled or unmatched.
- **Play Options &amp; All Streaming Links**: After matching a song, shows artwork, title, artist, album, year, genre, label, and explicit metadata; auto-searches Auralis for **Play**, **Play Next**, **Queue**, **Save**, **Add to Playlist**, **Download**, **Lyrics**, and alternate versions; adds **Share** / **Copy** actions; enriches direct links via Songlink/Odesli for **Shazam**, **YouTube**, **YT Music**, **Spotify**, **Apple Music**, and **JioSaavn** (with search fallbacks); and saves up to 20 recent identifications locally with delete and clear-all options.

### Bug Fixes &amp; Stability
- Fixed Unresolved reference errors for encodeQuery / encodePath by moving them to file-level helpers in SongRecognizer.kt.
- Fixed the nullable @Composable lambda inference hazard on MochyPillSearchField's trailing slot in MainActivity.kt.
- Marshaled all recognizer UI state callbacks onto Dispatchers.Main.immediate, added proper CancellationException propagation, guarded AudioRecord.stop() with STATE\_INITIALIZED, added a wall-clock timeout against hung OEM read() loops, guarded JSON "null" strings, deduplicated LazyColumn keys, and fixed exit-transition flashing when rescanning.
- Added safe FLAG\_ACTIVITY\_NEW\_TASK handling for non-Activity contexts when opening external links, sharing, or launching App Settings.

### Release Checklist
- **Tag:** v0.4.2
- **APK:** Auralis-v0.4.2.apk
- **Min Android:** 8.0 (API 26)
- **New Permission:** RECORD\_AUDIO (optional microphone hardware feature)

---

## What's New in Auralis v0.4.0

### Video Playback, Low-Data Optimization & Data Saver
- **Decoupled Audio & Video**: Video now runs separately from the audio player so music keeps playing smoothly even if video buffers or switches quality, staying synced automatically.
- **Data Saver Mode**: New persisted toggle that caps mobile video to `240p` and Wi-Fi to `360p`, tightens buffer-ahead to save data on skips, and prioritizes compact streams.
- **Low-Speed Network Optimization**: Auto quality now respects live downstream bandwidth estimates, favors compact WebM/VP9/AV1 lower-bitrate streams, uses faster start buffers, and automatically steps down (all the way to `144p`) when playback stalls.
- **New `Video & data` Settings Page**: View live connection status, estimated speed, and active auto cap; switch Data Saver, low-data codec priority, compact buffering, auto-lower on slow speed, and pause video off-screen; set default, mobile data, and Wi-Fi max qualities; and clear the video stream cache.

### Redesigned Full-Screen Player (Audio & Video)
- **9:16 Full-Screen Background**: Vertical playback now fills the screen edge-to-edge for both video and audio, with blurred album-art depth behind controls in audio mode and translucent glass dock (`Lyrics`, `Queue`, `EQ`).
- **Landscape 16:9 Full-Screen Video**: Added display-cutout support and a `16:9` / `Fill` toggle defaulting to crisp `16:9` aspect fit.
- **Cleaner Player Controls**: Streamlined pure-white transport controls, always-visible quick actions (`-10s`, speed, `+10s`, `Playlist`, `Save`), Share placed beside Like, duplicate video/menu dots removed, and clickable artist/channel names.

### Multi-Source Lyrics Engine
- **8 Live Lyrics Sources**: Fetches synced and plain lyrics across **LyricsPlus**, **LRCLIB**, **BetterLyrics**, **JioSaavn**, **NetEase**, **Kugou**, **YouTube Captions (JSON3)**, and **lyrics.ovh** with automatic fallback waves.
- **Better Track Matching**: Resolves real artist names via JioSaavn and iTunes when YouTube videos are uploaded by record labels, fixing failed/missing lyrics on Bollywood and label releases.
- **In-Flight Deduplication & Caching**: Cancels outdated lookups when skipping tracks quickly and avoids caching temporary offline errors.

### Search, Channels & Navigation
- **Channel Suggestions & Pages**: Search now suggests channels alongside songs and topics. Tapping a channel from search or the player opens a dedicated channel page with channel info, songs, and videos.
- **Refined Bottom Navigation**: Swiping/dragging the bottom bar now switches screens smoothly when you release instead of jumping mid-drag.
- **UI & Performance Polish**: Improved player options styling/contrast, fixed inconsistent upload-date display, removed the redundant Lyrics section from Settings, and tuned animations for smoother playback.

### Release Checklist
- **Tag:** `v0.4.0`
- **APK:** `Auralis-v0.4.0.apk`
- **Min Android:** 8.0 (API 26)

---

## What's New in Auralis v0.3.4

### Playlists & Imports
- **Custom Playlists**: Create, rename, edit descriptions, duplicate, delete, reorder tracks (drag or move up/down), sort (title, artist, duration), filter within a playlist, and play/shuffle or add to queue.
- **JSON Export & Import**: Export individual playlists or full backups as `.json`, share JSON directly, and import via file picker or pasted JSON.
- **Spotify Import (Link & CSV)**: Import public Spotify playlists by link/URI/ID (no API key needed) or via Exportify `.csv` file picker / paste, with bounded 2-at-a-time track matching.
- **Hardened Import Validation**: Added file-size caps (5 MB JSON / 4 MB CSV / 3 MB HTML), binary-file and null-byte rejection, URI/URL sanitization, deduplication, safe error handling across device audio, JSON, Spotify/CSV, and lyrics imports.

### Playback, UI & Low-End Performance
- **Low-RAM ExoPlayer Tuning**: Dynamic cache sizing (64 MB on low-RAM or low-storage devices, 128 MB standard), RAM-aware buffering, and playback-gated lazy preload that defers next-track buffering on low-RAM or metered/data-saver networks.
- **Synced Lyrics View**: Dedicated lyrics button opening a full blurred album-art view with animated glowing synced lyrics and subtitle/external lyrics fallbacks.
- **Mini-Player & Queue**: Swipe down on the mini-player to stop playback and clear the queue.
- **Bug Fixes**: Fixed Kotlin build issues (`runSpotifyImport` ordering, `PlayerTimeline` gesture return labels, K2 type inference in `PlaylistStore`), `onTrimMemory` cleanup trigger, and main-thread state updates during Spotify imports.
- **Tag:** v0.3.4
- **Title:** Auralis v0.3.4
- **APK:** Auralis-v0.3.4.apk

---

## [0.3.1] - 2026-12-21

### Fixed
- Replace the three hardcoded Piped fallback hosts with dynamic instance discovery from the official Piped instance directory.
- Cache discovered instances for 30 minutes and retain a broader fallback list if the directory is unreachable.
- Try the remembered working instance first, then all discovered and fallback instances.
- Report the number of attempted servers and the last connection errors instead of a generic failure.

# Changelog

## [0.3.0] - 2026-12-21

### Added
- Provider manager to decouple search and playback from a single source.
- Unified search across YouTube, SoundCloud, and Bandcamp.
- Piped public-instance fallback for YouTube search and stream resolution when NewPipe fails.
- Source-aware track references so queue, favourites, sharing, and playback retain the originating service.
- Original-audio track preference is preserved in the Piped fallback when track metadata is available.

### Changed
- Existing Media3 player, queue, downloads, and library continue to handle all normalized tracks.
- README and third-party notices document the additional provider services.

Notable Auralis changes are recorded here.

## 0.2.0

- Rebranded the Android application as Auralis.
- Added the supplied Auralis launcher artwork.
- Added repository documentation, build instructions, licensing and third-party credits.
- Added physical back handling so Back closes the full-screen player and returns to the app instead of exiting it.
- Added tagged APK release publishing through GitHub Actions.

## 0.1.0

- Initial Compose-based music player, online search, player controls, queue, downloads, local library, themes, and Media3 background playback.
