# Bidhata Voice – wiring it into the ROM

1. **Build** (before the ROM, like the player): `tts/tools/build.sh`
   (fetches the pinned sherpa-onnx 1.13.8 AAR — or `SHERPA_AAR=/path/to.aar` — runs the host
   text tests, then `./gradlew assembleRelease`). Output:
   `tts/app/build/outputs/apk/release/app-release-unsigned.apk`.
2. **Package**: add `BidhataVoice` to `PRODUCT_PACKAGES` (device.mk). `tts/Android.mk` signs it with
   the platform key; not privileged.
3. **Make it the default engine** on first boot (secure settings, e.g. in the first-boot script):

   ```sh
   settings put secure tts_default_synth org.bidhata.voice
   # optional: the language Android asks for when an app does not choose one
   # (format engine:locale, see TtsEngines.parseEnginePrefFromList). The engine reads the script
   # anyway, so this only matters for text without letters.
   settings put secure tts_default_locale org.bidhata.voice:bn-IN
   ```

4. **Voices** are not in the firmware: `tts/tools/make-voices.sh <downloads> <out>` builds
   `<out>/Voices/{bn-mimic3-multi,hi-piper-rohan,en-piper-lessac}`; copy `Voices` to
   `/sdcard/Bidhata/Voices` (`adb push <out>/Voices /sdcard/Bidhata/`).
5. Needs the `__write_chk` / `__fwrite_chk` libc shim already in `libq5_shim` (0.5.0).

6. **Online voices**: the app has the INTERNET and ACCESS_NETWORK_STATE permissions for the
   online voices (Microsoft Edge Read Aloud, see `NOTICE.md`). They are on by default and used
   only while a network is connected; Settings → "Online voices (when connected)" turns them off,
   after which nothing leaves the player. Without a voice pack on the card the engine still
   works online; offline it then reports no voice.
   Host check of the client: `tts/tools/test-cloud.sh` (offline) and
   `tts/tools/test-cloud.sh live out.mp3` (speaks a Bengali sentence through the real service).
