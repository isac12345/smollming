echo @@STAT
grep '^cpu' /proc/stat
echo @@FREQ
for f in /sys/devices/system/cpu/cpu[0-9]*/cpufreq/scaling_cur_freq; do echo "$f $(cat $f)"; done
echo @@MEM
grep -E '^(MemTotal|MemFree|MemAvailable|Cached|Buffers|SwapTotal|SwapFree):' /proc/meminfo
echo @@GPU
for f in /sys/class/kgsl/kgsl-3d0/gpu_busy_percentage /sys/class/misc/mali0/device/utilization /sys/devices/platform/*mali*/utilization /sys/kernel/ged/hal/gpu_utilization /sys/kernel/gpu/gpu_busy; do if [ -r "$f" ]; then echo "LOAD $(cat $f)"; break; fi; done
if [ -r /sys/class/kgsl/kgsl-3d0/gpubusy ]; then echo "BUSY $(cat /sys/class/kgsl/kgsl-3d0/gpubusy)"; fi
for f in /sys/class/kgsl/kgsl-3d0/gpuclk /sys/class/kgsl/kgsl-3d0/devfreq/cur_freq /sys/class/devfreq/*mali*/cur_freq /sys/class/devfreq/*gpu*/cur_freq /sys/class/devfreq/*g3d*/cur_freq /sys/kernel/gpu/gpu_clock; do if [ -r "$f" ]; then echo "FREQ $(cat $f)"; break; fi; done
