# TTS hardware and firmware audit

Phase 1 of the multilingual TTS work: what the player and the firmware actually are, measured
on a real Q5 running Bidhata-Q5 0.4.8 on 2026-11-27. Nothing in this phase changes the firmware.

One firmware change from the exploratory tests that came *before* this plan is still on the
test player and is listed under [Deviations](#deviations-on-the-test-player).

## Hardware

| | Measured | How |
|---|---|---|
| SoC | MediaTek MT6582 | `/proc/cpuinfo` Hardware |
| CPU | 4 × ARM Cortex-A7 (part `0xc07`), ARMv7-A, 32-bit only | `/proc/cpuinfo`, `ro.product.cpu.abilist = armeabi-v7a,armeabi` |
| CPU features | `neon vfpv3 vfpv4 idiva idivt` (no fp16 arithmetic, no dot-product, no AArch64) | `/proc/cpuinfo` Features |
| Clock | 598 MHz to 1.3 GHz, governor `hotplug` (cores come and go); under sustained 4-core load the thermal policy held 1.04 GHz | `scaling_available_frequencies`, test runs |
| RAM | 989,276 kB total, plus 256 MB zram swap | `/proc/meminfo` |
| GPU | Mali-400 MP: no compute API usable for inference (no OpenCL/Vulkan in the 5.0 blobs) | firmware blobs |
| Internal storage | `/system` 1.34 GB (60% free), `/data` 5.8 GB (4.7 GB free) | `df` |
| microSD | supported, mounted by vold as a visible public volume (test card: 64 GB FAT32) | `sm list-volumes` |
| Audio out | primary HAL `audio.primary.mt6582.so`, mixer at 44,100 Hz PCM16; A2DP and USB audio HALs present | `dumpsys media.audio_flinger` |

**Consequence for TTS:** inference is CPU-only, 32-bit NEON, fp32. AudioFlinger resamples any
AudioTrack rate to 44.1 kHz, so 16 kHz and 22.05 kHz voices play correctly (verified with a
16 kHz voice).

## Firmware

| | Value |
|---|---|
| Android | 6.0.1, API 23 (`ro.build.version.sdk = 23`) |
| Base | LineageOS cm-13.0, `userdebug` build |
| Kernel | Linux 3.10.54 (prebuilt, TIMMKOO j5052 board) |
| Bidhata version | 0.4.8 (`ro.bidhata.version`) |
| SELinux | **Permissive** (enforcing is a known open item) |
| Global preload | `LD_PRELOAD = libsigchain.so:libq5_shim.so` (from `TARGET_LDPRELOAD` in `BoardConfig.mk`) |
| Build | AOSP make + Jack, inside an Ubuntu 14.04 / OpenJDK 7 environment (`tools/build.sh`, `docs/RELEASING.md`) |
| Signing | platform test keys for Bidhata apps; bundled third-party APKs keep their own signatures |
| App delivery | system apps via `PRODUCT_PACKAGES`; third-party apps as APKs in `/system/preinstall`, installed on first boot by `q5_preinstall.sh`, pinned by sha256 in `tools/apps.lock` |
| Root helper | `q5_autoeq.sh`, an init service started by `bidhata.autoeq.req`, with a whitelist of targets |
| Framework patches | `patches/frameworks/base`: scheduled power-on alarm, USB file transfer by default, per-output volume ceiling (0.5.0) |
| Flashing | update zip in TWRP 2.8.7 (`tools/make-update-zip.sh`), PC package with mtkclient (`docs/INSTALL.md`); preloader and lk are never written |

## Text-to-speech today

- **No TTS engine is installed.** PicoTTS was removed in the debloat (`LOCAL_OVERRIDES_PACKAGES`
  in the launcher), and `tts_default_synth` is unset.
- **Reader:** Cool Reader 3.2.58 (`org.coolreader`) is the only reader. It has a built-in read-aloud
  mode that drives whatever Android TTS engine is selected. Verified by the owner with RHVoice:
  it reads aloud. Not yet verified: automatic page turns, reading with the screen off, and how it
  behaves when the engine is slower than real time.
- **Framework TTS:** stock AOSP 6.0 `TextToSpeech` / `TextToSpeechService`, no Bidhata changes.

## Native compatibility findings

These were found by running real engines on the player, not by reading documentation.

| Finding | Detail |
|---|---|
| Modern NDK libraries miss libc symbols | sherpa-onnx 1.12.22 and 1.13.8 armeabi-v7a libraries claim min API 21 but reference `__write_chk` and `__fwrite_chk`, which bionic only exports from Android 7. They fail with `UnsatisfiedLinkError` on this firmware. |
| Fix | Both functions added to `libq5_shim` (globally preloaded), same contract as bionic. With them, sherpa-onnx loads and runs. All other symbols resolve against Android 6 libraries (checked with `nm` against the firmware's libc/libm/libdl/liblog/libandroid). |
| Java bytecode | sherpa-onnx 1.13 classes are Java 8; the firmware-era `dx` cannot convert them. Google's D8 with `--min-api 23` can. |
| `LD_LIBRARY_PATH` | not honoured for libraries loaded from Java in this firmware; native libraries must be loaded by absolute path or live in the app's own lib directory. |

## Measured synthesis speed

All with sherpa-onnx on the player, the CPU warm, a 7–10 s English sentence pair or a
Bengali paragraph. RTF = generation time ÷ audio length (below 1.0 means faster than real time).

| Voice (format) | Threads | RTF |
|---|---|---|
| Piper `en_US-lessac-low` (VITS, fp32, 63 MB) | 1 | 5.48 |
| same | 2 | 3.02 |
| same | 4 | **1.89** (1.81 with the performance governor) |
| same, dynamic int8 (18 MB) | 4 | 5.32 |
| Mimic3 `bn-multi_low` (VITS, fp32) | 4 | **2.77** |
| Kitten nano (fp16) | engine default | ~6.8 |
| Supertonic 3 (int8) | 4 | 11.8 (default steps), 5.4 (2 steps) |
| RHVoice (classic, English) | n/a | ~0.3 |
| eSpeak NG (classic, Bengali) | n/a | ~0.015 |

Model load time for the VITS voices: 13–16 s from internal storage. Engine process memory while
synthesising: about 110–160 MB PSS.

**Conclusions from the measurements**

1. Small fp32 VITS voices are the only neural family close to real time on this CPU. int8 and fp16
   are *slower* here: ONNX Runtime has no fast int8 or fp16 kernels for 32-bit ARM.
2. Four threads are required (1.9 vs 5.5 RTF). The ready-made engine apps did not use them.
3. No tested neural voice reaches real time. Live, gap-free read-aloud with a neural voice is
   not achievable on this hardware with current models; pre-rendering is.
4. Classic engines are real-time but were judged "robotic, not good to hear" by the owner.

## Deviations on the test player

- `/system/lib/libq5_shim.so` replaced by a build that adds `__write_chk` and `__fwrite_chk`
  (md5 `0c4dcb64`). The 0.4.8 original is saved at `/data/local/libq5_shim_048.so`. The player booted
  and ran without crashes afterwards. The change is committed in the tree for 0.5.0.
- All test apps, models and benchmark files have been removed from the player.

## Blockers and risks

| Risk | Impact | Mitigation |
|---|---|---|
| No neural voice is real-time | read-aloud has gaps between sentences | pre-render (overnight / PC) or accept a lighter voice |
| Android 7 libc symbols | modern native libraries crash | already shimmed; keep a symbol check in CI |
| AndroidX / Compose / minSdk 24+ in existing engine apps | cannot install as-is | own small TTS service on plain framework APIs |
| 1 GB RAM | one model at a time, ~150 MB each | lazy load, unload on language switch |
| Model load time 13–16 s | slow first sentence | keep the last voice loaded while reading |
| Thermal limit under 4-core load | sustained RTF a little worse than short tests | 30-minute device test in phase 5 |
| Voice licences | some voices are non-commercial | record per voice; prefer permissive ones |
