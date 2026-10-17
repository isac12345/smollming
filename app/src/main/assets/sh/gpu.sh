echo @@GPUDISC
# Names that are certainly NOT the GPU (memory, buses, cameras, storage, NPU, ...).
bad() {
  case "$1" in
    *[Cc][Pp][Uu]*|*[Dd][Dd][Rr]*|*[Dd][Rr][Aa][Mm]*|*[Dd][Mm][Cc]*|*[Bb][Uu][Ss]*|*[Mm][Ii][Ff]*|*[Ii][Nn][Tt]*|*[Cc][Aa][Mm]*|*[Nn][Pp][Uu]*|*[Aa][Pp][Uu]*|*[Vv][Pp][Uu]*|*[Dd][Ss][Uu]*|*[Ll][Ll][Cc][Cc]*|*[Cc][Cc][Ii]*|*[Mm][Ee][Mm][Ll][Aa][Tt]*|*[Bb][Ww]*|*[Mm][Mm][Cc]*|*[Uu][Ff][Ss]*|*[Ss][Dd][Hh][Cc][Ii]*|*[Dd][Pp][Uu]*|*[Ii][Ss][Pp]*|*[Mm][Ff][Cc]*|*[Vv][Ee][Nn][Cc]*|*[Vv][Dd][Ee][Cc]*|*[Nn][Oo][Cc]*|*[Ff][Ss][Yy][Ss]*|*[Dd][Ii][Ss][Pp]*|*[Aa][Uu][Dd]*|*[Mm][Oo][Dd][Ee][Mm]*|*[Dd][Ss][Pp]*) return 0;;
  esac
  return 1
}
# Prints the speed file, the min/max range and every load file of one devfreq node.
emit() {
  d="$1"; lo=""; hi=""
  echo "DF $d/cur_freq"
  if [ -r "$d/available_frequencies" ]; then
    for x in $(cat "$d/available_frequencies" 2>/dev/null); do
      case "$x" in ''|*[!0-9]*) continue;; esac
      if [ -z "$lo" ] || [ "$x" -lt "$lo" ]; then lo=$x; fi
      if [ -z "$hi" ] || [ "$x" -gt "$hi" ]; then hi=$x; fi
    done
  fi
  if [ -z "$lo" ] && [ -r "$d/min_freq" ]; then read lo < "$d/min_freq"; fi
  if [ -z "$hi" ] && [ -r "$d/max_freq" ]; then read hi < "$d/max_freq"; fi
  if [ -n "$lo" ] && [ -n "$hi" ]; then echo "GR $lo $hi"; fi
  for f in "$d"/* "$d"/device/*; do
    case "${f##*/}" in
      *thresh*|*target*|*max*|*min*|*limit*|*policy*|*boost*|*freq*) ;;
      *util*|*busy*|load|loading|*gpuload*|*gpu_load*) [ -f "$f" ] && echo "LN $f";;
    esac
  done
}
found=0
# Pass 1: devfreq nodes that say they are a GPU (mali, kgsl, gpu, g3d, sgpu, powervr, bifrost, valhall, ...).
for d in /sys/class/devfreq/*; do
  [ -d "$d" ] || continue
  n=""; if [ -r "$d/name" ]; then read n < "$d/name"; fi
  b="${d##*/}"
  if bad "$b $n"; then continue; fi
  case "$b $n" in
    *[Gg][Pp][Uu]*|*[Mm][Aa][Ll][Ii]*|*[Kk][Gg][Ss][Ll]*|*[Gg]3[Dd]*|*[Bb]ifrost*|*[Vv]alhall*|*[Pp]ower[Vv][Rr]*|*[Aa]dreno*|*[Xx]clipse*|*[Mm][Ff][Gg]*) emit "$d"; found=1;;
  esac
done
# Pass 2: new phones where the node is only a number (like 24000000.xxx): take the first devfreq node whose
# top speed looks like a GPU (250-1900 MHz) and that is not a known memory/bus/camera node.
if [ "$found" = 0 ]; then
  for d in /sys/class/devfreq/*; do
    [ -r "$d/cur_freq" ] || continue
    n=""; if [ -r "$d/name" ]; then read n < "$d/name"; fi
    b="${d##*/}"
    if bad "$b $n"; then continue; fi
    mx=0
    for x in $(cat "$d/available_frequencies" 2>/dev/null); do
      case "$x" in ''|*[!0-9]*) continue;; esac
      if [ "$x" -gt "$mx" ]; then mx=$x; fi
    done
    if [ "$mx" = 0 ] && [ -r "$d/max_freq" ]; then read mx < "$d/max_freq"; fi
    case "$mx" in ''|*[!0-9]*) continue;; esac
    m=$mx
    if [ "$m" -ge 10000000 ]; then m=$((m/1000000)); elif [ "$m" -ge 10000 ]; then m=$((m/1000)); fi
    if [ "$m" -ge 250 ] && [ "$m" -le 1900 ]; then emit "$d"; found=1; break; fi
  done
fi
# Load files that live outside devfreq (Adreno, Mali, MediaTek, Exynos, Unisoc platform devices).
for d in /sys/class/kgsl/kgsl-3d0 /sys/class/misc/mali0/device /sys/class/misc/mali0 /sys/devices/platform/*[Gg][Pp][Uu]* /sys/devices/platform/*[Mm][Aa][Ll][Ii]* /sys/devices/platform/*[Gg]3[Dd]* /sys/devices/platform/soc/*[Gg][Pp][Uu]* /sys/devices/platform/soc/*[Mm][Aa][Ll][Ii]* /sys/devices/platform/soc/*[Gg]3[Dd]* /sys/kernel/gpu /sys/kernel/ged/hal /sys/module/ged/parameters /proc/mali; do
  [ -d "$d" ] || continue
  for f in "$d"/*; do
    case "${f##*/}" in
      *thresh*|*target*|*max*|*min*|*limit*|*policy*|*boost*|*freq*) ;;
      *util*|*busy*|load|loading|*gpuload*|*gpu_load*|gpu_loading) [ -f "$f" ] && echo "LN $f";;
    esac
  done
done
