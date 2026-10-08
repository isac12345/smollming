# Smollming

Read-only phone monitor for Android: memory, CPU, GPU, battery, temperature, FPS, with floating
panels on top of other apps. **It never changes any system setting or tweak.**

Monitor HP Android, hanya baca. Memori, CPU, GPU, baterai, suhu, FPS, dengan panel melayang di
atas aplikasi lain. **Tidak pernah mengubah pengaturan atau tweak sistem.**

## Screens / Layar
- **Home**: banner, "Last opened" card (app, FPS, game booster status), tiles for Memory, CPU, GPU, Battery. Tap a tile for details (per-core bars, speed limits, swap/zram, ...). "Processes & threads" is a separate page.
- **Floating**: one draggable panel with three views. Tap: FPS pill <-> info view with a Record button. Record: red pill with FPS, tap to stop. Hold: hide (notification button "Show" brings it back; nothing is read while hidden). The busiest-threads panel is separate with its own switch. Panels hide while the app window is open. Panels always stay inside the screen (position remembered separately for portrait and landscape), are re-added when the screen turns on / unlocks, and the service is re-started when the app is opened. Settings > "Keep running" asks the system not to close the app in the background.
- **FPS**: recordings with chart, frame time, 1% low, stutters, export CSV.
- **Settings**: data access (Basic / Shizuku / Root), permissions, "This phone" check, language, theme, wallpaper, update speed (1/2/3 s), FPS method (Auto / Light / Detail), battery power calibration (display only).

## Build
JDK 17 and Gradle 8.10+ (no wrapper jar): `gradle assembleRelease`
APK: `app/build/outputs/apk/release/app-release.apk` (signed with the debug key so it installs; not debuggable, which matters for UI speed).
GitHub Actions (`.github/workflows/build.yml`) builds on push to main and uploads `Smollming-apk`. Push a tag like `v1.0.0` to attach it to a Release.

## Built to stay light (games must not stutter)
- Release build (non-debuggable). Debug builds make Compose UI much slower.
- One sampling thread at background priority; the helper shell is reniced to 19.
- One shell round trip per tick made of shell builtins only (no cat/grep/dumpsys per tick).
- Home reads no process list. Processes & threads are read only while that page is open.
- Front app: `/dev/cpuset/top-app/cgroup.procs` (a handful of pids) + `oom_score_adj`. No `dumpsys activity`.
- FPS: `service call SurfaceFlinger 1013` frame counter (Auto / Light). "Detail" reads per-frame times of the app layer. Auto falls back to the layer method when the counter does not work. FPS is read only while the floating panel is visible or while recording (1 s interval); the last good value is kept for 3 samples so the number does not flicker.
- Engine status (FAS-RS mode, Uperf) every 5 ticks, only while Home is open. Read-only.
- Update speed 1 / 2 / 3 s (default 2 s). Recording samples every 1 s. Sampling pauses when the screen is off or nothing needs data.
- UI: one-layer wallpaper (alpha), tiles get plain values so unchanged tiles are skipped, bars animate in the draw phase, no cross-fade between tabs, no blur, no looping animation.

## Data access
| Data | Basic | Shizuku / Root |
|---|---|---|
| Memory, swap, battery power and temp | yes | yes |
| CPU speed, GPU speed, chip temp (if exposed) | sometimes | yes |
| CPU load per core / cluster, processes | estimate only | yes |
| FPS, front app, threads, recording, booster status | no | yes (booster status needs Root) |

GPU: speed is shown. Load only if the phone exposes a load file (discovered once, including the GPU `device` folder). Otherwise "load not available".

## Layout
    app/src/main/java/com/smollming/monitor/
      core/     Prefs, UiState, AppState, locale + helpers
      access/   ShellSession (persistent shell), Access (Basic / Shizuku / Root)
      data/     Sampler, Monitor, RecordStore, MemReader, DeviceInfo
      overlay/  OverlayManager (views), OverlayText, MonitorService (foreground service)
      ui/       Compose screens and components
    app/src/main/assets/sh/   shell snippets (base, fg, engine, caps, procs, gpu, ...)
    app/src/main/res/values(-in)/strings.xml   English / Indonesian text

| Data | Basic | Shizuku / Root |
|---|---|---|
| Memory, swap, battery power and temp | yes | yes |
| CPU speed, GPU, chip temp (if the phone exposes them) | sometimes | yes |
| CPU load per cluster, busiest apps | estimate only | yes |
| FPS, front app, thread monitor, recording | no | yes |

GPU: nodes are discovered once (any devfreq entry or folder whose name looks like gpu, mali, kgsl, g3d,
bifrost, valhall, sgpu, powervr; names with numbers are fine). If the phone has no GPU load file, only the
speed is shown. Extra paths can be added in `app/src/main/assets/sh/gpu.sh` and `base.sh`.
