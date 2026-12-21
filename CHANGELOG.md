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
