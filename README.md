# Smollming

Read-only phone monitor for Android games: FPS, CPU, GPU, memory, temperature and battery, with
floating panels on top of other apps. It never changes any system setting or tweak, and it never
shows a made-up number: a value it cannot read is left out or shown as `N/A`.

## Features

- **Real FPS** from SurfaceFlinger, with frame time, average, 1% and 0.1% low (needs root or Shizuku).
- **Floating panels**: a main panel in six styles, plus optional busy-threads, temperature and
  busiest-apps panels.
- **Recordings** with charts, 1% / 0.1% / 5% low, stutters, warnings and CSV export.
- **Phone detail**: processes and threads, every temperature sensor, battery, phone specs.
- **Suoming theme** (fan theme, credits in Settings > About) with Japanese voice lines as
  tap sounds.
- Sampling engine in Rust (`smollming-core`, `smollmingd`); Kotlin is only UI and service.

Download the APK from [Releases](https://github.com/isac12345/smollming/releases). Android 8.0 or
newer, **arm64-v8a only**.

## Install

1. Download `Smollming.apk` from the latest release and open it (allow installs from that source).
   With root: copy it to `/data/local/tmp/` and run `pm install -r /data/local/tmp/Smollming.apk`.
2. Open Smollming and pick **Settings > Data access**: Root or Shizuku.
   - **Root (KernelSU):** allow Smollming in the KernelSU manager, then press "Check root".
     This is the path tested on a phone.
   - **Shizuku:** install and start Shizuku, then press "Allow". Not tested on the test phone.
3. Allow **display over other apps** (floating panels) and **notifications** (the Tab Floating
   page asks for both).

Every CI build is signed with the same public debug key, so a newer build installs over an older
one. If Android refuses because of a different signature, uninstall first (this deletes saved
recordings). The key is public, so only install APKs from this repository.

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

## How to use each tab

- **Home**: last opened app with FPS and game booster status, and tiles for Memory, CPU, GPU and
  Battery (tap a tile for detail). Below them: Processes & threads, Temperature, and Phone specs.
- **Floating**: preview, panel style, which panels are on, fields and their order, accent colour,
  opacity, text size and recording length.
  - Tap the panel to switch between the FPS pill and the info view; the info view has the Record
    button. Tap the red pill to stop recording.
  - Drag to move. Positions are remembered per orientation; panels you never moved arrange
    themselves so they do not overlap.
  - Hold to hide all panels. "Show" in the notification brings them back.
  - Panels hide while Smollming is open, except on this tab. They stay inside the screen and are
    re-added when the screen turns on or unlocks. Settings > "Keep running" asks Android not to
    close the app in the background.
- **FPS**: one card per recording and a filter per app. The detail view has a chart you can touch,
  1% / 0.1% / 5% low, stutters, slowest moments, warnings (temperature 80 °C or more, GPU 95% or
  more), thread statistics, CSV export and delete. 0.1% low needs at least 1000 frames.
- **Settings**: data access, permissions, the "This phone" check, language (English, Indonesian),
  theme, wallpaper, update speed (1/2/3 s), FPS method (Auto / Light / Detail), battery power
  calibration (display only), start on boot, and About (character, sound effects on/off, Standard
  or Mixed voice lines, credits).

## Build (GitHub Actions)

Builds are made by [`.github/workflows/build.yml`](.github/workflows/build.yml), not on the phone.
It runs on pushes to `main` and `rombak/**`, on pull requests, on `v*` tags, and by hand
(Actions > Build APK > Run workflow).

Steps: `cargo fmt --check`, `clippy -D warnings`, `cargo test`, JNI and GPU script checks, the
Rust release build for arm64, `gradle assembleRelease`, and a check of the APK contents. The APK
is uploaded as the `Smollming-apk` artifact:

```
gh run download <run-id> -n Smollming-apk
```

**New release:** raise `versionName` and `versionCode` in `app/build.gradle.kts`, add a
`## <versionName>` section to `CHANGELOG.md`, commit, then push the tag:

```
git tag v<versionName> && git push origin v<versionName>
```

The workflow stops if the tag does not match `versionName`, and otherwise publishes the release
with the APK and that changelog section.

A local build needs JDK 17, Gradle 8.10+ (no wrapper jar in the repo), the Android NDK and Rust:
`gradle assembleRelease` alone does not build the two native libraries (see the workflow).

## Test status

Version 1.1.0 was checked on one phone (itel, Android 14, KernelSU root, animator scale 0,
540x1200) with `tools/retest.sh`: panel layout in portrait and landscape, rotation, recording,
drag, hold to hide, notification "Show", temperature warning (with a test record, not real heat),
CSV export, processes and threads, and no crash or ANR in logcat.

```
su -c "sh retest.sh"          # full run, about 4 minutes
su -c "sh retest.sh notif"    # only hold-to-hide and the notification button
```

Not covered: Shizuku, other phones and screen sizes. Whether the tap sounds are pleasant and loud
enough is a matter of taste that a script cannot judge.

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

    rust/smollming-core   parsing, statistics, FPS, easing, theme loading (unit tested)
    rust/smollmingd       read-only, single-thread sampling daemon
    rust/smollming-jni    hand-written JNI bridge
    tools/                checks and on-phone test scripts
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
