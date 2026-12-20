#!/system/bin/sh
# FPS accuracy check, run on the phone (adb shell, Shizuku or root) while a game or video is on screen.
# Usage: fps_accuracy.sh <package> [seconds]
# It prints three numbers for the same window:
#   A  Smollming daemon, auto mode  (SurfaceFlinger counter, headline FPS)
#   B  Smollming daemon, detail mode (frames of the app layer)
#   C  system reference: frames counted by the counter (service call SurfaceFlinger 1013) over the whole window
# Pass = A, B and C agree within 1 FPS on a steady 30/60 fps source.
PKG="$1"; SECS="${2:-20}"; D="${SMOLLMINGD:-/data/app/*/com.smollming.monitor*/lib/arm64/libsmollmingd.so}"
[ -z "$PKG" ] && { echo "usage: $0 <package> [seconds]"; exit 2; }
BIN=$(ls $D 2>/dev/null | head -1); [ -z "$BIN" ] && { echo "libsmollmingd.so not found; set SMOLLMINGD"; exit 2; }
cnt() { service call SurfaceFlinger 1013 | sed -n 's/.*Parcel(\([0-9a-f]*\) \([0-9a-f]*\).*/\2/p'; }
T0=$(date +%s); C0=$((0x$(cnt)))
( i=0; while [ $i -lt "$SECS" ]; do echo "FPS auto $PKG"; echo "FPS detail $PKG"; sleep 1; i=$((i+1)); done; echo QUIT ) | "$BIN" > /tmp/smollming_fps.txt
T1=$(date +%s); C1=$((0x$(cnt)))
echo "C system counter : $(( (C1 - C0) / (T1 - T0) )) FPS over $((T1 - T0)) s"
echo "A auto (last 5)  :"; awk '/^SRC counter/{c=1} /^FPS /{if(c)print $2; c=0}' /tmp/smollming_fps.txt | tail -5 | tr '\n' ' '; echo
echo "B detail (last 5):"; awk '/^SRC latency/{l=1} /^FPS /{if(l)print $2; l=0}' /tmp/smollming_fps.txt | tail -5 | tr '\n' ' '; echo
echo "frame stats (last detail sample):"; grep -E "^(AVG|FT|L1|L01|HZ|JANK|MISSED) " /tmp/smollming_fps.txt | tail -7
