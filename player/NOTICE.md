# Bidhata Player – third-party code and licences

The app's own Java code is Apache 2.0 (see the repository LICENSE). The audio engine library
(`libbidhata_audio.so`) is built from:

| Component | Licence | Source |
|---|---|---|
| Flick audio engine (`rust/`), pinned in `engine/FLICK_COMMIT` + `engine/flick-patches/` | MIT | https://github.com/moss-apps/Flick |
| Symphonia decoders (FLAC, MP3, AAC, ALAC, Vorbis, PCM, containers) | MPL-2.0 (unmodified) | https://github.com/pdeljanov/Symphonia |
| SoundTouch (pitch/tempo), statically linked | LGPL-2.1 | https://codeberg.org/soundtouch/soundtouch |
| Opus | BSD-3-Clause | https://opus-codec.org |
| WavPack | BSD-3-Clause | https://github.com/dbry/WavPack |
| cpal / oboe, lofty, rubato and ~270 other Rust crates | MIT / Apache-2.0 / BSD / ISC / Zlib / Unicode (permissive) | listed in `engine/bidhata-audio/Cargo.lock` |
| Material Design icons | Apache-2.0 | https://github.com/google/material-design-icons |
| AutoEq headphone catalogue (`assets/autoeq`) | MIT | https://github.com/jaakkopasanen/AutoEq |

**LGPL-2.1 (SoundTouch):** the complete source of this app, the engine and every library, and
the scripts to rebuild and relink them (`tools/build-player.sh`, `engine/build-engine.sh`) are
public in this repository and the projects above, so you can modify SoundTouch and rebuild the
engine and app with your version.
