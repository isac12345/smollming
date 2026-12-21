echo @@BATT
for f in cycle_count charge_full charge_full_design; do v=""; read v < /sys/class/power_supply/battery/$f; echo "$f $v"; done 2>/dev/null
