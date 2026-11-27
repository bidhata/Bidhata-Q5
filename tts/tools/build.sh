#!/bin/bash
# Build Bidhata Voice. The ROM build then picks up
# tts/app/build/outputs/apk/release/app-release-unsigned.apk (tts/Android.mk) and signs it with
# the platform key. Needs a JDK 17+ and an Android SDK (ANDROID_HOME).
set -e
HERE=$(cd "$(dirname "$0")/.." && pwd)
"$HERE/tools/fetch-sherpa.sh"
"$HERE/tools/test-text.sh"
"$HERE/tools/test-cloud.sh"
cd "$HERE"
[ -f local.properties ] || echo "sdk.dir=${ANDROID_HOME:?set ANDROID_HOME}" > local.properties
./gradlew -q assembleRelease
echo "voice: $HERE/app/build/outputs/apk/release/app-release-unsigned.apk"
