# Prompt for opencode (paste everything)

```
You are working on the Android project "Smollming" v1.1.0 (Kotlin + Jetpack Compose) in this repo.
Read AGENTS.md first; all its rules are mandatory.

TASK: make the GitHub Actions build green with the smallest possible change.

Important note: this version's code was NEVER compiled before it was submitted (the author had no
Android SDK). Compile errors are expected. Your workflow:
1. Run `gradle assembleRelease --stacktrace` (or read the log of the failed Actions run).
2. Take the FIRST error, fix it at the source with the smallest change, repeat until green.
3. DO NOT redesign, DO NOT remove features, DO NOT add libraries, DO NOT change Gradle/AGP/Kotlin versions.
4. If the repo already has earlier compile fixes, keep them (compare with `git log`/`git diff`).

Areas most likely to fail (newly written), check these first if the build is red:
- app/src/main/java/com/smollming/monitor/overlay/PanelView.kt   (View + Canvas, no Compose)
- app/src/main/java/com/smollming/monitor/ui/Widgets.kt          (Compose: Segmented, FpsRing, MiniLine, ScrubChart)
- app/src/main/java/com/smollming/monitor/ui/FloatingScreen.kt    (AndroidView + PanelView)
- app/src/main/java/com/smollming/monitor/ui/RecordsScreen.kt
- app/src/main/java/com/smollming/monitor/data/Sampler.kt         (GPU and FPS blocks)
Common causes: missing imports, conflicting variable names (e.g. `size` in DrawScope), smart cast on `var`.

AFTER THE BUILD IS GREEN, check (without changing behavior):
- `bash tools/test_gpu.sh` must all PASS.
- All new strings exist in values/strings.xml AND values-in/strings.xml.
- No `--` text shown to users.
- APK < 8 MB, `isMinifyEnabled` stays false, signature stays the debug key.
- versionCode = 5, versionName = "1.1.0" (do not bump again unless asked).

STANDING RULES:
- App is READ-ONLY: must not write to /proc, /sys, settings, governor, zram.
- Lightweight: no new per-tick work calling `cat`/`grep`/`dumpsys`; no expensive looping animations;
  sampler stays on one background-priority thread.
- No placeholder UI: unavailable value = row omitted or "N/A", not "--" and not a fake 0.
- Do not bump the version to 1.2 / mention other releases.

At the end, write a summary: which files changed and why (one line per file).
```

## If the build fails and you do not want to use AI
Open the red run in the Actions tab, copy the first 30 lines of the error, and paste them into opencode together with the prompt above.
