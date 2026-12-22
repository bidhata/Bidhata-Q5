<p align="center"><img src="docs/banner.png" alt="Bidhata-Q5 0.5.3 on the TIMMKOO Q5: home screen, lockscreen and Bidhata Player"></p>

<h1 align="center">Bidhata-Q5</h1>

<p align="center"><b>A cheap little music player, finally done right.</b><br>
Android 6.0.1 for the TIMMKOO Q5, built from source and made for listening.</p>

<p align="center">
  <a href="https://github.com/bidhata/Bidhata-Q5/releases/latest"><img src="https://img.shields.io/github/v/release/bidhata/Bidhata-Q5?style=for-the-badge&color=f0841e&label=download" alt="Download the latest release"></a>
  <img src="https://img.shields.io/badge/Android-6.0.1-3ddc84?style=for-the-badge&logo=android&logoColor=white" alt="Android 6.0.1">
  <img src="https://img.shields.io/badge/Bluetooth-LDAC%20%C2%B7%20AAC%20%C2%B7%20SBC%20XQ-0a84ff?style=for-the-badge" alt="Bluetooth LDAC, AAC and SBC XQ">
  <a href="https://github.com/bidhata/Bidhata-Q5/stargazers"><img src="https://img.shields.io/github/stars/bidhata/Bidhata-Q5?style=for-the-badge&color=f0841e" alt="GitHub stars"></a>
</p>

<p align="center">
  <a href="https://github.com/bidhata/Bidhata-Q5/releases/latest"><b>Download 0.5.3</b></a> ·
  <a href="docs/INSTALL.md"><b>Install guide</b></a> ·
  <a href="#whats-new-in-053">What's new</a> ·
  <a href="#screenshots">Screenshots</a> ·
  <a href="#what-works">What works</a> ·
  <a href="#build-it-yourself">Build it</a>
</p>

---

The TIMMKOO Q5 costs less than a decent pair of earphones, and the hardware is honestly fine:
a quad-core MediaTek chip, a proper 3.5 mm output, Bluetooth, Wi-Fi, FM radio and a microSD
slot. The software it ships with is not. It's Android 4.4 from 2014, its Bluetooth only speaks
SBC, and half the apps you'd want no longer install.

**Bidhata-Q5 is my own ROM for it.** Android 6.0.1 with LDAC and AAC Bluetooth, its own music
player with AutoEQ for every app, a home screen and lockscreen designed for listening rather
than for a phone, offline and online voices that read books aloud in Bengali, Hindi and English,
and every rough edge I could find sanded down. It turns a drawer gadget into a DAP you
actually reach for.

<p align="center">
  <a href="docs/screens/demo.mp4"><img src="docs/screens/demo.gif" width="280" alt="A 75-second tour on a real Q5: library, Bidhata Player, lockscreen, settings, FM radio, a Bengali book and the app list"></a><br>
  <sub>Recorded on a real Q5 running 0.5.0 (played twice as fast). Tap for the full video.</sub>
</p>

---

## What's new in 0.5.3

The two idle switches from 0.5.2 are now **on by default**, and they know better when the player
is in use. Besides music they now wait for a recording (Recorder, FM), FM radio on earphones, and
read-aloud with its pauses between sentences: anything that played in the last minute counts.
A switch you already set yourself keeps your choice. Turn them off in More → Power & updates →
Background features.

## What's new in 0.5.2

Two switches for a player that sits unused. While suspended it still draws about 60 mA (a few
mA is normal); the cause is not found, so these work around it. Both are off by default: More
→ Power & updates → Background features.

- **Idle: Bluetooth and Wi-Fi off**: after 10 minutes with the screen off and nothing playing,
  both are switched off, and they come back when the screen turns on. A connected Bluetooth
  headphone keeps Bluetooth on.
- **Idle: turn the player off**: after 30 minutes with the screen off, nothing playing and no
  charger, the player turns off completely (the battery then lasts weeks). The power button
  starts it again.

Neither does anything while music plays or a charger is connected. To change the delays, set
`persist.bidhata.idle.radios_min` or `persist.bidhata.idle.off_min` (minutes, 0 = never) over adb.

## What's new in 0.5.1

The battery percentage now follows the real charge after a long sleep instead of staying too high, and the launcher warns and shuts the player down cleanly when the battery is nearly empty.

## What's new in 0.5.0

The biggest release so far: a music player of our own, sound shaping for every app, voices,
and the hardware that used to sit idle (FM radio, the video decoder) finally working.

| | |
|---|---|
| **Bidhata Player** | The new built-in music app, on Flick's Rust audio engine: gapless, CUE sheets, ReplayGain, lyrics, tag editor, playlists, favourites and history. Screen-off playback uses about half the CPU of HiBy Music, which it replaces. |
| **EQ for every app** | The player's 10-band and parametric EQ, AutoEQ (466 headphones, offline) and bass boost now apply system-wide, to every app and every output. JamesDSP is gone. |
| **Bidhata Voice** | A text-to-speech engine in the ROM: offline Bengali, Hindi and English voices, plus Microsoft's natural neural voices when online. Cool Reader reads books aloud with it. |
| **FM radio** | Now really plays: on headphones and on the speaker, and recordings have sound. |
| **Hardware video decoding** | H.264 up to 1080p, MPEG-4 and H.263 on the chip's video decoder: smooth and cool instead of choppy. VLC plays in landscape. |
| **Charger safety** | A loud warning (screen on, lockscreen banner) if a charger delivers too much voltage, live charger readings, and a 1 A charging limit by default. |
| **Longer battery** | The CPU drops to its lowest speed with the screen off, Wi-Fi sleeps with the screen, and fewer background services. |
| **Settings, our way** | A Bidhata Settings hub (Wi-Fi, Bluetooth, Display, Sound, Battery, Storage, Date & time, About), a first-boot setup wizard and SD card tools (check, speed test, clean up, format). |
| **Sound controls** | 60 volume steps, a maximum volume per output, headphone profiles and a sleep timer. |
| **Books** | Cool Reader for EPUB (Bengali and other Indic scripts shaped properly), KOReader for PDF. |
| **Lighter** | HiBy Music, JamesDSP, HeliBoard and other unused parts removed; Simple Keyboard instead. |
| **More room for music** | The system partition shrank from 1.42 GB to 1.0 GB, so internal storage gains 0.4 GB (6.2 GB in total). Comes with a first install from a PC; players updated through TWRP keep their old layout. |

The full list of changes is in the [release notes](https://github.com/bidhata/Bidhata-Q5/releases/latest).

---

## What you get

<table>
<tr>
<td width="230" align="center"><img src="docs/screens/02_home_playing.png" width="210" alt="Listening Room home screen with the now-playing card and eight large tiles"></td>
<td>

### Made for listening, not for calls

- **Listening Room** home: eight big tiles and a now-playing card that only appears while
  something plays. Tiles can be changed in one small file (below).
- A **lockscreen built around the music**: the cover fades into the page, a waveform seek bar,
  big controls, and battery time left. Idle, it shows a calm landscape and a large clock.
- **Swipe down** on home or the lockscreen to open notifications.
- **Skip tracks without looking**: with the screen off, hold volume up for the next track and
  volume down for the previous one.
- A custom boot animation, and **your own name on it** if you like.
- Everything phone-like (dialer, contacts, camera, browser, gallery) is gone.

</td>
</tr>
<tr>
<td align="center"><img src="docs/screens/05_now_playing.png" width="210" alt="Bidhata Player now playing screen with cover art, seek bar and controls"></td>
<td>

### Bidhata Player

- **Flick's Rust audio engine**: FLAC, ALAC, WAV, AIFF, WavPack, DSD (DSF/DFF), Opus, Ogg Vorbis, MP3 and AAC,
  with gapless playback.
- **Library** with albums, artists, folders, search (Bengali and Hindi work too), favourites,
  history, duplicates and **CUE sheets** shown as albums.
- **Lyrics** (synced when available), a visualizer, waveform seek bar, album colours and a
  quality badge (`FLAC · 24-bit · 96 kHz`).
- **Tools**: tag editor, cover art finder, ReplayGain scanner, and optional Last.fm /
  ListenBrainz scrobbling. Everything online is off until you switch it on.

</td>
</tr>
<tr>
<td align="center"><img src="docs/screens/08_player_sound.png" width="210" alt="Sound screen with the equalizer, AutoEQ profile and bass boost slider"></td>
<td>

### Sound first

- **AutoEQ for every app**: pick your headphone from 466 corrections, built in and offline.
  Add the 10-band or parametric EQ and a **bass boost** (up to +12 dB, never clipping). Set it
  once in the player; it applies to Spotify, YouTube, podcasts and everything else, on wired,
  Bluetooth and the speaker. Off means bit-for-bit.
- **LDAC** (990 / 660 / 330 kbps or adaptive), **AAC** and **SBC XQ** Bluetooth, added to the
  Bluetooth stack from source. Choose the codec and LDAC quality on the Sound page.
- **60 volume steps**, a **maximum volume per output**, **headphone profiles**, a **sleep
  timer**, crossfeed, and Android's high-quality resampler.
- **Louder speaker**: the stock volume table held the amp 11 dB below its limit; now it's 3 dB.
- **USB audio** uses Android’s audio mixer and requires a USB host (OTG) connection.

</td>
</tr>
<tr>
<td align="center"><img src="docs/screens/10_reader.png" width="210" alt="Cool Reader showing a Bengali book with correctly joined letters"></td>
<td>

### Books and voices

- **Cool Reader** for EPUB with a page-curl animation and **Bengali and other Indic scripts
  shaped properly** (conjuncts like ক্ষ and জ্ঞ come out right). **KOReader** for PDF.
- **Bidhata Voice**, a speech engine built into the ROM, reads any book aloud:
  - offline voices for **Bengali, Hindi and English** that run on the player itself;
  - Microsoft's **natural neural voices** (Tanishaa, Bashkar, Swara, Madhur and more) when
    connected. This sends the text being read to Microsoft and can be switched off; without
    Wi-Fi it falls back to the offline voices.
- The screen **stays awake** while you read, watch or record.

</td>
</tr>
<tr>
<td align="center"><img src="docs/screens/12_fm.png" width="210" alt="FM Radio tuned to 102.9 MHz"></td>
<td>

### FM radio, video and recording

- **FM radio** on headphones or the speaker, with station search, favourites and
  **recording**. Your wired earphones are the antenna.
- **Hardware video decoding** for H.264 (up to 1080p), MPEG-4 and H.263 in **VLC**, in
  landscape. (HEVC/H.265 is decoded in software: the chip has no decoder for it.)
- **Recorder**: WAV up to 48 kHz or AAC, mono or stereo.

</td>
</tr>
<tr>
<td align="center"><img src="docs/screens/15_battery.png" width="210" alt="Battery page with charger voltage, charging current and the charging current limit"></td>
<td>

### Quietly sturdy

- **Battery**: the CPU drops to its lowest speed whenever the screen is off, Wi-Fi sleeps with
  the screen, Doze, and fewer background services.
- **Charger safety**: Bidhata watches the charger voltage and warns loudly (screen on,
  notification, lockscreen banner) if it goes above 5.8 V. Live voltage and current on the
  Battery page, and a **1 A charging limit** by default (500 mA, 1.5 A or none on request).
- **Thermal protection**: the CPU throttles and the battery is guarded when things get hot.
- 256 MB of compressed RAM, so apps stay open on a 1 GB player.
- A unique Bluetooth and Wi-Fi address per unit (stock firmware gave every unit the same one).
- Background features run as separate modules: if one ever fails, it is switched off and
  everything else carries on.

</td>
</tr>
<tr>
<td align="center"><img src="docs/screens/06_more.png" width="210" alt="More page listing the installed apps"></td>
<td>

### Everything a player needs

- **Apps**: Bidhata Player, Bidhata Voice, Cool Reader, KOReader, VLC, FM Radio, Recorder,
  Material Files, Markor, Calculator++, Clock, F-Droid and Simple Keyboard.
- **microSD and USB drives** show up in apps and on your PC, and **file transfer is on as soon
  as you plug in**.
- **Wi-Fi Share**: copy music to and from the player from any browser on your network.
- **SD card tools**: check and repair, speed test, junk cleanup, eject and format.
- **Scheduled power**: off at night, back on by itself in the morning, even from fully off.
- **Updates without a PC**: More → Power & updates → Restart into TWRP, then install the zip.
- A **setup wizard** on first boot: time zone, Wi-Fi and your boot screen name.

</td>
</tr>
</table>

---

## Screenshots

<table>
<tr>
<td align="center"><img src="docs/screens/01_home.png" width="200" alt="Home screen"><br><sub>Home</sub></td>
<td align="center"><img src="docs/screens/04_lock_playing.png" width="200" alt="Lockscreen while music plays"><br><sub>Lockscreen, playing</sub></td>
<td align="center"><img src="docs/screens/03_lock_idle.png" width="200" alt="Lockscreen when nothing plays"><br><sub>Lockscreen, idle</sub></td>
</tr>
<tr>
<td align="center"><img src="docs/screens/18_library.png" width="200" alt="Bidhata Player library, albums view"><br><sub>Library</sub></td>
<td align="center"><img src="docs/screens/07_sound.png" width="200" alt="System Sound page with outputs, headphone profiles, sleep timer and Bluetooth codec"><br><sub>Sound</sub></td>
<td align="center"><img src="docs/screens/16_voice.png" width="200" alt="Bidhata Voice settings with online and offline voices"><br><sub>Bidhata Voice</sub></td>
</tr>
<tr>
<td align="center"><img src="docs/screens/17_video.png" width="200" alt="VLC playing a 1080p test video in landscape"><br><sub>VLC, hardware decoding</sub></td>
<td align="center"><img src="docs/screens/11_recorder.png" width="200" alt="Recorder with WAV and AAC options"><br><sub>Recorder</sub></td>
<td align="center"><img src="docs/screens/09_power.png" width="200" alt="Scheduled power off and on times"><br><sub>Power & updates</sub></td>
</tr>
<tr>
<td align="center"><img src="docs/screens/13_settings.png" width="200" alt="Bidhata Settings hub"><br><sub>Settings</sub></td>
<td align="center"><img src="docs/screens/14_about.png" width="200" alt="About page: Bidhata-Q5 0.5.3"><br><sub>About</sub></td>
<td align="center"><img src="docs/screens/bootanimation.gif" width="200" alt="Boot animation: the sun rising over the hills"><br><sub>Boot</sub></td>
</tr>
</table>

---

## What works

| Feature | Status |
|---|---|
| Wired audio, speaker | Wired works; speaker works on the development Q5. A Q5-WV8.02 owner reports a silent speaker. |
| Bluetooth LDAC / AAC / SBC XQ / SBC | Works |
| EQ, AutoEQ, bass boost for every app | Works |
| Wi-Fi, Wi-Fi Share | Works |
| FM radio: headphones, speaker, recording | Works (wired earphones are the antenna) |
| Hardware video: H.264 to 1080p, MPEG-4, H.263 | Works; HEVC/H.265 in software only |
| Text to speech: Bengali, Hindi, English | Works offline; neural voices online |
| Recorder | Works |
| Charging, also when switched off | Works, 1 A limit and charger warning |
| Scheduled power on / off | Works |
| microSD, USB drives (OTG), file transfer to a PC | Works |
| USB DAC (OTG) | Playback on Q5-WV8.02 is unverified; the issue reporter’s DACs were silent on 0.5.3. |
| SELinux | Permissive for now |

> **Charging:** use a plain 5 V USB charger (1–2 A) or a PC port. The Q5 can't fast-charge, so
> a fast charger gives it nothing extra. A proper fast charger stays at 5 V for a device that
> doesn't ask for more, but cheap or faulty ones may not, and too much voltage can damage the
> player. If Bidhata shows **Unplug this charger**, do it straight away; software can warn, but
> it can't block the voltage.

Found something that doesn't work? [Open an issue](https://github.com/bidhata/Bidhata-Q5/issues)
with what you did and what happened.

### The device

| | |
|---|---|
| Player | TIMMKOO Q5 (board `j5052`, also sold under other names) |
| Chip | MediaTek MT6582, 4 × Cortex-A7 at 1.3 GHz, Mali-400 GPU |
| Memory | 1 GB RAM, 8 GB storage, microSD |
| Screen | 480 × 800 touchscreen |
| Wireless | Bluetooth 4.0, 2.4 GHz Wi-Fi, FM radio |
| Stock software | Android 4.4.2 |
| Bidhata-Q5 | Android 6.0.1 (LineageOS cm-13.0 base), kernel 3.10 |

---

## Install

**[The step-by-step install guide](docs/INSTALL.md)** walks you through it. It's mostly
double-clicking scripts and waiting.

| You have | Do this | Time |
|---|---|---|
| Stock TIMMKOO firmware | Download `Bidhata-Q5-0.5.3-pc-install.zip` from [Releases](https://github.com/bidhata/Bidhata-Q5/releases/latest), then run `setup-mtkclient.bat`, `backup.bat` and `install.bat` on a Windows PC. Every write is read back and checked. TWRP comes with it. | About an hour, once |
| An earlier Bidhata-Q5 | Copy `Bidhata-Q5-0.5.3-update.zip` to the player, tap **More → Power & updates → Restart into TWRP**, install the zip. Music, apps and settings stay. | 15 minutes, no PC |
| Second thoughts | `restore-stock.bat` puts your backup back. No backup? [Innioasis Updater CE](https://innioasis.app/guide.html#platform) reinstalls the official firmware. | |

> The first install **erases the player's internal storage** (the microSD card is safe), so
> copy your music off first. The scripts never touch the bootloader, so a failed attempt can
> always be retried. Flashing can still go wrong; I'm not responsible for bricked players, but
> I'll gladly help you unbrick one.

---

## Make it yours

Everything here is done on the player itself: no PC, no root, no extra app.

<details>
<summary><b>AutoEQ and bass boost for your headphones</b></summary>

1. Bidhata Player → **Sound** (or Home → **Sound** → **Equalizer, AutoEQ & bass boost**).
2. **AutoEQ**: search your headphone model (for example `hd 650` or `moondrop`) and tap it.
3. **Bass boost**: drag it up (to +12 dB) and pick where the bass starts (60 to 150 Hz). It sits
   on top of the AutoEQ correction, and the level is lowered just enough that it never clips.

The curve applies to every app and keeps working after you close the player and after a
restart. Under the hood, Bidhata EQ is a small audio effect on Android's output mix
(`effects/bidhataeq`) that the launcher keeps attached; the player's own engine then leaves its
EQ off, so music is equalised exactly once. Switch EQ and bass boost off and the sound passes
through bit for bit.

Home → **Sound** keeps the system side: maximum volume per output (wired, Bluetooth, speaker),
headphone profiles, the sleep timer and the Bluetooth codec.
</details>

<details>
<summary><b>Bluetooth codec and quality</b></summary>

Home → **Sound** → **Bluetooth codec**: Auto (the best your headphones support), LDAC, AAC or
SBC XQ. For LDAC you can fix the quality: 990 kbps (best), 660, 330, or adaptive (drops quality
instead of dropping out when the signal is weak). The codec in use shows on the home screen
while music plays. Reconnect the headphones after changing it.
</details>

<details>
<summary><b>Read books aloud</b></summary>

Bidhata Voice is Android's speech engine on Bidhata-Q5, so any app that reads aloud uses it.
In Cool Reader, open a book and choose **Read aloud**. Open **Bidhata Voice** from More to pick
the offline voice per language or to switch the online neural voices on or off. The offline
voice packs live in `/sdcard/Bidhata/Voices`.
</details>

<details>
<summary><b>Home screen tiles</b></summary>

Long-press any tile on home → **Edit tiles**. This opens `/sdcard/Bidhata/home.json` in Markor:

```json
{"tiles": [
  {"label": "Music", "icon": "music", "apps": ["org.bidhata.player", "org.videolan.vlc"]},
  {"label": "Notes", "icon": "notes", "apps": ["net.gsantner.markor"]},
  {"label": "Calc",  "icon": "app",   "apps": ["org.solovyev.android.calculator"]},
  {"label": "Sound", "icon": "sound", "action": "sound"},
  {"label": "More",  "icon": "more",  "action": "more"}
]}
```

- Up to 8 tiles, in reading order.
- `apps`: package names; the first one that is installed opens. Any app works.
- `icon`: `music radio books video recorder sound files more calculator gallery notes settings
  store web`, or `app` to use the app's own icon.
- `action`: `sound` (the Sound page) or `more` (the app list) instead of `apps`.

Save and go back to home; the tiles change at once. If the file has a mistake, home shows the
default tiles with a short note saying what was wrong. **More** is always kept, so you can't
lock yourself out. Long-press → **Reset to default** brings back the original home.
</details>

<details>
<summary><b>Background features, charging limit and more</b></summary>

More → Power & updates → **Background features** has a switch for each of these:

- Wired headphones turn Bluetooth off (and back on when you unplug)
- Keep the screen on for books and video (Cool Reader, VLC, Recorder)
- Scheduled power on / off (switching it off keeps your times)
- Battery time left on the lockscreen
- Charger voltage warning

Also:

- **Charging current limit**: Settings → Battery → Charging current limit (no limit, 500 mA,
  1 A, 1.5 A).
- **Boot screen name**: Settings → Display → Boot screen name. Your name, drawn into the boot
  animation.
- **File transfer by default**: Settings → Storage → Show files to a PC when plugged in.
- **Add your own app to More**: an app can put a row on the More page with one intent filter.
  See [CONTRIBUTING.md](CONTRIBUTING.md).
</details>

---

## Build it yourself

Two commands, once you have Docker, about 60 GB of disk and TIMMKOO's **T-ROM V2.3** zip
(their Android 5.0 package for the Q5, from timmkoo.de; the MediaTek drivers come from it):

```bash
mkdir bidhata && cd bidhata
curl -fsSLO https://raw.githubusercontent.com/bidhata/Bidhata-Q5/main/tools/setup.sh
bash setup.sh ~/Downloads/T-ROM_V.2.3_without_Flashtool.zip   # sync, patch, drivers, apps
device/timmkoo/q5/tools/build.sh                                # boot.img + system.img
```

<details>
<summary><b>What's in the tree</b></summary>

The build runs in a small Ubuntu 14.04 container, the host LineageOS cm-13.0 expects, so your
own machine stays untouched. The patches in `patches/` are plain `git diff`s:

- `patches/system/bt`: LDAC (with adaptive bitrate), AAC and SBC XQ in bluedroid.
- `patches/frameworks/base`: scheduled power-on, USB file transfer by default, finer volume,
  a SystemUI touch fix.
- `patches/frameworks/av`: the system-wide Bidhata EQ.
- `patches/packages/apps/FMRadio`: FM radio for this kernel and audio driver.
- `patches/system/core`: init fixes for this board.
- `player/`, `engine/`: Bidhata Player and its Rust engine bridge. `tts/`: Bidhata Voice.
- `apps/BidhataLauncher`: home, lockscreen, Settings hub, setup wizard, charger guard.

Want to change the home screen or add a feature? [CONTRIBUTING.md](CONTRIBUTING.md) has a
two-minute edit, push, reboot loop that doesn't need a full build. Every push and pull request
is checked automatically, and releases are built from tags ([docs/RELEASING.md](docs/RELEASING.md)).
</details>

---

## Thanks

Bidhata-Q5 stands on a lot of other people's work. Thank you to:

**The system**
- **LineageOS** (cm-13.0) and the **Android Open Source Project**, which all of this sits on.
- **TheMuppets** and the Android One (sprout) maintainers, for the MT6582 pieces.
- **TIMMKOO**, for the player and their T-ROM package the drivers and kernel come from.
- **TWRP** (TeamWin), for the recovery.
- **mtkclient** by Bjoern Kerler, which makes installing possible at all, and **Zadig / libwdi**
  by Pete Batard for the USB driver.
- **Innioasis Updater CE**, the community tool that gets Innioasis and TIMMKOO players back to
  official firmware ([guide](https://innioasis.app/guide.html#platform)).

**The sound**
- **AutoEQ** by Jaakko Pasanen, for the headphone measurements and corrections.
- **libldac** (Sony, Apache 2.0) for LDAC, and the **Fraunhofer FDK AAC** encoder in Android.

**The look**
- **GNOME** and its app authors for the icons (CC-BY-SA 3.0 / their own licences; details in
  `apps/BidhataLauncher/ICONS.md`).
- **Mozilla**, for the root certificate list that lets a 2015 Android talk to today's web.

**Bidhata Player** (the music app built into the ROM)
- **Flick** by Moss Apps (MIT), whose Rust audio engine plays every note: decoding, gapless,
  EQ, crossfeed, crossfade, ReplayGain, the visualizer and the tag tools.
- **Symphonia**, **lofty**, **rubato**, **SoundTouch**, **WavPack**, **Opus**, **oboe/cpal** and the
  other crates and libraries Flick builds on, each under its own licence.
- **libmdbx** and **Isar Community**, from the Flick port work.
- **Material Design icons** (Google, Apache 2.0) for the player's controls.
- **LRCLib** for synced lyrics; **MusicBrainz** with the **Cover Art Archive**, the **iTunes Search
  API** and **Deezer** for album covers; **Last.fm** and **ListenBrainz** for scrobbling. All of
  these are optional and only used when you switch them on.

**Bidhata Voice** (the text-to-speech engine built into the ROM)
- **sherpa-onnx** by the k2-fsa project (Apache 2.0), which runs the voices, with **ONNX Runtime**
  (Microsoft, MIT) and **espeak-ng** (GPL-3.0) for pronunciation.
- **Piper** and **Mimic 3** (Michael Hansen, Mycroft AI) for the voice models, trained on the
  **OpenSLR 37 / Google** and **CMU Indic** Bengali recordings, **IIT Madras Indic TTS** (Hindi) and
  the **Lessac / Blizzard 2013** corpus (English). The voice packs live on the SD card, under
  their own licences (`tts/NOTICE.md`).
- **Microsoft**, for the neural voices of Edge's "Read aloud", which Bidhata Voice uses online
  when connected (an unofficial free service that may change; the text being read is sent to
  Microsoft while this is on, and it can be switched off). And **edge-tts** by rany2 (LGPL-3.0),
  whose work showed how that service is spoken to: our Java client follows it, and its token
  routine is a translation of edge-tts's `drm.py` (`tts/NOTICE.md`).

**The apps that make it a complete player**
- **VLC** (VideoLAN), **Cool Reader** (Vadim Lopatin and contributors),
  **KOReader** (the KOReader community, for PDFs),
  **Simple Keyboard** (rkkr and contributors), **Material Files** (Hai Zhang),
  **Markor** (Gregor Santner), **F-Droid**, and **Calculator++** (Sergey Solovyev).

And the people who tear these cheap players apart and write it up. You know who you are.

## Licence

My own code in this tree is Apache 2.0 (see [LICENSE](LICENSE)). Everything else keeps its own
licence. Bidhata Voice includes sherpa-onnx (Apache 2.0),
ONNX Runtime (MIT) and espeak-ng (GPL-3.0), and can use Microsoft's online voices; details in `tts/NOTICE.md`. Bidhata Player's engine includes Flick (MIT),
Symphonia (MPL-2.0) and SoundTouch (LGPL-2.1, statically linked; everything needed to rebuild and
relink it is in this repo): see [player/NOTICE.md](player/NOTICE.md). Proprietary
MediaTek files and third-party APKs are not in this repo: `extract-files.sh` takes the drivers
from TIMMKOO's T-ROM package and `tools/fetch-apps.sh` downloads the apps from their official
sources.

---

<h2 align="center">Your drawer DAP deserves a second life</h2>

<p align="center">
Somewhere a Q5 is sitting in a drawer with a flat battery and a 2014 Android.<br>
It doesn't have to stay there.
</p>

### What's next

The Q5 comes first, and it keeps getting better until it's the best little DAP it can be.
Your bug reports decide what gets fixed next: an
[issue](https://github.com/bidhata/Bidhata-Q5/issues) with a log is worth more than a hundred
"works for me". Other cheap players may follow one day.

### Support the work

Every build here was flashed on a real player, got stuck on the logo, got rescued, and was
flashed again. Your support pays for the next cheap player to rescue and the hours spent inside
its firmware.

<p align="center">
  <a href="https://github.com/sponsors/bidhata?frequency=one-time&sponsor=bidhata"><img src="https://img.shields.io/badge/Sponsor%20on%20GitHub-%E2%9D%A4-ea4aaa?style=for-the-badge&logo=githubsponsors&logoColor=white" alt="Sponsor on GitHub"></a>
</p>

| | |
|---|---|
| **GitHub Sponsors** | [github.com/sponsors/bidhata](https://github.com/sponsors/bidhata?frequency=one-time&sponsor=bidhata) |
| **PayPal** | bidhata@gmail.com |
| **USDT (BEP20)** | `0xcb6989985389f0a983bb20582d97e665128735e1` |

### Who made this

**Krish Paul**: not a phone company, just someone who can't leave a cheap gadget alone.
[me@krishnendu.com](mailto:me@krishnendu.com) · [@bidhata](https://github.com/bidhata)

<p align="center"><sub>Made with patience, a soldering-iron level of stubbornness and a lot of reboots.<br>
If it brought your Q5 back to life, star the repo. It takes one second and it really helps.</sub></p>
