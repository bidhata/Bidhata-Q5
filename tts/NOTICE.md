# Bidhata Voice – notices

Bidhata Voice is part of Bidhata-Q5 (Apache License 2.0).

## Inside the APK

| Component | Version | Licence | Source |
|---|---|---|---|
| sherpa-onnx (`libsherpa-onnx-jni.so`) | 1.13.8 | Apache-2.0 | https://github.com/k2-fsa/sherpa-onnx |
| ONNX Runtime (`libonnxruntime.so`, shipped in the sherpa-onnx AAR) | as bundled by sherpa-onnx 1.13.8 | MIT | https://github.com/microsoft/onnxruntime |
| `com.k2fsa.sherpa.onnx` Java classes | written for this app after sherpa-onnx's Kotlin API (`kotlin-api/Tts.kt`, v1.13.8) | Apache-2.0 | same |
| Material Design icons (back, close, folder, book, record voice over) | – | Apache-2.0 | https://github.com/google/material-design-icons |

## Online voices

When "Online voices" is on (the default) and the player is connected, text is read by Microsoft's
neural voices through the endpoint of Microsoft Edge's "Read aloud" feature
(`speech.platform.bing.com`). This is an unofficial, free service: it is not offered for use
outside Edge, comes with no guarantee and may change or stop at any time; the app then falls back
to the voices on the player. **While it is on, the text being read is sent to Microsoft.** No
account, key or other data is sent beyond what the protocol needs (a random connection id and
cookie value).

The protocol code (`org.bidhata.voice.cloud`) follows the **edge-tts** project by rany2
(https://github.com/rany2/edge-tts, LGPL-3.0), version 7.3.1:

- `EdgeToken.java` is a Java translation of edge-tts's `drm.py` (the Sec-MS-GEC token): the same
  constants and steps, rewritten in Java. That one file stays under the LGPL-3.0 (its header says
  so); its source is this repository.
- `EdgeTts.java` (URL, headers, `speech.config` and SSML messages, audio frames) was written for
  this app after edge-tts's `communicate.py`; the protocol details match, the code is our own.
- `WebSocket.java` and `Mp3Frames.java` are our own; no third-party library is used (a minimal
  WebSocket client over the platform's TLS).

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
