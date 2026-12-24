# Changelog

All notable changes to **Chai** are documented here and bundled directly inside the app.

## v1.4.0 — 2026-12-24
- Upgraded **Music → Piano** audio engine from basic additive synthesis to real multi-sampled studio audio (23 anchor samples per instrument across all 88 keys from MIT-licensed `FluidR3_GM`), decoded offline on-device via `MediaCodec` with pitch-interpolated resampling, velocity-sensitive low-pass tone shaping, stereo key panning, and room resonance.
- Added an in-bar **Instrument Mode** switcher with 6 modes: **Grand Piano** (default), **Bright Piano**, **Electric Piano**, **Harpsichord**, **Music Box**, and **Church Organ** (with seamless sustain looping while held).

## v1.3.0 — 2026-12-24
- Added **Music → Piano** module: clean, ad-free, 88-key scrollable multi-touch grand piano keyboard (`A0` – `C8`) in immersive landscape fullscreen.
- Includes an interactive 88-key mini-map scrollbar with live pressed-note highlighting, `‹` / `›` octave step buttons, one-tap `C4` jump, adjustable key width (`7`–`21` visible white keys), and `C4 / All / Off` key labels.
- Powered by a low-latency 32-voice polyphonic acoustic-modeled synthesizer (`AudioTrack` low-latency mode, 48 kHz stereo) with Sustain pedal toggle, stereo key panning, and zero extra permissions.

## v1.2.0 — 2026-12-22
- Added **Utilities → Insomnia** module: keep your screen awake with one-time `+N min` timeout extensions (configurable `1m / 5m / 10m / 15m / 30m` step) or unlimited **Insomnia (`∞`)** mode using a PowerManager screen wake lock without ever modifying Android's system screen timeout setting.
- Automatically cancels and resets the moment you press the power button / lock the screen (`ACTION_SCREEN_OFF`), with a live Android countdown notification (`+Nm`, `Insomnia`, `Turn Off`) and live status badge on the Chai home hub.
- Added **Insomnia** Quick Settings tile (tap to add `+N min` or turn off Insomnia) plus one-tap **Add Quick Settings Tile** buttons (Android 13+ `StatusBarManager.requestAddTileService`) inside both **Insomnia** and **Red Light Filter**.
- Added Quick Settings tile long-press routing (`QS_TILE_PREFERENCES`) so long-pressing either tile opens its module directly.

## v1.1.0 — 2026-12-13
- Added **Astronomy → Stack & Timelapse** module: combine existing saved capture folders, any folder on your phone, or multi-selected images offline into **Star Trails (JPG)** (Lighten or Short/Med/Long Comet), **Timelapse (MP4)**, or **Growing Trails (MP4)** (`15 / 24 / 30 / 60 fps`, `1080p / 4K`), with frame-range trimming (`From #` → `To #`) and live preview.
- Added one-tap **TRAIL/MP4** button on Star Trails History cards with saved raw frames to open them directly in Stack & Timelapse.
- Made all image, video, and folder paths clickable across Star Trails, Capture History, and Stack & Timelapse (opens images/videos in Gallery and folders directly in Android Files).

## v1.0.6 — 2026-12-13
- Removed `screenBrightness = 0.01f` override in OLED Screen-Off mode so Pixel's ultra-low night brightness / Extra Dim is never overridden upward (pure `#000000` OLED blackout emits zero light at any brightness level).

## v1.0.5 — 2026-12-13
- Replaced **Dim display & keep unlocked** with true **Turn off screen (keep unlocked)** pure `#000000` OLED blackout (hides status bar & navigation bar so zero OLED pixels are lit, while keeping the phone unlocked; single-tap peeks status, double-tap anywhere wakes without a lock screen flash).
- Added **Turn off screen (keep unlocked)** in **Star Trails** (auto-blacks out when capture begins, plus `OFF` button in HUD) and in **Red Light Filter** (toggle in-app + **Screen Off** action right in the persistent notification).

## v1.0.4 — 2026-12-13
- Added persistent **Star Trails Capture History** (`HIST` button in the Star Trails HUD): logs every session's date/time, frame count, duration, camera settings, stacked output thumbnail/path, and intermediate frames folder, with one-tap **Open** (Gallery) and **Reuse** (load settings back into Star Trails).
- Updated **Save individual frames** to organize each capture's intermediate photos into its own matching folder (`Pictures/Chai/StarTrails/StarTrails_<timestamp>/frame_0001.jpg`, ...).

## v1.0.3 — 2026-12-13
- Added **Custom Duration** picker (hours & minutes, up to 24h) in **Star Trails**, plus elapsed/target time display during finite captures.
- Added **Dim display & keep unlocked** toggle in **Star Trails** (dims UI & backlight to minimum while preventing auto-lock).
- Added system-wide **Dim display & keep unlocked** toggle in **Red Light Filter** (keeps display dimmed and prevents auto-lock across all apps while active so the lock screen won't flash).

## v1.0.2 — 2026-12-13
- Added in-app **Changelog** screen accessible from the Chai home footer, powered directly by `CHANGELOG.md`.
- Added MIT `LICENSE`.

## v1.0.1 — 2026-12-13
- Fixed **Red Light Filter** overlay stopping above the bottom gesture navigation bar on Android 11+ (`fitInsetsTypes = 0` so the tint covers edge-to-edge).

## v1.0.0 — 2026-12-13
- Initial modular release of **Chai** (`org.wisefowl.chai`) with warm dark hub and live status badges.
- Added **Astronomy → Star Trails** module: manual Camera2 live-stacked long exposures (Lighten & Comet modes), 0.5x UW / 1x Main lens switching, optical infinity lock, test shot preview, `DIM` stealth mode, and periodic auto-save to `Pictures/Chai/StarTrails/`.
- Added **Astronomy → Red Light Filter** module: system-wide night-vision screen overlay (`10%`–`90%` intensity + presets), remembered intensity, persistent Turn Off notification, and Quick Settings tile.
- Configured persistent APK release signing, tagged GitHub Releases workflow, and Obtainium auto-update support.
