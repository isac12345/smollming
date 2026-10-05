echo @@THERM
for z in /sys/class/thermal/thermal_zone*; do t=""; v=""; read t < "$z/type"; read v < "$z/temp"; echo "$t $v"; done
