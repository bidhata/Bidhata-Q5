# TTS architecture (proposed, waiting for approval)

Built on the findings in [TTS-HARDWARE-AND-FIRMWARE-AUDIT.md](TTS-HARDWARE-AND-FIRMWARE-AUDIT.md)
and [TTS-ENGINE-COMPARISON.md](TTS-ENGINE-COMPARISON.md). Nothing here is implemented yet.

## The decision this rests on

The Q5 cannot synthesise natural speech in real time (best measured: 1.9× slower than real time).
So the design has **two ways to the same voices**:

1. **Live** – a normal Android system TTS engine. Any app can use it; Cool Reader reads with it.
   Natural voices, with a pause after each sentence.
2. **Rendered** – "Make audiobook": the same engine renders a book to audio files ahead of time
   (overnight while charging). Gap-free; played in Bidhata Player like any audiobook.

## Components

```
Bidhata Voice (one APK, preinstalled)
├── TtsService (android.speech.tts.TextToSpeechService, API 23)
│   ├── LanguageRouter      script detection: Bengali / Devanagari / Latin, per sentence
│   ├── TextNormalizer      numbers, dates, currency, abbreviations, per language
│   ├── SentenceSplitter    punctuation incl. দাঁড়ি (।) and Devanagari danda
│   └── Synthesis loop      PCM16 in ≤ 8 KB chunks, abort on onStop()
├── VoiceManager
│   ├── voice packs on internal storage or SD (manifest.json + model + tokens + espeak-ng-data)
│   ├── sha256 check on install, one voice loaded at a time, unload on switch
│   └── keeps the last voice loaded while reading (model load is 13–16 s)
├── AudiobookRenderer (job)
│   ├── runs only while charging, screen off, battery temperature below a limit
│   ├── EPUB/TXT → chapters → sentences → PCM → AAC (.m4a) via MediaCodec
│   └── writes Audiobooks/<book>/<nn chapter>.m4a, resumable
├── Settings (plain Views, Bidhata look)
│   ├── default language (Auto / বাংলা / हिन्दी / English), voice, speaker, rate, pitch
│   └── voice packs: installed, download, remove, play a sample
└── sherpa-onnx 1.13.x native libs (armeabi-v7a) + its Kotlin API (dexed with D8, min API 23)
```

## Key choices

| Choice | Why |
|---|---|
| Fork sherpa-onnx's own `SherpaOnnxTtsEngine` | Apache-2.0, minSdk 21, already ran on the Q5. Reuse beats rewrite. |
| Built with Gradle outside the ROM tree, shipped as a pinned APK | the app uses Kotlin and Java 8 libraries; the ROM's Jack toolchain cannot build them. Same pattern as the other bundled apps (`tools/apps.lock`). |
| 4 inference threads | measured 1.9 vs 5.5 RTF with 1 thread. |
| fp32 models only | int8/fp16 are slower on this CPU (measured). |
| Voice packs **not** in the firmware image | 63–77 MB each; downloaded or copied, verified by sha256, stored on SD when possible. |
| Bengali: Mimic3 bn-multi_low, Indian speaker | only ready Bengali voice with Indian speakers; speaker picked by ear. |
| Hindi: Piper rohan-medium | documented IITM data; permissive among the Hindi options. |
| English: Piper low (lessac or kathleen) | fastest measured. |
| No cloud fallback | requirement at the time; nothing leaves the player. Changed later: the on-device voices proved weak for Bengali, so Microsoft Edge's neural voices are used while connected (switchable off), with these voices as the fallback (`tts/NOTICE.md`). |
| Compatibility shim stays in the ROM | `__write_chk`, `__fwrite_chk` for modern NDK libraries. |

## Memory

One voice loaded: about 110–160 MB for the engine process (measured with the stock engine).
Switching language unloads the previous voice first. The renderer and live engine share
one loaded voice and never run inference at the same time.

## Not in scope here

- Replacing Cool Reader (it keeps doing read-aloud through the system engine).
- PC rendering with IndicF5 / Indic Parler-TTS (possible later as a separate tool; best West
  Bengal Bengali quality, needs a GPU PC).

## Staged plan

| Phase | Work | Firmware change? |
|---|---|---|
| 1 Audit | done: audit document | no |
| 2 Feasibility | done: comparison, this proposal | no |
| 3a English PoC | fork engine, API 23, 4 threads, real stop; install as a user app; Cool Reader test | no (user app) |
| 3b Bengali + Hindi | add both voices, pick the Bengali speaker by ear with the owner, normalizer basics | no |
| 4 Integration | router, voice manager, settings UI, audiobook renderer | no (user app) |
| 5 Device tests | the full test list (30-minute reads, stop/pause, reboots, RAM, battery, thermal) | no |
| 6 Release | preinstall the APK in 0.5.x, shim already in; docs | **yes, with approval** |
