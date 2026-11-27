#!/bin/bash
# Puts sherpa-onnx's native libraries (v1.13.8, armeabi-v7a) into app/src/main/jniLibs.
# Only two of the AAR's four libraries are needed: libsherpa-onnx-jni.so links against
# libonnxruntime.so and nothing else from the AAR (readelf -d).
#
#   tools/fetch-sherpa.sh                 download the release AAR from GitHub
#   SHERPA_AAR=/path/to.aar tools/fetch-sherpa.sh   use a local copy
#
# The AAR is pinned by sha256 either way.
set -e
HERE=$(cd "$(dirname "$0")/.." && pwd)
VERSION=1.13.8
SHA256=633c24321e06b1fe79feafa03ea16cbc0f8a286641e2da3559bac91bdb13bd96
URL=https://github.com/k2-fsa/sherpa-onnx/releases/download/v$VERSION/sherpa-onnx-$VERSION.aar
OUT=$HERE/app/src/main/jniLibs/armeabi-v7a

if [ -f "$OUT/libsherpa-onnx-jni.so" ] && [ -f "$OUT/libonnxruntime.so" ] && [ -f "$OUT/.sherpa-$VERSION" ]; then
    exit 0
fi
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
AAR=${SHERPA_AAR:-}
if [ -z "$AAR" ]; then
    AAR=$TMP/sherpa.aar
    curl -sSfL -o "$AAR" "$URL"
fi
echo "$SHA256  $AAR" | sha256sum -c --quiet
mkdir -p "$OUT"
unzip -qo -j "$AAR" jni/armeabi-v7a/libsherpa-onnx-jni.so jni/armeabi-v7a/libonnxruntime.so -d "$OUT"
touch "$OUT/.sherpa-$VERSION"
echo "sherpa-onnx $VERSION libraries in $OUT"
