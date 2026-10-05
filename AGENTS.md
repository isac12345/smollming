# Instructions for AI coding agents (opencode, etc.)

Project: **Smollming**, an Android (Kotlin + Jetpack Compose) read-only phone monitor.

## Hard rules
- The app must stay READ-ONLY. Never write to /proc, /sys, settings, or change any tweak/governor/zram/vm value.
- Keep UI text short and plain for non-technical users. Every string goes in BOTH
  `app/src/main/res/values/strings.xml` (English) and `values-in/strings.xml` (Indonesian).
- Keep dependencies minimal (no Room/Hilt). Settings use SharedPreferences (`core/Prefs.kt`).

## Build
JDK 17, Gradle 8.10+: `gradle assembleDebug --stacktrace`.
CI: `.github/workflows/build.yml` (GitHub Actions) uploads `Smollming-debug.apk`.

## First task if the build fails
This project was written without being compiled. If `gradle assembleDebug` reports errors:
1. Read the first error, fix it at the source, rebuild. Repeat until it builds.
2. Prefer small fixes; do not redesign. Typical issues: missing imports, Compose API signature
   differences, nullable smart-cast errors.
3. After it builds, check that each `R.string.*` used in code exists in both strings.xml files.

## How it works
- `access/Shell.kt`: one persistent shell (`sh`, `su`, or Shizuku via reflection) per access mode.
  `exec(script)` returns the output; scripts end with a marker line.
- `data/Sampler.kt`: one `sample()` = one shell call for /proc + /sys data, plus `dumpsys` calls for
  front app / FPS / threads when needed. Deltas (CPU, per-process, per-thread, frames) are kept between calls.
- `data/Monitor.kt`: shared loop. Screens call `Monitor.need(owner, Needs(...))`; the loop runs only while needed.
  Recording is started by the floating capsule (`toggleRecord`) and saved by `RecordStore`.
- `overlay/`: foreground service + plain Android views (draggable), no Compose inside the service.
- `ui/`: Compose screens. Tabs: Home, Floating, FPS, Memory, Settings. Onboarding runs once.

## Things to test on a real phone
- Shizuku: install Shizuku, start it, choose Shizuku in Settings, allow permission.
- Root: choose Root, grant the su prompt.
- Overlay permission, notification permission (Android 13+), FPS recording on a game.
- GPU nodes differ by chip: extend `assets/sh/base.sh` when GPU shows "Not available".
