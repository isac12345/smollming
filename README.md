# Smollming

Read-only phone monitor for Android: memory, CPU, GPU, battery, temperature, FPS, with floating
panels on top of other apps. **It never changes any system setting or tweak.**

Monitor HP Android, hanya baca. Memori, CPU, GPU, baterai, suhu, FPS, dengan panel melayang di
atas aplikasi lain. **Tidak pernah mengubah pengaturan atau tweak sistem.**

## Screens / Layar
- **Home**: tiles for memory, CPU (with mini trend), GPU, battery (with mini trend), busiest apps. Tap Memory or CPU for details.
- **Floating**: load monitor, thread monitor, FPS record button (draggable). Panels hide while the app is open.
- **FPS**: recordings with chart, 1% low, stutters, export CSV.
- **Settings**: data access (Basic / Shizuku / Root), permissions, "This phone" check, language (System / English / Indonesia), theme, wallpaper, update speed, battery power calibration (display only).

## Build
JDK 17 and Gradle 8.10+ (no wrapper jar is included): `gradle assembleDebug`
APK: `app/build/outputs/apk/debug/app-debug.apk`. Optional: `gradle wrapper --gradle-version 8.10.2`.

GitHub Actions (`.github/workflows/build.yml`) builds on push to main and uploads `Smollming-debug-apk`.
Push a tag like `v1.0.0` to attach the APK to a Release.

## Built to stay light (games must not stutter)
- One sampling thread at background priority; the helper shell is reniced to 19.
- One shell round trip per tick, made of shell builtins only (`read`, `case`, loops). No `cat`/`grep`/`dumpsys` per tick.
- Front app comes from `/proc/*/oom_score_adj` + `top-app` cgroup. No `dumpsys activity` (it takes system locks).
- FPS uses `dumpsys SurfaceFlinger --latency` only while the load panel shows FPS or while recording.
- App list every 3 ticks, chip temperature every 5 ticks. Sampling pauses when the screen is off or nothing needs data.
- Update speed: 1 / 2 / 3 seconds. UI only samples while its screen is open.
- Animations are short fades and slides that run once. Nothing loops.

## Data access
| Data | Basic | Shizuku / Root |
|---|---|---|
| Memory, swap, battery power and temp | yes | yes |
| CPU speed, GPU, chip temp (if the phone exposes them) | sometimes | yes |
| CPU load per cluster, busiest apps | estimate only | yes |
| FPS, front app, thread monitor, recording | no | yes |

GPU: nodes are discovered once (any devfreq entry or folder whose name looks like gpu, mali, kgsl, g3d,
bifrost, valhall, sgpu, powervr; names with numbers are fine). If the phone has no GPU load file, only the
speed is shown. Extra paths can be added in `app/src/main/assets/sh/gpu.sh` and `base.sh`.

## Layout
    app/src/main/java/com/smollming/monitor/
      core/     Prefs, UiState, AppState, locale + helpers
      access/   ShellSession (persistent shell), Access (Basic / Shizuku / Root)
      data/     Sampler, Monitor, RecordStore, MemReader, DeviceInfo
      overlay/  OverlayManager (views), OverlayText, MonitorService (foreground service)
      ui/       Compose screens and components
    app/src/main/assets/sh/   shell snippets
    app/src/main/res/values(-in)/strings.xml   English / Indonesian text
