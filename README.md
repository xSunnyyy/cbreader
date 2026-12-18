# CB Reader

Android comic reader for phones, foldables and tablets.

- **Formats:** CBZ, CBR (RAR4 and RAR5), CB7, CBT, PDF, plus plain ZIP / RAR / 7Z / TAR / EPUB files of images. The format is detected from the file's bytes, so a renamed file still opens.
- **Library:** finds every comic in your Downloads folder (including subfolders), with covers and reading progress. "Open file" adds comics from anywhere else, and file managers can "Open with" CB Reader.
- **Page curl:** drag a page from the right edge (or tap the right/left fifth of the screen) and it curls over like paper.
- **Tap a speech bubble** to zoom straight to it. Tap another bubble to jump to that one, and tap the same bubble or the artwork to zoom back out. Pinch to zoom anywhere.
- **Foldables:** shows one page when folded and a two-page spread when unfolded (the spine sits on the hinge). It switches live without losing your page. The top bar's Auto / 1 page / 2 pages button overrides this.
- Tap the middle of a page (not on a bubble) to show the bar with the page slider.

## Install

Download `CBReader.apk` from the repo's **Releases** page (or build it yourself, below). Open it on the phone and allow "install unknown apps" when asked.

On first launch tap **Allow access** and turn on *All files access*: Android 11+ won't otherwise let an app read other apps' files in Downloads.

## Build

```bash
./gradlew testDebugUnitTest assembleDebug   # APK: app/build/outputs/apk/debug/app-debug.apk
```

Needs JDK 17+ and the Android SDK (platform 35). The render tests can save screenshots of the curl, the spread and the bubble zoom: run them with `SHOTS=/some/dir`.

## Releases

Every build is signed with the key in `signing/` (password `cbreader`), so any APK built from this repo, by GitHub, Android Studio or `./gradlew assembleRelease`, installs over any other.

To publish a version: on GitHub, **Releases → Draft a new release**, type a new tag (e.g. `v1.1`), and **Publish**. A few minutes later GitHub Actions attaches `CBReader.apk` to it. Pushing a tag from git does the same.

Every push also uploads the APK under **Actions → Build APK → latest run → Artifacts**.

The key is public, so anyone could sign an APK that installs as an update of this app. Only install CB Reader from this repo's Releases page.
