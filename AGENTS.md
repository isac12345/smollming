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
  - keep UI cheap: no blur, no looping animation, animate in the draw phase (graphicsLayer / Canvas)
  - keep the sampler on its single background-priority thread (`data/Monitor.kt`)
  - no infinite or per-frame animations, no new libraries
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
  GPU nodes are discovered once (`assets/sh/gpu.sh`); load is optional, speed is shown alone when missing.
- `data/Monitor.kt`: shared loop. Owners call `Monitor.need(owner, Needs(...))`. Pauses when screen is off.
- `overlay/`: foreground service + plain views. `OverlayManager` = main panel (FPS pill / info + Record button / recording pill; tap switches, hold hides) and a separate thread panel. Hidden by the user => `MonitorService.applyNeeds()` stops all reading. Panels also hide while the app window is open (`core/AppState.kt`). Windows use a fixed pixel width computed from the text (`textWidth` + `fit`, no View.measure) and are clamped into the real screen size (`clampLp`); positions are stored per orientation; `reattach()` runs on screen on / user present; `onRotate()` on configuration change; `MonitorService.ensure()` runs from `MainActivity.onStart()`. Self-healing: `Monitor` polls `PowerManager.isInteractive` when it thinks the screen is off; the service has a 30 s watchdog (`ensureAttached` + `applyNeeds`); `startForeground` failures stop the service quietly.
- `ui/`: tiles (`Components.kt`), Home + detail pages, Floating, FPS, Settings, onboarding.
