#!/bin/bash
# Host check of Bidhata Voice's text layer (normaliser, number words, script runs, splitter,
# TXT/EPUB reader). Plain javac, no Android needed.
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
SRC=$HERE/../app/src/main/java/org/bidhata/voice/text
OUT=$(mktemp -d)
trap 'rm -rf "$OUT"' EXIT
javac -encoding UTF-8 -source 8 -target 8 -nowarn -d "$OUT" "$SRC"/*.java "$HERE/test/TextTest.java" 2>&1 | grep -v "bootstrap classpath\|^warning\|^1 warning\|^4 warnings\|release 8\|deprecated" || true
java -Dfile.encoding=UTF-8 -cp "$OUT" TextTest
