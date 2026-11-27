#!/bin/bash
# Host check of Bidhata Voice's online voice client (token, MP3 frames). Plain javac, no Android.
#   test-cloud.sh                 offline checks (run by build.sh)
#   test-cloud.sh live [out.mp3]  also speaks a Bengali sentence through the real service
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
SRC=$HERE/../app/src/main/java/org/bidhata/voice/cloud
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
# --release 8: the Java 8 library only (Android 6 has no newer APIs than that, and fewer)
javac -encoding UTF-8 --release 8 -nowarn -d "$OUT" "$SRC"/*.java "$HERE/test/CloudTest.java"
java -Dfile.encoding=UTF-8 -cp "$OUT" CloudTest "$@"
