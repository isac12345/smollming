echo @@GPUDISC
for d in /sys/class/devfreq/*; do
  n=""; read n < "$d/name"
  case "$d $n" in
    *[Gg][Pp][Uu]*|*[Mm][Aa][Ll][Ii]*|*[Kk][Gg][Ss][Ll]*|*[Gg]3[Dd]*|*[Bb]ifrost*|*[Vv]alhall*|*[Ss][Gg][Pp][Uu]*|*[Pp]ower[Vv][Rr]*)
      echo "DF $d/cur_freq"
      for f in "$d"/* "$d"/device/*; do
        case "${f##*/}" in
          *thresh*|*target*|*max*|*min*|*limit*|*policy*|*boost*) ;;
          *util*|*busy*|load|loading|*gpuload*|*gpu_load*) [ -f "$f" ] && echo "LN $f";;
        esac
      done;;
  esac
done
for d in /sys/class/kgsl/kgsl-3d0 /sys/class/misc/mali0/device /sys/devices/platform/*[Gg][Pp][Uu]* /sys/devices/platform/*[Mm][Aa][Ll][Ii]* /sys/devices/platform/*[Gg]3[Dd]* /sys/kernel/gpu /sys/kernel/ged/hal /proc/mali; do
  [ -d "$d" ] || continue
  for f in "$d"/*; do
    case "${f##*/}" in
      *thresh*|*target*|*max*|*min*|*limit*|*policy*|*boost*) ;;
      *util*|*busy*|load|loading|*gpuload*|*gpu_load*) [ -f "$f" ] && echo "LN $f";;
    esac
  done
done
