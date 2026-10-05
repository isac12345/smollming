echo @@MI
cat /proc/meminfo
echo @@SWAPS
cat /proc/swaps
echo @@ZRAM
for f in disksize comp_algorithm mm_stat; do echo "$f $(cat /sys/block/zram0/$f)"; done
echo @@VM
for f in swappiness watermark_scale_factor vfs_cache_pressure min_free_kbytes; do echo "$f $(cat /proc/sys/vm/$f)"; done
echo @@VMSTAT
grep -E '^(pswpin|pswpout) ' /proc/vmstat
