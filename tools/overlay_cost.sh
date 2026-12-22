#!/system/bin/sh
# Overlay cost: run once with the overlay OFF and once ON (same game scene, same duration) and compare.
# Usage: overlay_cost.sh <label> [seconds]   (needs adb shell / Shizuku / root)
LABEL="${1:-run}"; SECS="${2:-60}"; PKG=com.smollming.monitor
PID=$(pidof $PKG); [ -z "$PID" ] && { echo "Smollming is not running"; exit 2; }
ticks() { awk '{print $14+$15}' /proc/$1/stat 2>/dev/null; }
DPID=$(pidof libsmollmingd.so 2>/dev/null || pidof smollmingd)
T0=$(ticks $PID); D0=$([ -n "$DPID" ] && ticks $DPID || echo 0); B0=$(dumpsys battery | awk '/level/{print $2}')
sleep "$SECS"
T1=$(ticks $PID); D1=$([ -n "$DPID" ] && ticks $DPID || echo 0); B1=$(dumpsys battery | awk '/level/{print $2}')
HZ=$(getconf CLK_TCK 2>/dev/null || echo 100)
echo "[$LABEL] app CPU   : $(( (T1 - T0) * 100 / (HZ * SECS) )).x % of one core (ticks=$((T1 - T0)))"
echo "[$LABEL] daemon CPU: $(( (D1 - D0) * 100 / (HZ * SECS) )).x % of one core (ticks=$((D1 - D0)))"
echo "[$LABEL] app RAM   : $(grep -E 'VmRSS' /proc/$PID/status)"
echo "[$LABEL] battery   : $B0% -> $B1% in ${SECS}s (too coarse alone: repeat 10+ min or use batterystats)"
