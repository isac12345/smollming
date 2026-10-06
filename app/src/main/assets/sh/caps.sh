echo @@CAPS
for f in /sys/devices/system/cpu/cpu[0-9]*; do g=""; mx=""; read g < "$f/cpufreq/scaling_governor"; read mx < "$f/cpufreq/scaling_max_freq"; echo "${f##*/} $g $mx"; done
for f in @GPUFREQ@; do
  d="${f%/*}"
  if [ -r "$d/max_freq" ]; then mn=""; mx=""; read mn < "$d/min_freq"; read mx < "$d/max_freq"; echo "GCAP $mn $mx"; break; fi
done
