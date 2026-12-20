# Shizuku is reached by reflection (Shell.kt). Keep it and the entry points.
-keep class dev.rikka.shizuku.** { *; }
-dontwarn dev.rikka.shizuku.**

-keep class com.smollming.monitor.App { *; }
-keep class com.smollming.monitor.MainActivity { *; }
-keep class com.smollming.monitor.overlay.MonitorService { *; }
-keep class com.smollming.monitor.access.** { *; }
-keep class com.smollming.monitor.data.** { *; }

# JNI bridge (Rust): keep the class and its native method names.
-keep class com.smollming.monitor.core.Native { *; }
