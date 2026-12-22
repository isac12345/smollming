# HOW THIS PACKAGE WORKS

This package contains the source of **Smollming v1.1.0 (versionCode 5)**, a **read-only** Android
phone monitor app (it does not change any system setting or tweak).

```
Smollming/
├── app/                    full source (Kotlin + Jetpack Compose)
├── tools/test_gpu.sh       GPU detection test using a fake /sys tree (no phone needed)
├── .github/workflows/      GitHub Actions automatic build
├── PROMPT_BUILD.md         ready-to-paste prompt for opencode / build agents
├── CHANGELOG.md            what changed since v1.0.3
├── AGENTS.md               rules for AI agents (read automatically by opencode)
└── README.md               app description
```

## Build (one-time setup)

1. Create a new GitHub repo, upload the contents of `Smollming/` (the `.github/` folder must be included).
2. Open the **Actions** tab; the **Build APK** workflow runs automatically on push. Or press **Run workflow**.
3. Once green, download the **Smollming-apk** artifact (it contains `Smollming.apk`).
4. If red: open `PROMPT_BUILD.md`, paste it into opencode, then paste the error log from Actions.

## Rules (REQUIRED)

1. **Do not add new libraries.** Stay with the Kotlin + Compose + AndroidX already present.
2. **Build on GitHub Actions**, not on the phone.
3. **Bump `versionCode` for every release** (`app/build.gradle.kts`), otherwise the phone refuses the update.
4. **Do not change the signing key** (still the debug key), so updates from older versions keep working.
5. **The APK must stay small (< ~8 MB)** and light: the app runs while playing games.
6. **Read-only only.** Must not write system settings or send data out.
7. All UI text lives in TWO files: `res/values/strings.xml` and `res/values-in/strings.xml`.

## Most frequently changed files

| File | Contents |
|---|---|
| `overlay/PanelView.kt` | draws the floating panel, 6 styles (list, bar, grid, ring, spark, mini) |
| `overlay/OverlayManager.kt` | overlay windows, drag, tap, hide/show |
| `overlay/OverlayText.kt` | panel row contents (`panelRows`), thread text |
| `ui/FloatingScreen.kt` | Floating tab + preview + style picker |
| `ui/RecordsScreen.kt` | FPS tab (card list + detail) |
| `ui/Widgets.kt` | Segmented, StatTile, FpsRing, MiniLine, ScrubChart |
| `data/Sampler.kt` | CPU/GPU/FPS/battery readings |
| `assets/sh/gpu.sh`, `assets/sh/base.sh` | GPU detection and reading |
| `core/Prefs.kt` | all saved settings |
