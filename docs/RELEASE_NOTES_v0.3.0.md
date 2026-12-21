# Auralis v0.3.0

## Multi-source music

- Search across YouTube, SoundCloud, and Bandcamp in one results list.
- Play SoundCloud and Bandcamp tracks through their NewPipe Extractor service adapters.
- Keep each track's source identity through the queue, favourites, downloads, and sharing.

## YouTube resilience

- NewPipe remains the primary YouTube provider.
- If NewPipe search or stream resolution fails, Auralis tries Piped's public API.
- The Piped adapter rotates through multiple public instances and remembers the last successful instance.
- The fallback prefers audio streams marked ORIGINAL when track metadata is available. It does not silently choose a labelled dubbed track.

## Existing Auralis features

The existing Media3 player, background playback, queue actions, favourites, local library, downloads, and dedicated About page remain in place.

## Build

- App version: 0.3.0 (version code 6).

## Notes

- Public Piped instances are third-party services and can be unavailable.
- Piped fallback improves resilience but cannot guarantee playback if YouTube changes its systems or all fallback instances are down.
- Android still asks the user to confirm APK installation during in-app updates.
- This release is distributed as a debug APK, not a Play Store production-signed build.
