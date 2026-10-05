# Smollming

Read-only phone monitor for Android. Shows CPU, GPU, memory, battery, temperature and FPS,
with floating panels on top of other apps. **It never changes any system setting or tweak.**

Monitor HP Android, hanya baca. Menampilkan CPU, GPU, memori, baterai, suhu, dan FPS,
dengan panel melayang di atas aplikasi lain. **Tidak pernah mengubah pengaturan atau tweak sistem.**

## Features / Fitur
- Home: memory, swap, CPU per cluster, GPU, battery power, temperature, busiest apps
- Floating: load monitor, thread monitor, FPS recorder button (draggable)
- FPS records: chart, average / 1% low / 5% low / stutters, export CSV
- Memory: swap, zram, VM settings, swap activity, meminfo (all read-only)
- Data access: **Basic** (no setup), **Shizuku**, or **Root**
- "This phone" check: shows which features work on the device
- Languages: English and Bahasa Indonesia (System / English / Indonesia)
- Battery power calibration (changes the displayed number only)

## Build
Needs JDK 17 and Gradle 8.10+ (no wrapper jar is included).

    gradle assembleDebug
    # APK: app/build/outputs/apk/debug/app-debug.apk

Optional: `gradle wrapper --gradle-version 8.10.2` to generate `gradlew`.

### GitHub Actions
Push to `main` (or run the workflow manually). The APK is uploaded as the artifact
`Smollming-debug-apk`. Push a tag like `v1.0.0` to attach the APK to a GitHub Release.

## How data is read
All reads are shell commands on `/proc`, `/sys` and `dumpsys`, plus Android battery APIs.

| Data | Basic | Shizuku / Root |
|---|---|---|
| Memory, swap, battery power, battery temp | yes | yes |
| CPU speed, GPU, chip temp (if the phone exposes them) | sometimes | yes |
| CPU load per cluster, busiest apps | estimate only | yes |
| FPS, front app, thread monitor, recording | no | yes |

FPS comes from `dumpsys SurfaceFlinger --latency` (games / SurfaceView) with a
`dumpsys gfxinfo` fallback (normal apps).
Paths for GPU load/frequency differ per chip (Adreno, Mali, MediaTek, Tensor).
Add more paths in `app/src/main/assets/sh/base.sh`.

## Project layout
    app/src/main/java/com/smollming/monitor/
      core/     Prefs (settings), UiState, locale + small helpers
      access/   ShellSession (persistent shell), Access (Basic / Shizuku / Root)
      data/     Sampler (reads + parses), Monitor (loop + recording), RecordStore, MemReader, DeviceInfo
      overlay/  OverlayManager (views), MonitorService (foreground service)
      ui/       Compose screens
    app/src/main/assets/sh/   shell snippets
    app/src/main/res/values(-in)/strings.xml   English / Indonesian text
