echo @@PROCS
cat /proc/[0-9]*/stat | cut -d' ' -f1,2,4,14,15
