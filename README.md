# Chai

Personal modular offline Android toolkit built for Google Pixel phones (Pixel 8 & Pixel 11).

[![Get it on Obtainium](https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/paranoidsp/chai)

## Install & Auto-Update with Obtainium

1. Install [Obtainium](https://github.com/ImranR98/Obtainium/releases/latest) on your Android phone.
2. Tap the **Get it on Obtainium** badge above — or open Obtainium → **Add App** → paste `https://github.com/paranoidsp/chai` → **Add** (or import [`obtainium.json`](obtainium.json)).
3. Obtainium automatically tracks GitHub Releases and installs signed `Chai-v*.apk` updates cleanly in place.

*(You can also download the latest APK directly from [GitHub Releases](https://github.com/paranoidsp/chai/releases/latest).)*

## Sections & Modules

### Astronomy

- **Star Trails** — Manual Camera2 live-stacked long-exposure photography:
  - Queries actual hardware shutter speed, ISO, and lens zoom limits (`0.5x UW` & `1x Main` via `CONTROL_ZOOM_RATIO`).
  - Optical infinity focus lock (`0.00` diopters + fine-tune slider), locked Daylight white balance, OIS/EIS disabled to prevent tripod drift.
  - Continuous back-to-back ~12MP exposures stacked in real time (**Lighten** or **Comet** blend modes), custom duration picker, persistent capture history (`HIST`), per-capture raw frame folders (`Pictures/Chai/StarTrails/StarTrails_<timestamp>/`), and pure OLED screen-off while unlocked.
- **Stack & Timelapse** — Combine existing images offline into star trails or hardware-encoded H.264 MP4 timelapses:
  - Load any saved Star Trails capture folder, any folder on the phone, or multi-selected images, with start/end frame range trimming.
  - Export **Star Trails (JPG)** (Lighten or Short/Med/Long Comet), **Timelapse (MP4)**, or **Growing Trails (MP4)** at `15 / 24 / 30 / 60 fps` in `1080p` or `4K` (`Movies/Chai/Timelapses/`).
- **Red Light Filter** — System-wide night-vision red screen overlay:
  - Preserves dark adaptation across all apps, star charts, and system UI (`TYPE_APPLICATION_OVERLAY`).
  - Adjustable intensity & progressive dimming (`10%`–`90%`) with quick presets (`25%`, `55%`, `75%`, `90%`), remembered across sessions.
  - Persistent notification with one-tap **Turn Off** action and an Android **Quick Settings tile** (**Red Light Filter**) for instant toggling from anywhere.

## Releasing a New Version

Releases are built and signed automatically by [`.github/workflows/release.yml`](.github/workflows/release.yml) whenever a `v*` tag is pushed:

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Commit to `master`, tag, and push:
   ```bash
   git tag v1.0.1
   git push origin master v1.0.1
   ```
3. GitHub Actions builds `app-release.apk` using the persistent release keystore secrets, verifies its signature with `apksigner`, and publishes `Chai-v1.0.1.apk` to GitHub Releases (picked up automatically by Obtainium).

## Local Build

Requires JDK 17, Gradle 8.10.2, and Android SDK 35 (`sdk.dir` in `local.properties`):

```bash
source ~/.config/chai/signing.env
gradle assembleRelease --no-daemon
```

Without release keystore env vars (`KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`), local builds fall back to Android debug signing.

## Changelog & License

- Release history is tracked in [`CHANGELOG.md`](CHANGELOG.md) and viewable directly inside the app via the footer on the Chai home screen.
- Licensed under the [MIT License](LICENSE).
