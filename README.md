# CB Reader

Android comic reader for phones, foldables and tablets.

- **Formats:** CBZ, CBR (RAR4 and RAR5), CB7, CBT, PDF, plus plain ZIP / RAR / 7Z / TAR / EPUB files of images. The format is detected from the file's bytes, so a renamed file still opens.
- **Library:** finds every comic in your Downloads folder (including subfolders), with covers and reading progress. "Open file" adds comics from anywhere else, and file managers can "Open with" CB Reader.
- **Page curl:** drag a page from the right edge (or tap the right/left fifth of the screen) and it curls over like paper.
- **Tap a speech bubble** to zoom straight to it. Tap another bubble to jump to that one, and tap the same bubble or the artwork to zoom back out. Pinch to zoom anywhere.
- **Foldables:** shows one page when folded and a two-page spread when unfolded (the spine sits on the hinge). It switches live without losing your page. The top bar's Auto / 1 page / 2 pages button overrides this.
- Tap the middle of a page (not on a bubble) to show the bar with the page slider.

## Install

Download `app-debug.apk` from the latest **Build APK** run under the repo's Actions tab (or build it yourself, below). Open it on the phone and allow "install unknown apps" when asked.

On first launch tap **Allow access** and turn on *All files access*: Android 11+ won't otherwise let an app read other apps' files in Downloads.

## Build

```bash
./gradlew testDebugUnitTest assembleDebug   # APK: app/build/outputs/apk/debug/app-debug.apk
```

Needs JDK 17+ and the Android SDK (platform 35). The render tests can save screenshots of the curl, the spread and the bubble zoom: run them with `SHOTS=/some/dir`.
