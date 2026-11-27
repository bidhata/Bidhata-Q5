//! Bidhata-Q5: the rest of Flick's engine for the player's features — DSP (EQ, crossfeed,
//! crossfade, ReplayGain, compressor, limiter, speed, 432 Hz, pitch), CUE ranges, tags,
//! covers, lyrics, loudness analysis, the visualizer and the deep scanner.
//! Structured results go to Java as JSON text; arrays as primitive arrays.

use crate::{jstr, new_jstr, result};
use jni::sys::{jboolean, jbyteArray, jclass, jdouble, jdoubleArray, jfloat, jfloatArray, jint, jintArray, jsize, jstring, JNIEnv, JNI_TRUE};
use rust_lib_flick_player::api::{audio_analysis, audio_api as api, metadata_editor, replaygain, scanner, visualizer_api};
use rust_lib_flick_player::audio::equalizer::{EqBandSpec, EqBandType};
use serde_json::{json, Value};

unsafe fn floats(env: *mut JNIEnv, a: jfloatArray) -> Vec<f32> {
    if a.is_null() { return Vec::new(); }
    let f = &**env;
    let n = (f.v1_1.GetArrayLength)(env, a) as usize;
    let mut v = vec![0f32; n];
    (f.v1_1.GetFloatArrayRegion)(env, a, 0, n as jsize, v.as_mut_ptr());
    v
}

unsafe fn ints(env: *mut JNIEnv, a: jintArray) -> Vec<i32> {
    if a.is_null() { return Vec::new(); }
    let f = &**env;
    let n = (f.v1_1.GetArrayLength)(env, a) as usize;
    let mut v = vec![0i32; n];
    (f.v1_1.GetIntArrayRegion)(env, a, 0, n as jsize, v.as_mut_ptr());
    v
}

unsafe fn new_floats(env: *mut JNIEnv, v: &[f32]) -> jfloatArray {
    let f = &**env;
    let a = (f.v1_1.NewFloatArray)(env, v.len() as jsize);
    if !a.is_null() { (f.v1_1.SetFloatArrayRegion)(env, a, 0, v.len() as jsize, v.as_ptr()); }
    a
}

unsafe fn new_doubles(env: *mut JNIEnv, v: &[f64]) -> jdoubleArray {
    let f = &**env;
    let a = (f.v1_1.NewDoubleArray)(env, v.len() as jsize);
    if !a.is_null() { (f.v1_1.SetDoubleArrayRegion)(env, a, 0, v.len() as jsize, v.as_ptr()); }
    a
}

unsafe fn new_bytes(env: *mut JNIEnv, v: &[u8]) -> jbyteArray {
    let f = &**env;
    let a = (f.v1_1.NewByteArray)(env, v.len() as jsize);
    if !a.is_null() { (f.v1_1.SetByteArrayRegion)(env, a, 0, v.len() as jsize, v.as_ptr() as *const i8); }
    a
}

unsafe fn json_out(env: *mut JNIEnv, v: Option<Value>) -> jstring {
    match v { Some(v) => new_jstr(env, &v.to_string()), None => std::ptr::null_mut() }
}

// `env` is passed in by name: a macro's own identifiers are invisible to the body (hygiene)
macro_rules! export {
    ($name:ident ( $env:ident $(, $arg:ident : $ty:ty)* ) -> $ret:ty $body:block) => {
        #[no_mangle]
        pub unsafe extern "system" fn $name($env: *mut JNIEnv, _c: jclass, $($arg: $ty),*) -> $ret {
            let _ = &$env;
            $body
        }
    };
}

// ---- DSP ---------------------------------------------------------------------------------

/// types: 0 peaking, 1 low shelf, 2 high shelf, 3 low pass, 4 high pass, 5 band pass, 6 notch
export!(Java_org_bidhata_player_Engine_setEqualizer(env, enabled: jboolean, preamp_db: jfloat,
        types: jintArray, freqs: jfloatArray, gains: jfloatArray, qs: jfloatArray) -> jstring {
    let (t, f, g, q) = (ints(env, types), floats(env, freqs), floats(env, gains), floats(env, qs));
    let n = t.len().min(f.len()).min(g.len()).min(q.len());
    let specs: Vec<EqBandSpec> = (0..n).map(|i| EqBandSpec {
        band_type: match t[i] {
            1 => EqBandType::LowShelf, 2 => EqBandType::HighShelf, 3 => EqBandType::LowPass,
            4 => EqBandType::HighPass, 5 => EqBandType::BandPass, 6 => EqBandType::Notch,
            _ => EqBandType::Peaking,
        },
        freq_hz: f[i], gain_db: g[i], q: q[i],
    }).collect();
    result(env, api::audio_set_equalizer(enabled == JNI_TRUE, preamp_db, specs))
});

/// 0 off, 1 default, 2 crossfeed (strong), 3 easy
export!(Java_org_bidhata_player_Engine_setCrossfeed(env, level: jint) -> jstring {
    result(env, api::audio_set_crossfeed(level.clamp(0, 3) as u8))
});

export!(Java_org_bidhata_player_Engine_setCrossfade(env, enabled: jboolean, secs: jfloat) -> jstring {
    result(env, api::audio_set_crossfade(enabled == JNI_TRUE, secs))
});

/// 0 equal power, 1 linear, 2 square root, 3 S-curve
export!(Java_org_bidhata_player_Engine_setCrossfadeCurve(env, curve: jint) -> jstring {
    let c = match curve { 1 => api::CrossfadeCurveType::Linear, 2 => api::CrossfadeCurveType::SquareRoot,
                          3 => api::CrossfadeCurveType::SCurve, _ => api::CrossfadeCurveType::EqualPower };
    result(env, api::audio_set_crossfade_curve(c))
});

/// Gain for the playing track; setReplayGainNext is stamped on the next (gapless) track.
export!(Java_org_bidhata_player_Engine_setReplayGain(env, db: jfloat) -> jstring { result(env, api::audio_set_replaygain(db)) });
export!(Java_org_bidhata_player_Engine_setReplayGainNext(env, db: jfloat) -> jstring { result(env, api::audio_set_replaygain_default(db)) });

export!(Java_org_bidhata_player_Engine_setCompressor(env, enabled: jboolean, threshold_db: jfloat, ratio: jfloat,
        attack_ms: jfloat, release_ms: jfloat, makeup_db: jfloat) -> jstring {
    result(env, api::audio_set_compressor(enabled == JNI_TRUE, threshold_db, ratio, attack_ms, release_ms, makeup_db))
});

export!(Java_org_bidhata_player_Engine_setLimiter(env, enabled: jboolean, input_gain_db: jfloat, ceiling_db: jfloat,
        release_ms: jfloat) -> jstring {
    result(env, api::audio_set_limiter(enabled == JNI_TRUE, input_gain_db, ceiling_db, release_ms))
});

/// 0.5 .. 2.0; pitch moves with speed
export!(Java_org_bidhata_player_Engine_setSpeed(env, speed: jfloat) -> jstring { result(env, api::audio_set_playback_speed(speed)) });
export!(Java_org_bidhata_player_Engine_set432Hz(env, on: jboolean) -> jstring { api::audio_set_432hz_tuning_enabled(on == JNI_TRUE); std::ptr::null_mut() });
/// -12 .. 12 semitones, tempo kept (heavy on this CPU)
export!(Java_org_bidhata_player_Engine_setPitch(env, semitones: jfloat) -> jstring { result(env, api::audio_set_pitch_shift_semitones(semitones)) });

// ---- CUE ranges ----------------------------------------------------------------------------

/// Play part of a file (CUE track). end < 0 = to the end of the file.
export!(Java_org_bidhata_player_Engine_playRange(env, path: jstring, start: jdouble, end: jdouble) -> jstring {
    match jstr(env, path) {
        Some(p) => result(env, api::audio_play(p, Some(start), if end < 0.0 { None } else { Some(end) }).map(|_| ())),
        None => new_jstr(env, "no path"),
    }
});

export!(Java_org_bidhata_player_Engine_queueNextRange(env, path: jstring, start: jdouble, end: jdouble) -> jstring {
    let Some(p) = jstr(env, path) else { return new_jstr(env, "no path") };
    match api::audio_queue_next(p, Some(start), if end < 0.0 { None } else { Some(end) }) {
        Ok(()) if api::audio_has_queued_next() => std::ptr::null_mut(),
        Ok(()) => new_jstr(env, "not queued"),
        Err(e) => new_jstr(env, &e),
    }
});

// ---- tags, covers, lyrics ------------------------------------------------------------------

fn meta_json(m: &scanner::AudioFileMetadata) -> Value {
    json!({
        "path": m.path, "title": m.title, "artist": m.artist, "album": m.album,
        "durationMs": m.duration_ms, "format": m.format, "lastModified": m.last_modified,
        "bitDepth": m.bit_depth, "sampleRate": m.sample_rate, "bitrate": m.bitrate,
        "track": m.track_number, "trackTotal": m.track_total, "disc": m.disc_number, "discTotal": m.disc_total,
        "genre": m.genre, "year": m.year, "fileSize": m.file_size,
        "rgTrackGain": m.replaygain_track_gain, "rgTrackPeak": m.replaygain_track_peak,
        "rgAlbumGain": m.replaygain_album_gain, "rgAlbumPeak": m.replaygain_album_peak,
    })
}

/// Tags and audio format of one file as JSON (keys as in meta_json), or null.
export!(Java_org_bidhata_player_Engine_fileMetadata(env, path: jstring) -> jstring {
    let Some(p) = jstr(env, path) else { return std::ptr::null_mut() };
    json_out(env, scanner::extract_file_metadata(p).map(|m| meta_json(&m)))
});

/// Deep scan of a folder tree: {"files":[meta...], "deleted":[...], "total":n}. Slow: background only.
export!(Java_org_bidhata_player_Engine_scanFolder(env, root: jstring, filter_non_music: jboolean) -> jstring {
    let Some(r) = jstr(env, root) else { return std::ptr::null_mut() };
    let opts = scanner::ScanOptions { filter_non_music_files_and_folders: filter_non_music == JNI_TRUE, force_full_rescan: true };
    let res = scanner::scan_root_dir(r, std::collections::HashMap::new(), opts);
    let files: Vec<Value> = res.new_or_modified.iter().map(meta_json).collect();
    json_out(env, Some(json!({ "files": files, "deleted": res.deleted_paths, "total": res.total_files })))
});

/// The file's own embedded cover (JPEG/PNG bytes) or null.
export!(Java_org_bidhata_player_Engine_embeddedCover(env, path: jstring) -> jbyteArray {
    let Some(p) = jstr(env, path) else { return std::ptr::null_mut() };
    match scanner::extract_embedded_artwork(p) { Some(b) => new_bytes(env, &b), None => std::ptr::null_mut() }
});

/// Editable tags as JSON (title, artist, album, album_artist, genre, year, track_number,
/// disc_number, date, copyright, label, comment) or {"error": "..."}.
export!(Java_org_bidhata_player_Engine_readTags(env, path: jstring) -> jstring {
    let Some(p) = jstr(env, path) else { return std::ptr::null_mut() };
    let v = match metadata_editor::read_tags(p) {
        Ok(t) => serde_json::to_value(t).unwrap_or(Value::Null),
        Err(e) => json!({ "error": e }),
    };
    json_out(env, Some(v))
});

/// Write tags (same keys as readTags; missing keys are left as they are). null = ok, else error.
export!(Java_org_bidhata_player_Engine_writeTags(env, path: jstring, fields_json: jstring) -> jstring {
    let (Some(p), Some(j)) = (jstr(env, path), jstr(env, fields_json)) else { return new_jstr(env, "bad arguments") };
    let fields: metadata_editor::TagEditFields = match serde_json::from_str(&j) {
        Ok(f) => f,
        Err(e) => return new_jstr(env, &format!("bad fields: {e}")),
    };
    // the engine reports some failures inside an Ok(result) with success = false
    match metadata_editor::write_tags(p, fields) {
        Ok(r) if r.success => std::ptr::null_mut(),
        Ok(r) => new_jstr(env, &r.error.unwrap_or_else(|| "could not write tags".into())),
        Err(e) => new_jstr(env, &e),
    }
});

/// ReplayGain tags {trackGain, trackPeak, albumGain, albumPeak}; NaN where missing; null if unreadable.
export!(Java_org_bidhata_player_Engine_readReplayGain(env, path: jstring) -> jdoubleArray {
    let Some(p) = jstr(env, path) else { return std::ptr::null_mut() };
    match replaygain::read_replaygain_tags(p) {
        Some(r) => new_doubles(env, &[r.track_gain_db.unwrap_or(f64::NAN), r.track_peak.unwrap_or(f64::NAN),
                                      r.album_gain_db.unwrap_or(f64::NAN), r.album_peak.unwrap_or(f64::NAN)]),
        None => std::ptr::null_mut(),
    }
});

/// Write ReplayGain tags; NaN = leave out. null = ok, else error.
export!(Java_org_bidhata_player_Engine_writeReplayGain(env, path: jstring, values: jdoubleArray) -> jstring {
    let Some(p) = jstr(env, path) else { return new_jstr(env, "no path") };
    let f = &**env;
    let mut v = [f64::NAN; 4];
    if !values.is_null() && (f.v1_1.GetArrayLength)(env, values) >= 4 {
        (f.v1_1.GetDoubleArrayRegion)(env, values, 0, 4, v.as_mut_ptr());
    }
    let o = |x: f64| if x.is_nan() { None } else { Some(x) };
    result(env, replaygain::write_replaygain_tags(p, replaygain::ReplayGainTagFields {
        track_gain_db: o(v[0]), track_peak: o(v[1]), album_gain_db: o(v[2]), album_peak: o(v[3]),
    }))
});

/// Embedded lyrics text (unsynced USLT, or LRC-formatted text when the tag holds it), or null.
export!(Java_org_bidhata_player_Engine_embeddedLyrics(env, path: jstring) -> jstring {
    use lofty::prelude::*;
    let Some(p) = jstr(env, path) else { return std::ptr::null_mut() };
    let opts = lofty::config::ParseOptions::new().read_cover_art(false);
    let Ok(probe) = lofty::probe::Probe::open(&p) else { return std::ptr::null_mut() };
    let Ok(file) = probe.options(opts).read() else { return std::ptr::null_mut() };
    for tag in file.tags() {
        if let Some(l) = tag.get_string(ItemKey::Lyrics) {
            if !l.trim().is_empty() { return new_jstr(env, l); }
        }
    }
    std::ptr::null_mut()
});

// ---- analysis and visualizer -----------------------------------------------------------------

/// Full decode of one file: {"lufs","truePeakDb","dr","lra","clipping","peaks":[...]} or null.
/// Slow (a whole decode): background thread only.
export!(Java_org_bidhata_player_Engine_analyze(env, path: jstring, peak_buckets: jint) -> jstring {
    let Some(p) = jstr(env, path) else { return std::ptr::null_mut() };
    json_out(env, audio_analysis::analyze_audio_file(p, peak_buckets.max(0) as u32).map(|a| json!({
        "lufs": a.lufs, "truePeakDb": a.true_peak_db, "dr": a.dr, "lra": a.lra,
        "clipping": a.clipping, "peaks": a.peaks,
    })))
});

/// Turn the spectrum tap on only while a visualizer is on screen.
export!(Java_org_bidhata_player_Engine_visualizerActive(env, on: jboolean) -> jboolean {
    visualizer_api::visualizer_set_active(on == JNI_TRUE)
});

/// Latest spectrum bars (0..1) or null.
export!(Java_org_bidhata_player_Engine_visualizerBars(env) -> jfloatArray {
    match visualizer_api::visualizer_get_bars() { Some(b) => new_floats(env, &b.bars), None => std::ptr::null_mut() }
});
