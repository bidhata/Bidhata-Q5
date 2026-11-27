# Bidhata Player – how features fit together

The player is plain Java (Android 6, no AndroidX) on top of Flick's Rust engine
(`engine/bidhata-audio`, JNI in `Engine.java`). Look and spacing: `design-system/MASTER.md`.

## Ownership
Each area owns its files; other areas only call them.

| Area | Owns |
|---|---|
| Core | `Engine`, `PlaybackService` (queue mechanics), `Prefs`, `PlayEvents`, `CoverStore`, `MoreActivity`, `Features` |
| Sound | `SoundSettings` + `sound/` screens (EQ, AutoEQ, crossfeed, crossfade, ReplayGain, limiter, speed) |
| Library | `Library`, `Track`, `Art`, `History`, library/group/search screens |
| Queue | playlists, CUE, repeat/shuffle modes, Bluetooth/USB rules (the only area that edits `PlaybackService` logic) |
| Now playing | `NowPlayingActivity`, lyrics, visualizer, waveform, cover colours, vinyl |
| Tools | tag editor, ReplayGain scanner, cover download, `Scrobbler` |

## Contracts
- Engine calls run on the service's engine thread or a background thread, never the main thread.
- `SoundSettings.applyAll(c)` runs once after the engine starts; `SoundSettings.gainFor(c, track)`
  gives the ReplayGain for each song (also the gapless next one).
- `PlayEvents.started/finished(track, listenedMs)` reach `History` and `Scrobbler`.
- Covers: downloaded/user (`CoverStore.downloaded`) > embedded (`CoverStore.embeddedCache`) > Android.
- Settings: `Prefs.get(c)` with keys prefixed by area (`sound.`, `library.`, `queue.`, `np.`, `tools.`).
- New screens add one line to `Features.ENTRIES` (the More screen); strings go in
  `res/values/strings_<area>.xml`, layouts are prefixed with the area name.
- Navigation: every screen has an on-screen back arrow (`Pages.header`), every dialog a Close
  button and room outside it — the Q5 may have no Back key.
- Battery: no timers while paused; screens update only while visible; heavy work (scans,
  analysis) in the background and only when asked.
