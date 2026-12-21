# Third-party notices

Auralis incorporates or uses the following open-source projects and APIs. Their names, marks, and copyrights remain with their respective owners.

| Project | Author / maintainer | Purpose | License |
|---|---|---|---|
| [NewPipe Extractor](https://github.com/TeamNewPipe/NewPipeExtractor) | TeamNewPipe contributors | Metadata and stream extraction | GPL-3.0 |
| [NewValve](https://github.com/shalva97/NewValve) | shalva97 | OkHttp downloader integration for NewPipe Extractor | GPL-3.0 |
| [Piped](https://github.com/TeamPiped/Piped) | TeamPiped contributors | Optional public API fallback for YouTube search metadata and stream resolution; API use only, not bundled code | AGPL-3.0 (upstream project) |
| [AndroidX Media3](https://github.com/androidx/media) | Android Open Source Project / Google | ExoPlayer, MediaSession and media UI | Apache-2.0 |
| [Jetpack Compose](https://developer.android.com/compose) | Android Open Source Project / Google | UI toolkit | Apache-2.0 |
| [Coil](https://github.com/coil-kt/coil) | Coil contributors | Image loading | Apache-2.0 |
| [Kotlin](https://kotlinlang.org/) | JetBrains and Kotlin contributors | Language and tooling | Apache-2.0 |

The project owner supplied the Auralis logo artwork used for the app icon and repository branding.

## Important notes

- This list identifies direct, prominent project dependencies; it is not a complete generated software bill of materials for every transitive Gradle dependency.
- Consult each upstream repository and its included license files for the exact terms applicable to a specific version.
- NewPipe Extractor and NewValve are GPL-licensed. Piped is used as a remote API service; Auralis does not bundle or modify the Piped server. Auralis source is therefore published under GPL-3.0-or-later; see [LICENSE](LICENSE).
- Android, Google, YouTube, YouTube Music, Spotify, and all other third-party marks belong to their respective owners. Auralis is not endorsed by or affiliated with them.
