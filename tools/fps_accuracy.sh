#!/system/bin/sh
# FPS accuracy check, run on the phone (adb shell, root or Shizuku) while a game or video is on screen.
# Usage: fps_accuracy.sh <package> [seconds]
#
# Reference:
#   - the system frame counter (`service call SurfaceFlinger 1013`) when this Android has it;
#   - otherwise (Android 14 often has none) the present timestamps of the app layer from
#     `dumpsys SurfaceFlinger --latency`, counted by this script itself. That is the same data source
#     the daemon reads in detail mode, so the check then shows the daemon's math and layer handling, not an
#     independent sensor. The output says which reference was used.
#
# The two daemon modes are measured one after the other (they share one frame tracker, so they must not
# be interleaved), each against its own reference window, half of <seconds> each.
#
# Exit codes: 0 pass (daemon within 1.5 FPS of the reference), 1 mismatch,
#             2 usage or daemon binary not found, 3 no reference available (nothing to compare with).
PKG="$1"; SECS="${2:-20}"
TOL=1.5
[ -z "$PKG" ] && { echo "usage: $0 <package> [seconds]"; exit 2; }
case "$SECS" in ''|*[!0-9]*) echo "seconds must be a whole number"; exit 2;; esac
[ "$SECS" -lt 8 ] && { echo "use at least 8 seconds"; exit 2; }
case "$PKG" in *[!A-Za-z0-9._]*) echo "bad package name"; exit 2;; esac

D="${SMOLLMINGD:-/data/app/*/com.smollming.monitor*/lib/arm64/libsmollmingd.so}"
BIN=$(ls $D 2>/dev/null | head -1)
[ -z "$BIN" ] && { echo "libsmollmingd.so not found; set SMOLLMINGD=/path/to/it"; exit 2; }
TMP="${TMPDIR:-/data/local/tmp}"; [ -d "$TMP" ] || TMP=/tmp
OUT="$TMP/smollming_fps_$$.txt"; FR="$TMP/smollming_frames_$$.txt"
trap 'rm -f "$OUT" "$FR"' EXIT
HALF=$((SECS / 2))

# Prints the counter value, or fails when the call errors or its reply cannot be read.
counter() {
  r=$(service call SurfaceFlinger 1013 2>&1)
  case "$r" in ''|*Error*|*rror:*) return 1;; esac
  st=$(echo "$r" | sed -n 's/.*Parcel(\([0-9a-fA-F]*\) \([0-9a-fA-F]*\).*/\1/p')
  hex=$(echo "$r" | sed -n 's/.*Parcel(\([0-9a-fA-F]*\) \([0-9a-fA-F]*\).*/\2/p')
  [ -z "$hex" ] && return 1
  case "$st" in *[!0]*) return 1;; esac
  echo $((0x$hex))
}

# The layer the daemon would pick: SurfaceView(BLAST) > SurfaceView > BLAST > anything, helper layers excluded.
pick_layer() {
  l=$(dumpsys SurfaceFlinger --list 2>/dev/null | grep -F "$PKG" | grep -v -e '^Background for' -e '^Bounds for' -e '^Dim ' -e 'Splash Screen')
  for pat in '^SurfaceView.*BLAST' '^SurfaceView' 'BLAST' '.'; do
    x=$(echo "$l" | grep -e "$pat" | head -1)
    [ -n "$x" ] && { echo "$x"; return; }
  done
}

HAVE_COUNTER=1; C=$(counter); [ -z "$C" ] && HAVE_COUNTER=0
LAYER=$(pick_layer)
if [ "$HAVE_COUNTER" = 0 ]; then
  echo "system counter unavailable on this phone (service call SurfaceFlinger 1013 gives an error)"
  if [ -z "$LAYER" ]; then
    echo "no layer found for $PKG either: nothing to compare against. Is the app in front?"
    exit 3
  fi
  echo "reference = present timestamps of layer: $LAYER"
fi

RC=0
# phase <mode>: feeds the daemon one FPS request per second for HALF seconds and compares with the reference.
phase() {
  mode="$1"; : > "$FR"
  C0=$(counter); T0=$(date +%s)
  (
    i=0
    while [ "$i" -lt "$HALF" ]; do
      echo "FPS $mode $PKG"
      if [ "$HAVE_COUNTER" = 0 ]; then
        dumpsys SurfaceFlinger --latency "$LAYER" 2>/dev/null | awk 'NR>1 && $2>0 && $2<9223372036854775807 {print $2}' >> "$FR"
      fi
      sleep 1; i=$((i+1))
    done
    echo QUIT
  ) | "$BIN" > "$OUT"
  T1=$(date +%s); C1=$(counter)
  REF=""; REFNAME=""
  if [ "$HAVE_COUNTER" = 1 ] && [ -n "$C1" ] && [ -n "$C0" ]; then
    REF=$(awk -v d=$((C1 - C0)) -v t=$((T1 - T0)) 'BEGIN{ if (t>0) printf "%.2f", d/t }')
    REFNAME="system counter, $((C1 - C0)) frames in $((T1 - T0)) s"
  elif [ -s "$FR" ]; then
    REF=$(sort -n -u "$FR" | awk 'NR==1{a=$1} {b=$1; n++} END{ if (n>1 && b>a) printf "%.2f", (n-1)*1e9/(b-a) }')
    REFNAME="layer present timestamps"
  fi
  if [ -z "$REF" ]; then echo "$mode: no reference could be measured (no frames drawn?)"; RC=3; return; fi
  # Skip the first 3 answers (warm-up: the counter needs two readings, the frame window needs a second).
  set -- $(awk '/^SRC /{src=$2} /^@@FPS/{n++} /^FPS /{ if (n>3) { s+=$2; c++ } } /^IDLE/{idle++} END{ printf "%.2f %d %s %d", (c ? s/c : -1), c+0, (src ? src : "none"), idle+0 }' "$OUT")
  val="$1"; cnt="$2"; src="$3"; idle="$4"
  echo "$mode: reference $REF FPS ($REFNAME)"
  if [ "$cnt" = 0 ]; then
    echo "$mode: no FPS reported by the daemon (source $src, idle polls $idle)"; RC=1; return
  fi
  diff=$(awk -v a="$val" -v b="$REF" 'BEGIN{ d=a-b; if (d<0) d=-d; printf "%.2f", d }')
  ok=$(awk -v d="$diff" -v t="$TOL" 'BEGIN{ print (d<=t) ? "PASS" : "FAIL" }')
  echo "$mode: daemon $val FPS from $cnt samples, source $src, differs by $diff -> $ok"
  [ "$ok" = PASS ] || RC=1
  grep -E "^(AVG|FT|L1|L01|HZ|JANK|MISSED|NOTE) " "$OUT" | tail -8 | sed "s/^/  [$mode] /"
}

phase auto
phase detail
exit $RC
