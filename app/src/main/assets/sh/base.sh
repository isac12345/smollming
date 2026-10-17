echo @@STAT
while read l; do case "$l" in cpu*) echo "$l";; *) break;; esac; done < /proc/stat
echo @@FREQ
for f in /sys/devices/system/cpu/cpu[0-9]*/cpufreq/scaling_cur_freq; do read v < "$f" && echo "$f $v"; done
echo @@MEM
while read k v u; do case "$k" in MemTotal:|MemFree:|MemAvailable:|Buffers:|Cached:|SwapTotal:|SwapFree:) echo "$k $v";; esac; done < /proc/meminfo
echo @@GPU
for f in @GPULOAD@; do if [ -r "$f" ]; then v=""; read v < "$f"; case "$v" in *[0-9]*) echo "LOAD $v"; break;; esac; fi; done
if [ -r /sys/class/kgsl/kgsl-3d0/gpubusy ]; then read a b < /sys/class/kgsl/kgsl-3d0/gpubusy; echo "BUSY $a $b"; fi
for f in @GPUFREQ@; do if [ -r "$f" ]; then v=""; read v < "$f"; case "$v" in ""|0|"0 "*) ;; *[0-9]*) echo "FREQ $v"; break;; esac; fi; done
