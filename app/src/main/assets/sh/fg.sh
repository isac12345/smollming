echo @@FG
for d in /proc/[0-9]*; do
  read a < "$d/oom_score_adj" || continue
  if [ "$a" = 0 ]; then
    t=0
    while read l; do case "$l" in *top-app*) t=1;; esac; done < "$d/cgroup"
    n=""; read -r n < "$d/cmdline"
    echo "FG ${d#/proc/} $t $n"
  fi
done
