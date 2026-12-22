# Smollming rebuild brief

Status: preparation. Repo is in sync with `origin/main` (`c06a784`).
Theme assets are in `app/src/main/assets/themes/suoming/`.
Coding is done by Claude. Builds must use GitHub Actions, not the phone/Arch.

## Goals

Full UI and engine rebuild of Smollming into a PC-style Android monitor:

- Real-time FPS, frametime, average, 1% low, 0.1% low, graphs, refresh rate.
- Foreground app, CPU/GPU/RAM/battery/temperature.
- Read-only floating overlay, recording.
- Lightweight, responsive, accurate, fast, stable.
- No fake numbers or placeholders. Unavailable data = hide it
  or show `N/A`.

## Architecture

Rust-dominant, thin Kotlin for Android glue.

- `rust/smollming-core`: data models, sampling, FPS math, statistics, ring
  buffer, themes, motion tokens.
- `rust/smollmingd`: single background-priority thread read-only daemon.
  Supports root, Shizuku, and basic mode. Watchdog, screen off, transparent shell
  fallback.
- Thin Kotlin: MainActivity, Compose shell, OverlayService, permissions, file
  picker, voice player.
- Sampling and statistics logic must not move to Kotlin.

## Suoming theme

Assets: `app/src/main/assets/themes/suoming/`

- `wallpaper.webp` 3840x2160
- `card.webp` 2160x3840
- `splash.webp` 1936x2048
- `header.webp` 1920x1080
- `icon.webp` 256x256
- `voice/self_intro.ogg`, `idle_01.ogg`, `join_team_01.ogg`,
  `favorite_food.ogg`
- `CREDITS.txt`

Kuro Games / Wuthering Waves credit must appear in Settings or About.
Themes must be modular: each repo can have a different character theme without changing
the engine.

## Animations

- Animations everywhere: app open/splash, page transitions, tap/ripple,
  buttons, overlay panel, loading, notifications.
- Use our own animation clock (Choreographer/withFrameNanos or Rust timestamp).
  Animations keep running even when Android animator scale is 0.
- Cheap animations: simple Canvas/GPU, target 60fps, no heavy blur,
  no expensive loops, battery-friendly.
- Responsive to all screen sizes, rotation, dark/light, basic accessibility.

## FPS and accuracy

- Primary source: SurfaceFlinger frame counter.
- Per-app layer latency if available; fallback must be honest.
- Frametime and low percentiles computed from real samples.
- Accuracy test against the system counter; record the method and its limits.

## Build and verification

- Must use GitHub Actions. Do not build locally on the phone/Arch.
- CI: `cargo fmt --check`, `cargo clippy -- -D warnings`, `cargo test`,
  `cargo build --release`, `gradle assembleRelease`.
- Do not add dependencies without a strong reason.
- Keep the fallback without root/Shizuku.

## Definition of done

- CI green.
- APK installed and running.
- Animations still run at animator scale 0.
- FPS accurate compared to the system counter.
- Overlay adds no load: measure CPU/RAM/battery before and after.
- No old feature is silently lost.

## Notes

`AGENTS.md` in the old repo still forbids looping animation. That rule must
be adjusted for the new animation requirements.
