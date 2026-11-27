# Bidhata Voice – notices

Bidhata Voice is part of Bidhata-Q5 (Apache License 2.0).

## Inside the APK

| Component | Version | Licence | Source |
|---|---|---|---|
| sherpa-onnx (`libsherpa-onnx-jni.so`) | 1.13.8 | Apache-2.0 | https://github.com/k2-fsa/sherpa-onnx |
| ONNX Runtime (`libonnxruntime.so`, shipped in the sherpa-onnx AAR) | as bundled by sherpa-onnx 1.13.8 | MIT | https://github.com/microsoft/onnxruntime |
| `com.k2fsa.sherpa.onnx` Java classes | written for this app after sherpa-onnx's Kotlin API (`kotlin-api/Tts.kt`, v1.13.8) | Apache-2.0 | same |
| Material Design icons (back, close, folder, book, record voice over) | – | Apache-2.0 | https://github.com/google/material-design-icons |

sherpa-onnx also links espeak-ng (GPL-3.0-or-later) for phonemisation inside
`libsherpa-onnx-jni.so`; its source is at https://github.com/espeak-ng/espeak-ng and the
build used by sherpa-onnx at https://github.com/csukuangfj/espeak-ng.

## Voice packs (not in the APK or the firmware; copied to /sdcard/Bidhata/Voices)

| Voice | Data | Licence |
|---|---|---|
| `bn-mimic3-multi` – Mimic3 bn multi_low (16 speakers; Indian: 5, 6, 7, 9, 10, 11, 13, 14, 15) | OpenSLR 37 (Google crowdsourced Bengali) + CMU Indic Bengali | **CC-BY-SA 4.0** (OpenSLR 37) and the CMU Indic licence; model from MycroftAI/mimic3-voices |
| `hi-piper-rohan` – Piper hi_IN rohan medium | IIT Madras Indic TTS, Hindi mono male | **IIT Madras Indic TTS licence**, https://www.iitm.ac.in/donlab/indictts/downloads/license.pdf |
| `en-piper-lessac` – Piper en_US lessac low | Lessac Blizzard 2013 corpus | **Blizzard 2013 Lessac licence**, https://www.cstr.ed.ac.uk/projects/blizzard/2013/lessac_blizzard2013/license.html |

All three were converted to ONNX by the sherpa-onnx project. Each pack folder carries a
`SOURCE.txt` with the same information. The espeak-ng-data folder in each pack is espeak-ng's
data (GPL-3.0-or-later).
