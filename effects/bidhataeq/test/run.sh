#!/bin/bash
# Host test of the EQ core. Also runs the ARM/NEON build under qemu-arm when an NDK is set.
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
OUT=${TMPDIR:-/tmp}/bidhataeq-test
mkdir -p "$OUT"
gcc -std=gnu99 -O2 -Wall -Werror -ffp-contract=off -o "$OUT/eq_test" "$HERE/eq_test.c" "$HERE/../eq_core.c" -lm
echo "== host ($(uname -m))"; "$OUT/eq_test"
CC=${ANDROID_NDK_HOME:+$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/armv7a-linux-androideabi23-clang}
if [ -n "$CC" ] && [ -x "$CC" ] && command -v qemu-arm >/dev/null; then
    "$CC" -std=gnu99 -O2 -Wall -Werror -mfpu=neon -mfloat-abi=softfp -static -o "$OUT/eq_test_arm" \
        "$HERE/eq_test.c" "$HERE/../eq_core.c" -lm
    # static bionic refuses pids above 65535: give it a fresh pid namespace when we can
    RUN="qemu-arm"; [ "$(id -u)" = 0 ] && command -v unshare >/dev/null && RUN="unshare -pf qemu-arm"
    echo "== armv7 NEON (qemu-arm)"; $RUN "$OUT/eq_test_arm"
fi
