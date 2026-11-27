# TTS engine and voice comparison

Phase 2 (feasibility). Hardware facts: [TTS-HARDWARE-AND-FIRMWARE-AUDIT.md](TTS-HARDWARE-AND-FIRMWARE-AUDIT.md).
"Measured" means timed on a real Q5 (4 × Cortex-A7, Android 6.0.1). Everything else is
marked as from documentation or as a projection. RTF = generation time ÷ audio length; below 1
is faster than real time.

## Runtimes

| Runtime | Q5 status | Notes |
|---|---|---|
| **sherpa-onnx + ONNX Runtime** (1.12.22, 1.13.8) | **Runs** (after the `__write_chk`/`__fwrite_chk` shim) | Measured. Supports VITS/Piper, Matcha, Kokoro, Kitten, Supertonic, Pocket, ZipVoice. armeabi-v7a NEON build. Apache-2.0. |
| Piper (C++ / piper-phonemize) | Not run directly | Same models run through sherpa-onnx, which bundles the phonemizer. No reason to integrate Piper separately. |
| PyTorch (IndicF5, Indic Parler-TTS, Indic-TTS) | Not possible | 32-bit ARM, 1 GB RAM; models are 0.35–0.94 B parameters. PC only. |
| RHVoice, eSpeak NG (classic) | Runs, real time | Measured; judged "robotic, not good to hear" by the owner. |

**Decision: sherpa-onnx is the only practical on-device runtime.**

## Model families on this CPU (measured)

| Family / format | Example | Threads | RTF |
|---|---|---|---|
| VITS fp32 (Piper low) | en_US-lessac-low, 63 MB | 4 | **1.89** |
| VITS fp32 (Piper medium) | hi_IN-rohan-medium, 63 MB | 4 | **2.81** |
| VITS fp32 (Mimic3 low) | bn-multi_low, 76 MB | 4 | **2.77** |
| VITS fp32, 4M params | Inflect-Nano-v2, 16 MB, 24 kHz | 4 | 3.35 |
| VITS int8 (dynamic quant.) | lessac-low, 18 MB | 4 | 5.32 |
| Kitten (fp16) | kitten-nano-en-v0_2 | default | ~6.8 |
| Supertonic 3 (int8) | 31-language bundle | 4 | 5.4–11.8 |

Findings:
1. **fp32 VITS is the fastest family here.** int8 and fp16 are slower: ONNX Runtime has no fast
   int8/fp16 kernels for 32-bit ARM.
2. **Fewer parameters ≠ faster.** Inflect-Nano has a quarter of Piper's parameters but is slower
   (24 kHz output, different decoder).
3. **Threads matter most:** the same voice was 5.5 (1 thread) → 3.0 (2) → 1.9 (4).
4. **Nothing reaches real time.** The best is 1.9× slower than real time.

## Voices per language

### Bengali

| Voice | Size | Accent | Licence | sherpa-onnx | RTF on Q5 |
|---|---|---|---|---|---|
| **vits-mimic3-bn-multi_low** | 76 MB onnx | 16 speakers from OpenSLR 37 (Bangladesh `bn_bd` and India `bn_in`) + CMU Indic. **Indian speakers: sid 5, 6, 7, 9, 10, 11, 13, 14, 15** | SLR37 CC-BY-SA 4.0 + CMU | ready | **2.77** (measured) |
| Piper bn_BD google medium | 77 MB | same speakers (Indian sids 6–14); default speaker is Bangladeshi | CC-BY-SA 4.0 + CMU | needs a token-reader patch (two-character diphthong tokens) | not run (same class: ~2.8 projected) |
| vits-coqui-bn-custom_female | 114 MB | trained on an "IITM dataset", Indian likely, **unverified** | Apache-2.0 model; IITM data licence unread | ready | not run (bigger, slower projected) |
| MMS-TTS ben (Meta) | 36M params | origin undocumented | **CC-BY-NC 4.0** | needs conversion | not run |
| IndicF5 (AI4Bharat) | 350M params, 1.4 GB | **any accent via a reference clip**, so a Kolkata speaker's clip gives a Kolkata voice | MIT (card) | no | PC only (~10× slower than real time on a desktop CPU; GPU recommended) |
| Indic Parler-TTS | 938M params | named Bengali speakers | Apache-2.0 | no | PC only |

**Recommended on device:** Mimic3 bn-multi_low with an **Indian speaker id**, chosen by ear from
the nine bn_in speakers. **Recommended for best quality:** IndicF5 on a PC with a West Bengal
reference clip, rendering audiobooks for the player.

### Hindi

| Voice | Size | Data / licence | sherpa-onnx | RTF on Q5 |
|---|---|---|---|---|
| **vits-piper-hi_IN-rohan-medium** (male) | 63 MB | IIT Madras IndicTTS Hindi male; IITM licence | ready | **2.81** (measured) |
| hi_IN-priyamvada-medium / pratham-medium (female) | 63.5 MB | **CC-BY-NC-SA 4.0** | ready | ~2.8 projected |
| MMS-TTS hin | 36M params | CC-BY-NC 4.0 | needs conversion | not run |

No Piper Hindi voice smaller than "medium" exists.

### English

| Voice | Size | Licence | RTF on Q5 |
|---|---|---|---|
| **vits-piper-en_US-lessac-low** | 63 MB | Blizzard licence | **1.89** (measured) |
| en_US-kathleen-low | 63 MB | **CC0** | ~1.9 projected (same architecture) |
| amy-low / danny-low / alan-low (en_GB) | 63 MB | Mimic3 licence | ~1.9 projected |
| Inflect-Nano-v2 | 16 MB | Apache-2.0 | 3.35 (measured) |

## Existing Android engines (reuse before rewrite)

| Engine | min Android | Verdict |
|---|---|---|
| **sherpa-onnx `SherpaOnnxTtsEngine`** | API 21 | **Best base.** Kotlin + Compose, Apache-2.0. Needs: `numThreads = 4` (default is 2), a real `onStop()` (now a no-op), multi-language routing (one language today). Its prebuilt APK ran on the Q5 after the libc shim. |
| HayaiTTS | API 26 | Will not install. Good model catalogue to learn from. |
| SherpaTTS (woheller69) | API 29 | Will not install. |
| RHVoice / eSpeak NG | API 19 / 21 | Install and run; rejected on voice quality. |

## Android integration constraints (API 23, from AOSP source)

- `TextToSpeechService`: `onIsLanguageAvailable`, `onGetLanguage`, `onLoadLanguage`, `onStop`,
  `onSynthesizeText`; optional `onGetVoices`, `onLoadVoice`, `onIsValidVoiceName`,
  `onGetDefaultVoiceNameFor`.
- Audio is PCM16 only (float PCM needs API 24), max 8192 bytes per `audioAvailable`, which blocks
  once 500 ms of audio is waiting.
- Cool Reader asks for **one sentence at a time** and only after the previous one finished, and
  times out engine start-up after **10 s**. With RTF ~2–3, every sentence is followed by a pause of
  about twice its own length. That is inherent to live synthesis on this CPU, not a bug to fix.

## Conclusion

1. A system TTS engine with natural Bengali, Hindi and English voices **can** run on the Q5
   (sherpa-onnx, fp32 VITS, 4 threads, one voice loaded at a time, ~110–160 MB).
2. It **cannot** speak gap-free in real time: the best voices run 1.9–2.8× slower than real time.
   Live read-aloud will pause between sentences.
3. Gap-free listening needs **pre-rendering**: on the player (overnight while charging: about
   4 h English or 2.9 h Bengali/Hindi audio per 8 h) or on a PC (higher-quality models, including
   West Bengal Bengali via IndicF5).
