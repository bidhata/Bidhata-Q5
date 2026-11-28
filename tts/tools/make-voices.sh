#!/bin/bash
# Assembles Bidhata Voice's three voice packs from the sherpa-onnx model files.
#
#   tools/make-voices.sh <downloads dir> <output dir>
#
# <downloads dir> must hold (as published by k2-fsa/sherpa-onnx):
#   sherpa-onnx-1.12.22-armeabi-v7a-bn-tts-engine-vits-mimic3-bn-multi_low.apk   (Bengali)
#   sherpa-onnx-1.12.22-armeabi-v7a-en-tts-engine-vits-piper-en_US-lessac-low.apk (English)
#   vits-piper-hi_IN-rohan-medium.tar.bz2, or that archive unpacked somewhere below  (Hindi)
#
# Output (copy the Voices folder to the player as /sdcard/Bidhata/Voices):
#   <output>/Voices/bn-mimic3-multi/   model.onnx tokens.txt espeak-ng-data/ voice.json SOURCE.txt
#   <output>/Voices/hi-piper-rohan/    …
#   <output>/Voices/en-piper-lessac/   …
#
# e.g.  adb push <output>/Voices /sdcard/Bidhata/
set -e
DL=${1:?usage: make-voices.sh <downloads dir> <output dir>}
OUT=${2:?usage: make-voices.sh <downloads dir> <output dir>}
DL=$(cd "$DL" && pwd)
mkdir -p "$OUT/Voices"
OUT=$(cd "$OUT" && pwd)/Voices
# speech data, not media: the player's media scanner and music library stay out of it
: > "$OUT/.nomedia"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT

# from_apk <apk> <asset folder> <onnx name> <dest>
from_apk() {
    local apk=$1 folder=$2 onnx=$3 dest=$4
    [ -f "$apk" ] || { echo "missing $apk" >&2; exit 1; }
    rm -rf "$TMP/x" && mkdir -p "$TMP/x"
    unzip -q "$apk" "assets/$folder/*" -d "$TMP/x"
    rm -rf "$dest" && mkdir -p "$dest"
    local src=$TMP/x/assets/$folder
    mv "$src/$onnx" "$dest/model.onnx"
    mv "$src/tokens.txt" "$dest/"
    mv "$src/espeak-ng-data" "$dest/"
    for f in MODEL_CARD README.md "$onnx.json"; do [ -f "$src/$f" ] && mv "$src/$f" "$dest/"; done
    return 0
}

rate_of() {   # sample rate from a Piper/Mimic3 .onnx.json
    grep -o '"sample_rate": *[0-9]*' "$1" | head -1 | grep -o '[0-9]*$'
}

write_json() {   # dest id language name rate speakers default speakers-list licence
    cat > "$1/voice.json" <<JSON
{
  "id": "$2",
  "language": "$3",
  "name": "$4",
  "model": "model.onnx",
  "sampleRate": $5,
  "numSpeakers": $6,
  "defaultSpeaker": $7,
  "speakers": [$8],
  "licence": "$9"
}
JSON
}

# Bengali: Mimic3 bn multi_low, 16 speakers (OpenSLR 37 + CMU Indic). The Indian (bn_in) speakers
# are 5, 6, 7, 9, 10, 11, 13, 14, 15; the default is picked by ear on the player (Settings).
D=$OUT/bn-mimic3-multi
from_apk "$DL/sherpa-onnx-1.12.22-armeabi-v7a-bn-tts-engine-vits-mimic3-bn-multi_low.apk" \
    vits-mimic3-bn-multi_low bn-multi_low.onnx "$D"
write_json "$D" bn-mimic3-multi ben "Bengali · Mimic3 (Indian speakers)" "$(rate_of "$D/bn-multi_low.onnx.json")" \
    16 5 "5, 6, 7, 9, 10, 11, 13, 14, 15" "CC-BY-SA 4.0 (OpenSLR 37) + CMU Indic"
cat > "$D/SOURCE.txt" <<TXT
Mimic3 voice bn/multi_low (https://github.com/MycroftAI/mimic3-voices/tree/master/voices/bn/multi_low),
converted to ONNX by sherpa-onnx (vits-mimic3-bn-multi_low).
Training data: OpenSLR 37 (Google crowdsourced Bengali, CC-BY-SA 4.0) and CMU Indic Bengali.
TXT

# English: Piper en_US lessac low, 16 kHz.
D=$OUT/en-piper-lessac
from_apk "$DL/sherpa-onnx-1.12.22-armeabi-v7a-en-tts-engine-vits-piper-en_US-lessac-low.apk" \
    vits-piper-en_US-lessac-low en_US-lessac-low.onnx "$D"
write_json "$D" en-piper-lessac eng "English · Piper Lessac" "$(rate_of "$D/en_US-lessac-low.onnx.json")" \
    1 0 "" "Blizzard 2013 Lessac licence (see SOURCE.txt)"
cat > "$D/SOURCE.txt" <<TXT
Piper voice en_US-lessac-low (https://huggingface.co/rhasspy/piper-voices), converted by sherpa-onnx.
Training data: Lessac Blizzard 2013 corpus,
licence https://www.cstr.ed.ac.uk/projects/blizzard/2013/lessac_blizzard2013/license.html
TXT

# Hindi: Piper hi_IN rohan medium, 22.05 kHz, IIT Madras Indic TTS data.
D=$OUT/hi-piper-rohan
SRC=$(find "$DL" -type d -name vits-piper-hi_IN-rohan-medium 2>/dev/null | head -1)
if [ -z "$SRC" ]; then
    TAR=$(find "$DL" -name vits-piper-hi_IN-rohan-medium.tar.bz2 | head -1)
    [ -n "$TAR" ] || { echo "missing vits-piper-hi_IN-rohan-medium(.tar.bz2) under $DL" >&2; exit 1; }
    tar -xjf "$TAR" -C "$TMP"
    SRC=$TMP/vits-piper-hi_IN-rohan-medium
fi
rm -rf "$D" && mkdir -p "$D"
cp "$SRC/hi_IN-rohan-medium.onnx" "$D/model.onnx"
cp -r "$SRC/tokens.txt" "$SRC/espeak-ng-data" "$D/"
for f in MODEL_CARD hi_IN-rohan-medium.onnx.json; do [ -f "$SRC/$f" ] && cp "$SRC/$f" "$D/"; done
write_json "$D" hi-piper-rohan hin "Hindi · Piper Rohan" "$(rate_of "$D/hi_IN-rohan-medium.onnx.json")" \
    1 0 "" "IIT Madras Indic TTS licence (see SOURCE.txt)"
cat > "$D/SOURCE.txt" <<TXT
Piper voice hi_IN-rohan-medium (https://huggingface.co/rhasspy/piper-voices), converted by sherpa-onnx.
Training data: IIT Madras Indic TTS, Hindi mono male,
licence https://www.iitm.ac.in/donlab/indictts/downloads/license.pdf
TXT

for d in "$OUT"/*/; do
    printf '%-20s %s\n' "$(basename "$d")" "$(du -sh "$d" | cut -f1)"
done
