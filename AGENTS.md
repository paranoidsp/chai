# AGENTS.md

Instructions for AI agents working on **Chai** (`org.wisefowl.chai`), a modular offline Android toolkit for Google Pixel phones (currently Pixel 8 & Pixel 11).

## Architecture

- **Hub & Registry (`org.wisefowl.chai`)**
  - `app/src/main/java/org/wisefowl/chai/MainActivity.kt` — Warm dark home hub displaying categorized sections, module cards, and live status badges for running background modules.
  - `app/src/main/java/org/wisefowl/chai/module/ModuleRegistry.kt` — Central declarative list of `ChaiSection`s and `ChaiModule`s. Add new sections/modules here.
  - `app/src/main/java/org/wisefowl/chai/changelog/ChangelogActivity.kt` & `ChangelogParser.kt` — In-app release history viewer automatically populated from root `CHANGELOG.md` bundled into APK assets at build time.
- **Astronomy → Star Trails (`org.wisefowl.chai.astronomy.startrails`)**
  - `CameraInfoProvider.kt` — Queries Camera2 back camera capabilities (exposure range, ISO range, zoom ratio range, OIS, optimal ~12MP 4:3 JPEG capture size).
  - `CaptureConfig.kt` — `BlendMode`, `CaptureStatus`, `CameraCapabilities`, `CaptureSettings`, `CaptureState`.
  - `StarTrailStacker.kt` — Lighten & Comet `IntArray` stacking engine, EXIF rotation handling, downscaled live preview generation, and MediaStore JPEG output (`Pictures/Chai/StarTrails/`).
  - `CaptureService.kt` — `ForegroundService` (`camera`) + `PARTIAL_WAKE_LOCK` owning the Camera2 session, capture loop, `StateFlow<CaptureState>`, and `activeSummary` badge state.
  - `StarTrailsActivity.kt` — Red night-vision UI, dynamic hardware-clamped controls, custom duration picker, dim/keep-unlocked toggle, test shot preview, quick red-filter toggle, `DIM` stealth mode, and history launcher.
  - `CaptureHistoryStore.kt` & `CaptureHistoryActivity.kt` — Persistent JSON capture log (`filesDir/startrails_history.json`) storing settings, output URIs/paths, and per-capture intermediate frame folders (`Pictures/Chai/StarTrails/StarTrails_<timestamp>/`), with thumbnail viewer and settings reuse.
- **Astronomy → Stack & Timelapse (`org.wisefowl.chai.astronomy.lab`)**
  - `ImageSourceLoader.kt` — Discovers Star Trails frame folders via `MediaStore`, loads SAF folders (`DocumentsContract`) or multi-picked images with natural filename sorting.
  - `MediaLabProcessor.kt` — Offline Lighten/Comet JPEG restacker (`Pictures/Chai/StarTrails/`) and `MediaCodec` (`COLOR_FormatSurface`) + `MediaMuxer` H.264 MP4 encoder (`Movies/Chai/Timelapses/`) supporting standard timelapses and cumulative growing star trails videos.
  - `StackTimelapseActivity.kt` — Night-vision UI with source pickers, frame-range trimming, live preview, and clickable output file/folder links.
- **Astronomy → Red Light Filter (`org.wisefowl.chai.astronomy.redlight`)**
  - `RedFilterService.kt` — `ForegroundService` (`specialUse`) rendering a `TYPE_APPLICATION_OVERLAY` night-vision screen tint across all apps with persisted intensity (`SharedPreferences`).
  - `RedFilterTileService.kt` — Quick Settings `TileService` for one-tap toggling from the system shade.
  - `RedLightActivity.kt` — Dedicated red-vision control screen with toggle, intensity slider, presets, and one-tap Quick Settings tile installer.
- **Utilities → Insomnia (`org.wisefowl.chai.utilities.insomnia`)**
  - `InsomniaService.kt` — `ForegroundService` (`specialUse`) holding a `SCREEN_BRIGHT_WAKE_LOCK` for timed (`+N min`) extensions or unlimited Insomnia mode without mutating `Settings.System.SCREEN_OFF_TIMEOUT`; auto-dispels on `ACTION_SCREEN_OFF` and displays a native chronometer countdown notification with quick actions.
  - `InsomniaTileService.kt` — Quick Settings `TileService` showing live status (`Off`, countdown + added time, or `∞ Until lock`); tapping extends by `+N min` or cancels Insomnia.
  - `InsomniaActivity.kt` — Warm-dark control screen with live timer display, `+N min` / `Insomnia (∞)` / `Turn Off` controls, tap-increment presets, and an in-app **Add Insomnia Tile to Quick Settings** button (`StatusBarManager.requestAddTileService`).
- **Music → Piano (`org.wisefowl.chai.music.piano`)**
  - `PianoModel.kt` — 88-key layout geometry (`A0`–`C8`, 52 white + 36 black keys), MIDI frequencies, `LabelMode` (`C_ONLY` / `ALL` / `OFF`), and `PianoSoundMode` (6 instrument modes).
  - `PianoSampleLoader.kt` & `PianoAudioEngine.kt` — Low-latency 32-voice polyphonic multi-sample engine playing 23-note studio OGG banks (`assets/piano/<mode>/*.ogg` from MIT-licensed `FluidR3_GM`) decoded via `MediaCodec` with pitch-interpolated resampling, velocity-sensitive tone filtering, seamless organ sustain looping, stereo key panning, room resonance, and Sustain pedal support.
  - `PianoKeyboardView.kt` & `MiniKeyboardScrollbarView.kt` — Multi-touch 88-key keyboard with glissando, velocity sensitivity, adjustable key width (`7`–`21` white keys), and interactive 88-key overview scrollbar.
  - `PianoActivity.kt` — Immersive landscape fullscreen keyboard screen with display-cutout safe top bar, instrument mode switcher (`Grand Piano`, `Bright Piano`, `Electric Piano`, `Harpsichord`, `Music Box`, `Church Organ`), `C4` jump, label toggle, Sustain toggle, and persisted preferences.
- **Shared Utilities (`org.wisefowl.chai.util`)**
  - `QsTileInstaller.kt` — Android 13+ `StatusBarManager.requestAddTileService` wrapper with fallback guidance on older APIs.
  - `QsTilePreferencesActivity.kt` — Routes `ACTION_QS_TILE_PREFERENCES` tile long-presses directly to the matching module screen.

## Key Implementation Rules

- **In-repo modular growth:** Commit all modules directly into this repo under `org.wisefowl.chai.<section>.<module>` and register them in `ModuleRegistry`. Do **not** over-engineer dynamic/external plugin loading (that may only happen much later); instead keep module boundaries clean and self-contained, keep `CAMERA` and other module-specific hardware features `android:required="false"` in `AndroidManifest.xml`, and request permissions lazily inside each module.
- **Edge-to-edge insets:** Always apply `WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()` padding on every activity so top/bottom controls never collide with Pixel status bars, camera cutouts, or gesture navigation bars.
- **Camera2 manual pipeline (Star Trails):** Keep `CONTROL_MODE = CONTROL_MODE_AUTO` while locking `CONTROL_AE_MODE_OFF`, `CONTROL_AF_MODE_OFF`, and `CONTROL_AWB_MODE_DAYLIGHT` (setting `CONTROL_MODE_OFF` disables color correction and causes green-tinted frames). Always disable OIS and video stabilization during capture.
- **Coroutine cleanup:** Any session finalization/saving in `finally` blocks must run inside `withContext(NonCancellable)` so user-initiated cancellation never aborts saving or leaves the UI stuck.
- **Memory:** Keep full-res frames in reusable `IntArray` buffers and recycle decoded `Bitmap`s immediately; only allocate small downscaled bitmaps for live UI preview.
- **Offline-first:** Never require internet access or Play Services at runtime.

## Build & Verification

Requires JDK 17, Gradle 8.10.2 (pinned in `mise.toml`), and Android SDK 35 (`sdk.dir` in `local.properties`).

```bash
source ~/.config/chai/signing.env
gradle assembleRelease --no-daemon
```

Verify the APK signature with:

```bash
apksigner verify --verbose --print-certs app/build/outputs/apk/release/app-release.apk
```

## Releases & Tagging Policy

- **Only tag substantial releases that the user wants to test on their phones.** Do **not** tag every commit.
- Regular commits go directly to `master` without tags.
- Pushing a `v*` tag triggers [`.github/workflows/release.yml`](.github/workflows/release.yml), which signs the APK using GitHub Actions secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) and publishes `Chai-vX.Y.Z.apk` to GitHub Releases for automatic Obtainium updates.
- Before creating a release tag:
  1. Add the new release entry to `CHANGELOG.md` (automatically bundled into the in-app Changelog).
  2. Bump `versionCode` (integer) and `versionName` (matching the tag without `v`) in `app/build.gradle.kts`.
  3. Commit to `master`, then tag and push (`git tag vX.Y.Z && git push origin master vX.Y.Z`).
- **Never commit keystores, `signing.env`, or `local.properties`.** Local release keystore backup lives outside the repo at `~/.config/chai/`.
