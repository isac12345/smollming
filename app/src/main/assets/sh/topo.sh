for f in /sys/devices/system/cpu/cpu[0-9]*; do echo "${f##*/} $(cat $f/cpufreq/cpuinfo_max_freq)"; done
