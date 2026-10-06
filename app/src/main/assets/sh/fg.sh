echo @@FG
got=0
for f in /dev/cpuset/top-app/cgroup.procs /dev/cpuctl/top-app/cgroup.procs /dev/stune/top-app/cgroup.procs; do
  if [ -r "$f" ]; then
    while read p; do
      a=""; read a < "/proc/$p/oom_score_adj" || continue
      if [ "$a" = 0 ]; then n=""; read -r n < "/proc/$p/cmdline"; echo "FG $p 1 $n"; got=1; fi
    done < "$f"
    break
  fi
done
if [ "$got" = 0 ]; then
  for d in /proc/[0-9]*; do
    read a < "$d/oom_score_adj" || continue
    if [ "$a" = 0 ]; then
      t=0
      while read l; do case "$l" in *top-app*) t=1;; esac; done < "$d/cgroup"
      n=""; read -r n < "$d/cmdline"
      echo "FG ${d#/proc/} $t $n"
    fi
  done
fi
