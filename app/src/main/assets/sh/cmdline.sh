for p in @PIDS@; do n=""; read -r n < /proc/$p/cmdline; echo "$p $n"; done
