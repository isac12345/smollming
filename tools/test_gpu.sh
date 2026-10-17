#!/bin/bash
# Runs app/src/main/assets/sh/gpu.sh against fake /sys trees of different chipsets and checks what it finds.
# Usage: bash tools/test_gpu.sh      (needs only bash and dash/sh, no phone)
cd "$(dirname "$0")/.." || exit 1
SCRIPT="$PWD/app/src/main/assets/sh/gpu.sh"
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
w() { mkdir -p "$(dirname "$1")"; printf '%s' "$2" > "$1"; }
fail=0
check() { # name root expected-substring [absent-substring]
  sed "s#/sys/#$2/sys/#g;s#/proc/#$2/proc/#g" "$SCRIPT" > "$T/run.sh"
  out=$(sh "$T/run.sh" 2>&1 | sed "s#$2##g")
  if echo "$out" | grep -qF "$3" && { [ -z "$4" ] || ! echo "$out" | grep -qF "$4"; }; then echo "PASS  $1"
  else echo "FAIL  $1"; echo "$out" | sed 's/^/      /'; fail=1; fi
}
# Unisoc (name ends in .gpu)
A=$T/a; w $A/sys/class/devfreq/60000000.gpu/name 60000000.gpu; w $A/sys/class/devfreq/60000000.gpu/cur_freq 614000000
w $A/sys/class/devfreq/60000000.gpu/available_frequencies "256000000 614000000"
w $A/sys/class/devfreq/soc:dmc/name dmc; w $A/sys/class/devfreq/soc:dmc/cur_freq 1000000000; w $A/sys/class/devfreq/soc:dmc/available_frequencies "400000000 1000000000"
check "Unisoc .gpu node" $A "DF /sys/class/devfreq/60000000.gpu/cur_freq" "dmc"
# New phone: node name is only a number, no gpu/mali word
B=$T/b; w $B/sys/class/devfreq/24000000.xyz/cur_freq 680000000; w $B/sys/class/devfreq/24000000.xyz/available_frequencies "200000000 900000000"
w $B/sys/class/devfreq/1d84000.ufshc/cur_freq 300000000; w $B/sys/class/devfreq/1d84000.ufshc/available_frequencies "100000000 300000000"
w $B/sys/class/devfreq/soc:ddrbus/cur_freq 1555000000; w $B/sys/class/devfreq/soc:ddrbus/available_frequencies "547000000 1555000000"
check "numeric-only node (24000000.xyz)" $B "DF /sys/class/devfreq/24000000.xyz/cur_freq" "ufshc"
check "numeric-only node range" $B "GR 200000000 900000000"
# Qualcomm Adreno (kgsl) must not pick the gpubw bus node
C=$T/c; w $C/sys/class/devfreq/3d00000.qcom,kgsl-3d0/cur_freq 680000000; w $C/sys/class/devfreq/3d00000.qcom,kgsl-3d0/available_frequencies "315000000 840000000"
w $C/sys/class/devfreq/soc:qcom,gpubw/cur_freq 5000; w $C/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage "35 %"
check "Adreno kgsl" $C "DF /sys/class/devfreq/3d00000.qcom,kgsl-3d0/cur_freq" "gpubw"
check "Adreno load file" $C "LN /sys/class/kgsl/kgsl-3d0/gpu_busy_percentage"
# Mali (name ends in .mali)
D=$T/d; w $D/sys/class/devfreq/13000000.mali/cur_freq 700000000; w $D/sys/class/devfreq/13000000.mali/available_frequencies "300000000 900000000"
check "Mali node" $D "DF /sys/class/devfreq/13000000.mali/cur_freq"
# MediaTek without devfreq: only a load file
E=$T/e; w $E/sys/kernel/ged/hal/gpu_utilization "34 33 0"; mkdir -p $E/sys/class/devfreq
check "MediaTek ged load file" $E "LN /sys/kernel/ged/hal/gpu_utilization"
# Nothing at all must not crash
F=$T/f; mkdir -p $F/sys/class/devfreq
check "empty phone" $F "@@GPUDISC"
exit $fail
