# GitHub repository presentation

Use the following values in the repository's **About** panel (Repository page → gear icon beside About → Edit repository details).

## Description

A lightweight, customizable Android music player with YouTube-powered discovery, queue management, offline downloads, a local music library, and background playback.

## Suggested topics

`android`, `kotlin`, `jetpack-compose`, `music-player`, `android-media3`, `exoplayer`, `offline-music`, `music-discovery`.

## Website

Leave blank unless the project has an official website or download page maintained by the project owner. The GitHub Releases page can be used as the project download link.

## Releases vs Packages

- **Releases** is the right GitHub feature for distributing Auralis APKs, release notes, and source archives. The repository's Android workflow already uploads an APK artifact on each build and publishes an APK when a version tag beginning with `v` is pushed.
- **Packages** is GitHub's package registry (for example, container images, Maven, npm, NuGet, and RubyGems). An Android APK is not a supported GitHub Packages registry format. Do not publish a fake package just to populate this tab; attach APKs to GitHub Releases instead.

## Creating a versioned release

1. Update `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Update `CHANGELOG.md` with the user-facing changes.
3. Commit and push the changes to `main`.
4. Create and push a version tag, for example:

   ```bash
   git tag -a v0.2.1 -m "Auralis 0.2.1"
   git push origin v0.2.1
   ```

5. The `.github/workflows/android.yml` workflow builds the APK and creates a GitHub Release for that tag, attaching the APK and generated release notes.

The first release should be a tested build. Do not describe an unverified CI artifact as a stable release.
