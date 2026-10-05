for f in /sys/devices/system/cpu/cpu[0-9]*; do v=""; read v < "$f/cpufreq/cpuinfo_max_freq"; echo "${f##*/} $v"; done
