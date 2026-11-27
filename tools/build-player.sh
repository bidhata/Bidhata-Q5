#!/bin/bash
# Build Bidhata Player (engine + app). The ROM build then picks up
# player/app/build/outputs/apk/release/app-release-unsigned.apk (player/Android.mk) and signs it
# with the platform key. Needs a JDK 17+ and an Android SDK (ANDROID_HOME) for Gradle.
set -e
REPO=$(cd "$(dirname "$0")/.." && pwd)
"$REPO/engine/build-engine.sh"
cd "$REPO/player"
[ -f local.properties ] || echo "sdk.dir=${ANDROID_HOME:?set ANDROID_HOME}" > local.properties
./gradlew -q assembleRelease
echo "player: $REPO/player/app/build/outputs/apk/release/app-release-unsigned.apk"
