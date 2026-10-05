for p in @PIDS@; do echo "$p $(tr '\000' ' ' < /proc/$p/cmdline)"; done
