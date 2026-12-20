# Smollming

Read-only phone monitor for Android: memory, CPU, GPU, battery, temperature, FPS, with floating
panels on top of other apps. It never changes any system setting or tweak.

## Requirements

Most of the useful data needs **Shizuku or root**. Without either one, Smollming runs in Basic mode
and most panels stay empty.

| Feature | Basic (no access) | Shizuku or root |
|---|---|---|
| Memory, swap, battery, temperature | yes | yes |
| CPU and GPU speed, chip temperature | sometimes | yes |
| CPU load per core, busiest apps | estimate only | yes |
| FPS, front app, thread list, recording | no | yes |

Basic mode still shows memory, battery and temperature, and it shows CPU and GPU speed on some
phones. Everything else is left out rather than faked. Settings has a "This phone" page that runs
the same check and tells you exactly what works on your device.

Pick the access level under Settings > Data access. Root also unlocks the game booster status.

## Permissions

| Permission | Why Smollming needs it |
|---|---|
| `SYSTEM_ALERT_WINDOW` | The floating panels on top of other apps. Android asks you to grant this by hand. |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` | Keeps the panels alive while you use another app. A notification stays visible while it runs. |
| `POST_NOTIFICATIONS` | That notification, and the "hidden" reminder. |
| `RECEIVE_BOOT_COMPLETED` | Brings the panels back after a reboot if you left them on. |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Stops the system from killing the service in the middle of a game. You can skip it. |

There is no internet permission and no analytics. Nothing leaves the phone.

## Screens

- **Home**: banner, a "Last opened" card (app, FPS, game booster status), and tiles for Memory,
  CPU, GPU and Battery. Tap a tile for detail (per-core bars, speed limits, swap and zram). The
  process and thread list lives on its own page, not here.
- **Floating**: one draggable panel. Tap to switch between the FPS pill and the info view, which
  has the Record button. Hold to hide it; the notification brings it back. Six panel styles (List,
  Bar, Cards, Rings, Graph, Mini), each with a live preview. The busy-threads panel is separate and
  has its own switch. Panels hide while the app window is open, stay inside the screen, remember
  their spot per orientation, and are re-added when the screen turns on or unlocks. Settings >
  "Keep running" asks Android not to close the app in the background.
- **FPS**: summary tiles, a filter per game, one card per recording. Detail view has a ring, an
  area chart you can touch to read any point, 1% and 5% low, stutters, slowest moments, and CSV
  export.
- **Settings**: data access, permissions, the "This phone" check, language, theme, wallpaper,
  update speed (1/2/3 s), FPS method (Auto / Light / Detail), and battery power calibration
  (display only).

## Build

JDK 17 and Gradle 8.10+. There is no wrapper jar in the repo.

```
gradle assembleRelease
```

The APK lands in `app/build/outputs/apk/release/app-release.apk`. Release builds are what you want
to install: debug builds make the Compose UI noticeably slower.

GitHub Actions builds on every push to main and uploads the result as the `Smollming-apk`
artifact. Push a tag like `v1.0.0` and the workflow also attaches the APK to a release.

## Built to stay light

A game is usually running at the same time, so the app stays out of the way.

- One sampling thread at background priority, and the helper shell is reniced to 19.
- One shell round trip per tick, using shell builtins only. No `cat`, `grep` or `dumpsys` per tick.
- Home never reads the process list. Processes and threads are read only while that page is open.
- The front app comes from `/dev/cpuset/top-app/cgroup.procs` plus `oom_score_adj`. No
  `dumpsys activity`.
- FPS uses the SurfaceFlinger frame counter. Detail mode reads per-frame times of the app layer,
  and Auto falls back to that when the counter does not move. FPS is only read while the floating
  panel is visible or while recording, at a 1 s interval. The last good value is kept for four
  samples, and a missing reading right after a good one is treated as a hiccup, so the number does
  not flash to 0.
- Engine status (FAS-RS mode, Uperf) is read every five ticks, and only while Home is open.
- Sampling pauses when the screen is off, and when the user hides the panels, nothing is read.
- The UI is one layer: no blur, no looping animation, bars animate in the draw phase, and tiles are
  skipped when their value did not change.

## Data access

See the Requirements table above. GPU speed is always shown. GPU load needs a load file, which is
discovered once per phone. Without one, the load is estimated from where the speed sits between
min and max and is marked with `~`. Unknown values are left out or shown as `N/A`, never as `--`
and never as a fake 0.

## Layout

    app/src/main/java/com/smollming/monitor/
      core/     Prefs, UiState, AppState, locale and helpers
      access/   ShellSession (persistent shell), Access (Basic / Shizuku / Root)
      data/     Sampler, Monitor, RecordStore, MemReader, DeviceInfo
      overlay/  OverlayManager, PanelView (all six styles), OverlayText, MonitorService
      ui/       Compose screens and components
    app/src/main/assets/sh/   shell snippets (base, fg, engine, caps, procs, gpu, ...)
    app/src/main/res/values(-in)/strings.xml   English and Indonesian text

GPU discovery lives in `assets/sh/gpu.sh` and runs once. The first pass takes any devfreq node
whose name mentions gpu, mali, kgsl, g3d, bifrost, valhall, sgpu, powervr, adreno, xclipse or mfg.
The second pass is for phones where the node is only a number, like `24000000.xyz`: the first
devfreq node that is not memory, bus, camera, storage or NPU and tops out at 250 to 1900 MHz. Load
files are searched in the node itself and in the kgsl, mali, ged and platform folders. You can test
this without a phone using fake sysfs trees:

```
bash tools/test_gpu.sh
```

## FPS accuracy (method and limits)

Two sources, both from SurfaceFlinger, both read by the Rust daemon (`smollmingd`):

- **System frame counter** (`service call SurfaceFlinger 1013`): the headline FPS when it exists. **It does not exist on every Android: on Android 14 the call often fails** (`Parcel(Error: ... No such file or directory)`). The daemon tries it, and after 3 failures in a row stops calling it for the rest of its life (no failed process is spawned every second).
- **Layer frame times** (`dumpsys SurfaceFlinger --latency <layer>`): real present timestamps of the app layer. These give frame time, average, 1% low, 0.1% low and jank, and they become the headline FPS when the counter is not available.

What each mode does:

| mode | counter works | counter missing (Android 14) |
|---|---|---|
| auto | headline from the counter, frame stats from the layer | headline and frame stats from the layer |
| light | counter only, nothing else is read | **falls back to the layer read** (same cost as detail), marked `light-fallback`; it never silently shows nothing |
| detail | layer only | layer only |

Rules that keep the number honest:

- Low = 1000 / mean frame time of the slowest 1% (0.1%) of frames in the last 60 s. Fewer than 100 frames (1000 for 0.1%) means the value is **not shown**, never a guess.
- **No stale number.** A failed reading may repeat the previous value for one poll (about 1 s); after that it is dropped. When no new frame arrives the daemon reports *idle* at once and the app shows no FPS (a recording stores that moment as 0 FPS, because it is a real zero). The number comes back at the first poll that has frames again.
- Changing the app in front clears all numbers of the old app. A layer that disappeared, was recreated (even with a restarted clock) or stopped drawing while another window of the same app draws is looked up again, at most once every 5 polls.
- With several windows of one app the layer that is really drawing wins (`SurfaceView(BLAST)` first, then `SurfaceView`, then `BLAST`).
- The latency dump holds 127 frames. If a poll is too slow for the frame rate and frames were lost, the daemon restarts the run instead of showing one fake long frame, and reports `MISSED`.
- Without root or Shizuku the data is not readable: FPS is N/A and the app says so.
- The daemon runs at nice 10, exits after 90 s without commands, and does nothing while the screen is off.

Check it on your phone: `tools/fps_accuracy.sh <package> [seconds]` measures auto and detail one after the other. The reference is the system counter if there is one; otherwise it counts the layer's present timestamps itself (then it checks the daemon's math and layer handling, not an independent sensor, and says so). Exit code 0 = within 1.5 FPS, 1 = mismatch, 2 = usage, 3 = nothing to compare with. Overlay cost: `tools/overlay_cost.sh off` and `tools/overlay_cost.sh on`.
