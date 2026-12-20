# Instructions for AI coding agents (opencode, etc.)

Project: **Smollming**, Android (Kotlin + Jetpack Compose) read-only phone monitor.

## Hard rules
- READ-ONLY app. Never write to /proc, /sys, settings, governors, zram or vm values. The only allowed
  "write" is renicing our own helper shell.
- LIGHT on resources. A game runs at the same time (plus other root modules). Do not add anything that
  runs often or forks processes:
  - no new per-tick `cat`/`grep`/`dumpsys`; use shell builtins (`read`, `case`) in `assets/sh/*.sh`
  - no `dumpsys activity` / `dumpsys window` (they take system locks)
  - Home must not read the process list; only ProcessScreen does
  - keep UI cheap: no blur; animate in the draw/layout phase (graphicsLayer / Canvas / `layout`), never by recomposing every frame
  - keep the sampler on its single background-priority thread (`data/Monitor.kt`)
  - animation rules (replaces the old "no looping animation" rule, by the owner's 2026-12 rebuild brief):
    - animations are allowed everywhere (open/splash, transitions, tap, buttons, overlay panel, loading, notices)
    - they MUST run on our own frame clock (`ui/Motion.kt`: `withFrameNanos`; overlay: `Choreographer`) with durations and
      easing from Rust (`smollming-core::motion` through `core/Native.kt`). Never `animate*AsState`, `AnimatedVisibility`,
      `AnimatedContent`, `Crossfade`, `ValueAnimator` or the Material ripple: they obey Android's animator scale and
      jump to the end when it is 0
    - a looping animation (e.g. `LoadingDots`) is allowed only while it is on screen and must stop when the view leaves
      composition; the overlay panel only animates for `Tok.PANEL_MS` after show or tap, then posts nothing
    - no draw-loop allocations, no blur, target 60 fps, no new libraries
- UI text short and plain. Every string goes in BOTH `res/values/strings.xml` and `res/values-in/strings.xml`.
- No tagline text on the banner. Minimal look: one accent colour, thin rows, tiles.

## Build
JDK 17, Gradle 8.10+: `gradle assembleRelease --stacktrace` (release = fast UI; keep it non-debuggable). CI: `.github/workflows/build.yml`.

## If the build fails
This project was written without being compiled in a sandbox. Read the first error, fix it at the source
with the smallest change, rebuild, repeat. Do not redesign or remove features.
If the repo already contains earlier compile fixes, KEEP them (compare with `git log` and `git diff`
before overwriting a file).

## How it works
- `access/Shell.kt`: one persistent shell (`sh`, `su`, or Shizuku via reflection). `exec(script)` returns output.
- `data/Sampler.kt`: one `sample()` = one shell call (builtins only) plus optional FPS call.
  Front app = pids in `/dev/cpuset/top-app/cgroup.procs` with oom_score_adj 0 (`assets/sh/fg.sh`).
  FPS = SurfaceFlinger frame counter (`service call SurfaceFlinger 1013`), per-layer latency as fallback or in Detail mode.
  Engine status (FAS-RS mode file, Uperf module) from `assets/sh/engine.sh`, read-only.
  GPU nodes are discovered once (`assets/sh/gpu.sh`, two passes, see README); load is optional: without a load file it is estimated from the speed range and marked `~` (`Snapshot.gpuEstimated`). Test discovery with `bash tools/test_gpu.sh` (fake sysfs trees).
  No placeholders: unknown values are omitted or shown as `N/A`; never show `--` or a fake `0`. FPS keeps the last good value for `FPS_HOLD` samples; `Monitor` never records a made-up zero.
- `rust/smollming-core`: ALL sampling math: FPS from frame times, 1% / 0.1% low, ring buffer, record statistics, theme schema, motion tokens. Do not move logic into Kotlin.
- `rust/smollmingd`: read-only daemon, one worker thread + a stdin helper, watchdog (exits after 90 s idle), `FPS` command (SurfaceFlinger counter / layer latency). `rust/smollming-jni`: thin bridge, no logic.
- Themes: `app/src/main/assets/themes/<id>/theme.conf` (+ images, voice, `CREDITS.txt`). The engine never names a character. CI checks every theme folder; credits must show in Settings > About.
- `data/Monitor.kt`: shared loop. Owners call `Monitor.need(owner, Needs(...))`. Pauses when screen is off.
- `overlay/`: foreground service + plain views. `OverlayManager` = main panel (FPS pill / info + Record button / recording pill; tap switches, hold hides) and a separate thread panel. The main panel is ONE self-drawing `PanelView` (Canvas, no child views) with six styles (`Prefs.ovStyle`: list, bar, grid, ring, spark, mini); every style has one function that both measures and draws (null canvas = measure only). The Floating tab embeds the same `PanelView`, so the preview is exactly what the overlay shows. Rows come from `panelRows()` in `OverlayText.kt`; a row without real data is left out (never a placeholder). Hidden by the user => `MonitorService.applyNeeds()` stops all reading. Panels also hide while the app window is open (`core/AppState.kt`). Windows use a fixed pixel size computed by `PanelView.desiredW/H` (and `textWidth` for the thread panel) through `fit` and are clamped into the real screen size (`clampLp`); positions are stored per orientation; `reattach()` runs on screen on / user present; `onRotate()` on configuration change; `MonitorService.ensure()` runs from `MainActivity.onStart()`. Self-healing: `Monitor` polls `PowerManager.isInteractive` when it thinks the screen is off; the service has a 30 s watchdog (`ensureAttached` + `applyNeeds`); `startForeground` failures stop the service quietly.
- `ui/`: tiles (`Components.kt`), Home + detail pages, Floating, FPS, Settings, onboarding.
