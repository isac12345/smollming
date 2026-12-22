# Changelog

## 1.1.0 (versionCode 5)

First release. The "Overhaul" section lists all changes that came in through PR #1; the sections
after it are the original 1.1.0 notes, some of which have been superseded by the overhaul.

### Overhaul (PR #1)

**Engine and UI**
- Sampling and statistics engine rewritten in Rust (`smollming-core`, read-only `smollmingd` daemon); Kotlin is now only UI and service.
- Suoming theme with credits in Settings > About; animations use their own clock so they keep running when animator scale is 0.
- Real FPS from SurfaceFlinger: frame time, average, 1% low, 0.1% low; stale values are not shown, and the system counter stops being tried after 3 failures.

**Features**
- Japanese sound effects with a toggle and Standard / Mix choices; random sound on the logo removed.
- Temperature sensors page, battery details, phone specs; net and refresh rate rows in the panel.
- Panel row order and selection, accent color, temperature panel and busiest-apps panel.
- Recordings store 1% / 0.1% low, thread statistics, and temperature / GPU warnings.

**Fixes**
- Panels no longer overlap in portrait or landscape; panels that have not been dragged are arranged by their actual size.
- Rotation: positions are recalculated for the new orientation, and saved positions are stored separately per orientation.
- Drag, hold to hide, and the Show button in the notification retested on the phone.
- Root recording tested on the phone (root permission must be granted in KernelSU first).
- Stuck switches, 48 dp touch targets, bitmap cache usage, implausible battery cycle counts (> 5000) shown as N/A.

**Tools and build**
- `tools/retest.sh`: one-command root retest on the phone (`notif` mode for the notification button only).
- `tools/fps_accuracy.sh` and `tools/overlay_cost.sh`.
- CI: fmt, clippy, test, JNI check, APK content check; `v*` tags create a release automatically.

**Not covered**
- Shizuku and other phones not tested. Tap sound judgement is subjective.

### Floating tab
- 6 panel styles: List, Bar, Card, Ring, Graph, Mini (`Prefs.ovStyle`). FPS pill and recording pill follow the style.
- Panel drawn by one `PanelView` (Canvas), no child views and no layout pass: lighter than TextView.
- Floating tab has a preview over a "game screen" with real phone values, FPS/Info/Record selector, and a thumbnail of each style.
- Bars wider than the screen scale down automatically instead of being clipped.

### FPS tab
- Summary (count, average, highest), per-game filter, per-recording cards (FPS ring, stable badge, mini line).
- Detail: big ring, touchable area chart to read values, 1% / 5% low, stutters, slowest moments.
- Stable percent = percentage of samples above 90% of the average (computed in the app).

### GPU for all chipsets
- Two-pass `gpu.sh`: clear names (gpu, mali, kgsl, g3d, sgpu, powervr, adreno, xclipse, mfg), then fallback for nodes
  whose names are only numbers (e.g. `24000000.xyz`), with an exclusion list (ddr, bus, camera, storage, npu, bw).
- Load files looked up in devfreq, kgsl, mali, ged (MediaTek), platform folders. Number parsing tolerant: "35 %", "1 0 800000".
- Without a load file, load is estimated from the speed position between min and max, marked `~`.
- GPU speed is held for 3 ticks when the GPU sleeps briefly.

### "FPS 0", "--", ".." bugs
- FPS values of 0 or empty right after a good value are treated as a blip; the good value is held for 4 samples.
- Recordings never write fake zeros: they use the last valid FPS and wait for the first FPS.
- No more `--`: rows without data are omitted in the panel, shown as `N/A` on other screens.
- Chip temperature and power no longer flash empty when a single reading fails.
- FPS sanity limit (max 480) and NaN guard.

### Other
- `tools/test_gpu.sh`: GPU detection test using a fake /sys tree.
- Old APKs removed from the package (new builds come from GitHub Actions).
