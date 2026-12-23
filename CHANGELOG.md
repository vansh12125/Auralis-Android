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
