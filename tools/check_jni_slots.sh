#!/usr/bin/env bash
# Verifies that the JNI function-table slots used by rust/smollming-jni match the real jni.h.
# Usage: tools/check_jni_slots.sh [path/to/include-dir-with-jni.h ...]
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
inc=()
for d in "$@"; do inc+=("-I$d"); done
if [ ${#inc[@]} -eq 0 ] && [ -n "${JAVA_HOME:-}" ]; then
  inc=("-I$JAVA_HOME/include" "-I$JAVA_HOME/include/linux")
fi
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
cat > "$tmp/c.c" <<'C'
#include <jni.h>
#include <stddef.h>
#include <stdio.h>
#define S(n) printf("%s %zu\n", #n, offsetof(struct JNINativeInterface_, n) / sizeof(void *))
int main(void) { S(GetArrayLength); S(NewFloatArray); S(GetFloatArrayRegion); S(SetFloatArrayRegion); return 0; }
C
cc "${inc[@]}" "$tmp/c.c" -o "$tmp/c"
"$tmp/c" > "$tmp/real.txt"
rs="$here/rust/smollming-jni/src/lib.rs"
fail=0
check() { # name const
  want="$(grep -E "^$1 " "$tmp/real.txt" | cut -d' ' -f2)"
  have="$(grep -E "pub const $2: usize" "$rs" | sed -E 's/.*= ([0-9]+);/\1/')"
  if [ "$want" != "$have" ]; then echo "MISMATCH $1: jni.h=$want rust=$have"; fail=1; else echo "ok $1 = $want"; fi
}
check GetArrayLength SLOT_GET_ARRAY_LENGTH
check NewFloatArray SLOT_NEW_FLOAT_ARRAY
check GetFloatArrayRegion SLOT_GET_FLOAT_ARRAY_REGION
check SetFloatArrayRegion SLOT_SET_FLOAT_ARRAY_REGION
exit $fail
