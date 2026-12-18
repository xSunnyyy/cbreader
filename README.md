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

## Release APK (your own signed build)

Run ▶ in Android Studio installs a *debug* build. For a real release APK:

1. **Build → Generate Signed App Bundle or APK → APK → Next.**
2. Under *Key store path* click **Create new…**, save it somewhere safe **outside this folder**, set passwords, alias `cbreader`, and any name. **Back this file up**: every future update must be signed with the same key, or Android makes you uninstall (and lose reading progress) first.
3. Choose the **release** build variant and click **Create**. The APK lands in `app/release/app-release.apk`.

To build releases from the command line or the Build Variants panel instead, create `keystore.properties` next to `settings.gradle.kts` (it is git-ignored):

```properties
storeFile=C:/path/to/cbreader.jks
storePassword=...
keyAlias=cbreader
keyPassword=...
```

Then `./gradlew assembleRelease` gives `app/build/outputs/apk/release/app-release.apk`.

## Release APKs from GitHub

GitHub Actions builds the app on every push. To have it build *signed* release APKs with your key:

1. On Windows, copy your key file to the clipboard as text (PowerShell):
   ```powershell
   [Convert]::ToBase64String([IO.File]::ReadAllBytes("C:\path\to\cbreader.jks")) | Set-Clipboard
   ```
2. On GitHub: **Settings → Secrets and variables → Actions → New repository secret**, and add:
   - `KEYSTORE_BASE64`: paste the clipboard
   - `KEYSTORE_PASSWORD`: the key store password
   - `KEY_ALIAS`: `cbreader` (or the alias you chose)
   - `KEY_PASSWORD`: the key password
3. Publish a version by pushing a tag:
   ```bash
   git tag v1.0
   git push origin v1.0
   ```
   A few minutes later **Releases** has `CBReader.apk`, ready to download on your phone.

Every push also leaves the APKs under **Actions → Build APK → (latest run) → Artifacts** (needs a GitHub login; downloads as a zip).
