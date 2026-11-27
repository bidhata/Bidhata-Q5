//! Bidhata-Q5: Java <-> Flick audio engine.
//!
//! Plain JNI on raw `jni::sys` calls, so this file does not move with the jni crate's API.
//! Everything returns quickly: the engine runs on its own threads, Java polls for events.

#![cfg(target_os = "android")]

use jni::sys::{jboolean, jclass, jdouble, jdoubleArray, jfloat, jobject, jsize, jstring, JNIEnv, JNI_FALSE, JNI_TRUE};
use rust_lib_flick_player::api::audio_api as api;
use std::ffi::c_void;
use std::sync::OnceLock;

static CONTEXT: OnceLock<usize> = OnceLock::new();

/// Runs one JNI call; a panic becomes a null/false/zero result (and a log line) instead of
/// unwinding into Java or aborting the process. Only used for JNI return types, for which the
/// all-zero value is valid (null pointers, false, 0).
pub(crate) fn guard<R>(name: &str, f: impl FnOnce() -> R) -> R {
    match std::panic::catch_unwind(std::panic::AssertUnwindSafe(f)) {
        Ok(v) => v,
        Err(_) => {
            log::error!("[bidhata] {} failed (engine panic); returning no result", name);
            unsafe { std::mem::zeroed() }
        }
    }
}

// `env` is passed in by name: a macro's own identifiers are invisible to the body (hygiene)
macro_rules! export {
    ($name:ident ( $env:ident $(, $arg:ident : $ty:ty)* ) -> $ret:ty $body:block) => {
        #[no_mangle]
        pub unsafe extern "system" fn $name($env: *mut JNIEnv, _c: jclass, $($arg: $ty),*) -> $ret {
            let _ = &$env;
            crate::guard(stringify!($name), || $body)
        }
    };
}

mod extra;

// Strings cross as UTF-16: JNI's "UTF" calls use modified UTF-8, which mangles emoji, and
// downloaded music is full of them.
pub(crate) unsafe fn jstr(env: *mut JNIEnv, s: jstring) -> Option<String> {
    if s.is_null() {
        return None;
    }
    let f = &**env;
    let len = (f.v1_1.GetStringLength)(env, s) as usize;
    let p = (f.v1_1.GetStringChars)(env, s, std::ptr::null_mut());
    if p.is_null() {
        return None;
    }
    let out = String::from_utf16_lossy(std::slice::from_raw_parts(p, len));
    (f.v1_1.ReleaseStringChars)(env, s, p);
    Some(out)
}

pub(crate) unsafe fn new_jstr(env: *mut JNIEnv, s: &str) -> jstring {
    let u: Vec<u16> = s.encode_utf16().collect();
    ((**env).v1_1.NewString)(env, u.as_ptr(), u.len() as jsize)
}

/// null on success, else the error text (what Java shows or logs)
pub(crate) unsafe fn result(env: *mut JNIEnv, r: Result<(), String>) -> jstring {
    match r {
        Ok(()) => std::ptr::null_mut(),
        Err(e) => new_jstr(env, &e),
    }
}

/// Hand the application context to the engine (device detection, USB, AudioTrack).
#[no_mangle]
pub unsafe extern "system" fn Java_org_bidhata_player_Engine_nativeInit(
    env: *mut JNIEnv,
    _cls: jclass,
    context: jobject,
) -> jboolean {
    crate::guard("Java_org_bidhata_player_Engine_nativeInit", || {
    if CONTEXT.get().is_none() {
        let f = &**env;
        let mut vm: *mut jni::sys::JavaVM = std::ptr::null_mut();
        if (f.v1_1.GetJavaVM)(env, &mut vm) != 0 || vm.is_null() {
            return JNI_FALSE;
        }
        let global = (f.v1_1.NewGlobalRef)(env, context);
        if global.is_null() {
            return JNI_FALSE;
        }
        ndk_context::initialize_android_context(vm as *mut c_void, global as *mut c_void);
        let _ = CONTEXT.set(global as usize);
        detect_device(env, context);
        // The engine's "pending volume" starts as 0.0 rather than "none", so the very first
        // output stream would play silently until someone sets a volume (Flick's app always
        // does). Start at full scale.
        let _ = api::audio_set_volume(1.0);
    }
    if api::audio_is_initialized() {
        return JNI_TRUE;
    }
    match api::audio_init() {
        Ok(()) => JNI_TRUE,
        Err(e) => {
            log::error!("[bidhata] audio_init: {}", e);
            JNI_FALSE
        }
    }
    })
}

/// The engine picks output strategies from a cached device profile (what Flick's own init does).
unsafe fn detect_device(env: *mut JNIEnv, context: jobject) {
    let mut unowned = jni::EnvUnowned::from_raw(env);
    unowned
        .with_env(|env| -> jni::errors::Result<()> {
            use rust_lib_flick_player::audio::device;
            let context = jni::objects::JObject::from_raw(env, context);
            match device::detect_android_device_profile(env, &context) {
                Ok(profile) => device::cache_android_device_profile(profile),
                Err(e) => log::warn!("[bidhata] device profile: {}", e),
            }
            Ok(())
        })
        .resolve::<jni::errors::ThrowRuntimeExAndDefault>();
}

#[no_mangle]
pub unsafe extern "system" fn Java_org_bidhata_player_Engine_play(env: *mut JNIEnv, _c: jclass, path: jstring) -> jstring {
    crate::guard("Java_org_bidhata_player_Engine_play", || {
    match jstr(env, path) {
        Some(p) => result(env, api::audio_play(p, None, None).map(|_| ())),
        None => new_jstr(env, "no path"),
    }
    })
}

/// Gapless: decode the next file ahead so it starts the moment this one ends.
/// The engine only joins tracks that share the stream's sample rate; it skips others without an
/// error. Report that as "not queued", so Java starts that track itself when this one ends.
#[no_mangle]
pub unsafe extern "system" fn Java_org_bidhata_player_Engine_queueNext(env: *mut JNIEnv, _c: jclass, path: jstring) -> jstring {
    crate::guard("Java_org_bidhata_player_Engine_queueNext", || {
    let Some(p) = jstr(env, path) else { return new_jstr(env, "no path") };
    match api::audio_queue_next(p, None, None) {
        Ok(()) if api::audio_has_queued_next() => std::ptr::null_mut(),
        Ok(()) => new_jstr(env, "not queued"),
        Err(e) => new_jstr(env, &e),
    }
    })
}

#[no_mangle]
pub unsafe extern "system" fn Java_org_bidhata_player_Engine_pause(env: *mut JNIEnv, _c: jclass) -> jstring {
    crate::guard("Java_org_bidhata_player_Engine_pause", || {
    result(env, api::audio_pause())
    })
}

#[no_mangle]
pub unsafe extern "system" fn Java_org_bidhata_player_Engine_resume(env: *mut JNIEnv, _c: jclass) -> jstring {
    crate::guard("Java_org_bidhata_player_Engine_resume", || {
    result(env, api::audio_resume())
    })
}

#[no_mangle]
pub unsafe extern "system" fn Java_org_bidhata_player_Engine_stop(env: *mut JNIEnv, _c: jclass) -> jstring {
    crate::guard("Java_org_bidhata_player_Engine_stop", || {
    result(env, api::audio_stop())
    })
}

#[no_mangle]
pub unsafe extern "system" fn Java_org_bidhata_player_Engine_seek(env: *mut JNIEnv, _c: jclass, secs: jdouble) -> jstring {
    crate::guard("Java_org_bidhata_player_Engine_seek", || {
    result(env, api::audio_seek(secs))
    })
}

#[no_mangle]
pub unsafe extern "system" fn Java_org_bidhata_player_Engine_setVolume(env: *mut JNIEnv, _c: jclass, v: jfloat) -> jstring {
    crate::guard("Java_org_bidhata_player_Engine_setVolume", || {
    result(env, api::audio_set_volume(v))
    })
}

/// "idle" | "playing" | "paused" | "buffering" | "crossfading" | "stopped"
#[no_mangle]
pub unsafe extern "system" fn Java_org_bidhata_player_Engine_state(env: *mut JNIEnv, _c: jclass) -> jstring {
    crate::guard("Java_org_bidhata_player_Engine_state", || {
    new_jstr(env, &api::audio_get_state())
    })
}

/// {position, duration (-1 if unknown), buffer level} or null when nothing is loaded
#[no_mangle]
pub unsafe extern "system" fn Java_org_bidhata_player_Engine_progress(env: *mut JNIEnv, _c: jclass) -> jdoubleArray {
    crate::guard("Java_org_bidhata_player_Engine_progress", || {
    let Some(p) = api::audio_get_progress() else { return std::ptr::null_mut() };
    let v = [p.position_secs, p.duration_secs.unwrap_or(-1.0), p.buffer_level as f64];
    let f = &**env;
    let arr = (f.v1_1.NewDoubleArray)(env, v.len() as jsize);
    if !arr.is_null() {
        (f.v1_1.SetDoubleArrayRegion)(env, arr, 0, v.len() as jsize, v.as_ptr());
    }
    arr
    })
}

/// One pending event as tab-separated text, or null:
///   state <s> | ended <path> | next_ready <path> | crossfade <from> <to> | error <message>
/// (tabs, because paths may contain ':'). Progress events are dropped: Java asks progress().
#[no_mangle]
pub unsafe extern "system" fn Java_org_bidhata_player_Engine_pollEvent(env: *mut JNIEnv, _c: jclass) -> jstring {
    crate::guard("Java_org_bidhata_player_Engine_pollEvent", || {
    loop {
        let Some(ev) = api::audio_poll_event() else { return std::ptr::null_mut() };
        let s = match ev {
            api::AudioEventType::StateChanged { state } => format!("state\t{}", state),
            api::AudioEventType::TrackEnded { source, .. } => format!("ended\t{}", source.path),
            api::AudioEventType::NextTrackReady { source } => format!("next_ready\t{}", source.path),
            api::AudioEventType::Error { message } => format!("error\t{}", message),
            api::AudioEventType::CrossfadeStarted { from, to } => format!("crossfade\t{}\t{}", from.path, to.path),
            api::AudioEventType::Progress { .. } => continue,
        };
        return new_jstr(env, &s);
    }
    })
}
