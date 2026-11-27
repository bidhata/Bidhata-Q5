#!/bin/bash
# Build Bidhata Player's audio engine: Flick's Rust engine (github.com/moss-apps/Flick, MIT) at a
# pinned commit plus our patches (engine/flick-patches), wrapped by engine/bidhata-audio (JNI).
#
# Flick is checked out next to this repo (../flick), because the bridge's Cargo.toml points there.
# Needs: Rust with the armv7-linux-androideabi target, Android NDK r28 (ANDROID_NDK_HOME),
# and libclang (the NDK's own works: LIBCLANG_PATH=$NDK/toolchains/llvm/prebuilt/linux-x86_64/lib).
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(dirname "$HERE")
FLICK=$(dirname "$REPO")/flick
COMMIT=$(cat "$HERE/FLICK_COMMIT")
: "${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME to an NDK r28 install}"

if [ ! -d "$FLICK/.git" ]; then
    git clone -q https://github.com/moss-apps/Flick.git "$FLICK"
fi
cd "$FLICK"
if [ "$(git rev-parse HEAD)" != "$COMMIT" ] || ! git diff --quiet; then
    # a clean tree at the pinned commit, then our patches (on a local branch, upstream untouched)
    git fetch -q origin "$COMMIT" 2>/dev/null || true
    git checkout -q -B bidhata-engine "$COMMIT"
    git am -q "$HERE"/flick-patches/*.patch
fi

TC=$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64
export LIBCLANG_PATH=${LIBCLANG_PATH:-$TC/lib}
export CC_armv7_linux_androideabi=$TC/bin/armv7a-linux-androideabi23-clang
export CXX_armv7_linux_androideabi=$TC/bin/armv7a-linux-androideabi23-clang++
export AR_armv7_linux_androideabi=$TC/bin/llvm-ar
export CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER=$TC/bin/armv7a-linux-androideabi23-clang
# bindgen (opus / wavpack headers) needs Android's sysroot and clang's own headers
export BINDGEN_EXTRA_CLANG_ARGS_armv7_linux_androideabi="--sysroot=$TC/sysroot --target=armv7a-linux-androideabi23 -isystem $(ls -d $TC/lib/clang/*/include | head -1)"

cd "$HERE/bidhata-audio"
cargo build --release --locked --target armv7-linux-androideabi
OUT=$REPO/player/app/src/main/jniLibs/armeabi-v7a
mkdir -p "$OUT"
cp target/armv7-linux-androideabi/release/libbidhata_audio.so "$OUT/"
cp "$TC/sysroot/usr/lib/arm-linux-androideabi/libc++_shared.so" "$OUT/"
echo "engine: $OUT/libbidhata_audio.so"
