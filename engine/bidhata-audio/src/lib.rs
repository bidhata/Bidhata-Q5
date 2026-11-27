//! Bidhata-Q5: Java <-> Flick audio engine.
//!
//! Plain JNI on raw `jni::sys` calls, so this file does not move with the jni crate's API.
//! Everything returns quickly: the engine runs on its own threads, Java polls for events.

#![cfg(target_os = "android")]

use jni::sys::{jboolean, jclass, jdouble, jdoubleArray, jfloat, jobject, jsize, jstring, JNIEnv, JNI_FALSE, JNI_TRUE};
use rust_lib_flick_player::api::audio_api as api;
use std::ffi::{c_void, CStr, CString};
use std::sync::OnceLock;

static CONTEXT: OnceLock<usize> = OnceLock::new();

unsafe fn jstr(env: *mut JNIEnv, s: jstring) -> Option<String> {
    if s.is_null() {
        return None;
    }
    let f = &**env;
    let p = (f.v1_1.GetStringUTFChars)(env, s, std::ptr::null_mut());
    if p.is_null() {
        return None;
    }
    let out = CStr::from_ptr(p).to_string_lossy().into_owned();
    (f.v1_1.ReleaseStringUTFChars)(env, s, p);
    Some(out)
}

unsafe fn new_jstr(env: *mut JNIEnv, s: &str) -> jstring {
    // modified UTF-8 cannot carry NUL; the engine's messages never contain one
    let c = CString::new(s.replace('\0', " ")).unwrap_or_default();
    ((**env).v1_1.NewStringUTF)(env, c.as_ptr())
}

/// null on success, else the error text (what Java shows or logs)
unsafe fn result(env: *mut JNIEnv, r: Result<(), String>) -> jstring {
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
}

#[no_mangle]
pub unsafe extern "system" fn Java_org_bidhata_player_Engine_play(env: *mut JNIEnv, _c: jclass, path: jstring) -> jstring {
    match jstr(env, path) {
        Some(p) => result(env, api::audio_play(p, None, None).map(|_| ())),
        None => new_jstr(env, "no path"),
    }
}

/// Gapless: decode the next file ahead so it starts the moment this one ends.
#[no_mangle]
pub unsafe extern "system" fn Java_org_bidhata_player_Engine_queueNext(env: *mut JNIEnv, _c: jclass, path: jstring) -> jstring {
    match jstr(env, path) {
        Some(p) => result(env, api::audio_queue_next(p, None, None)),
        None => new_jstr(env, "no path"),
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_org_bidhata_player_Engine_pause(env: *mut JNIEnv, _c: jclass) -> jstring {
    result(env, api::audio_pause())
}

#[no_mangle]
pub unsafe extern "system" fn Java_org_bidhata_player_Engine_resume(env: *mut JNIEnv, _c: jclass) -> jstring {
    result(env, api::audio_resume())
}

#[no_mangle]
pub unsafe extern "system" fn Java_org_bidhata_player_Engine_stop(env: *mut JNIEnv, _c: jclass) -> jstring {
    result(env, api::audio_stop())
}

#[no_mangle]
pub unsafe extern "system" fn Java_org_bidhata_player_Engine_seek(env: *mut JNIEnv, _c: jclass, secs: jdouble) -> jstring {
    result(env, api::audio_seek(secs))
}

#[no_mangle]
pub unsafe extern "system" fn Java_org_bidhata_player_Engine_setVolume(env: *mut JNIEnv, _c: jclass, v: jfloat) -> jstring {
    result(env, api::audio_set_volume(v))
}

/// "idle" | "playing" | "paused" | "buffering" | "crossfading" | "stopped"
#[no_mangle]
pub unsafe extern "system" fn Java_org_bidhata_player_Engine_state(env: *mut JNIEnv, _c: jclass) -> jstring {
    new_jstr(env, &api::audio_get_state())
}

/// {position, duration (-1 if unknown), buffer level} or null when nothing is loaded
#[no_mangle]
pub unsafe extern "system" fn Java_org_bidhata_player_Engine_progress(env: *mut JNIEnv, _c: jclass) -> jdoubleArray {
    let Some(p) = api::audio_get_progress() else { return std::ptr::null_mut() };
    let v = [p.position_secs, p.duration_secs.unwrap_or(-1.0), p.buffer_level as f64];
    let f = &**env;
    let arr = (f.v1_1.NewDoubleArray)(env, v.len() as jsize);
    if !arr.is_null() {
        (f.v1_1.SetDoubleArrayRegion)(env, arr, 0, v.len() as jsize, v.as_ptr());
    }
    arr
}

/// One pending event as text, or null: "state:<s>", "ended", "next_ready", "error:<msg>".
/// Progress events are dropped here; Java asks for progress() when it draws.
#[no_mangle]
pub unsafe extern "system" fn Java_org_bidhata_player_Engine_pollEvent(env: *mut JNIEnv, _c: jclass) -> jstring {
    loop {
        let Some(ev) = api::audio_poll_event() else { return std::ptr::null_mut() };
        let s = match ev {
            api::AudioEventType::StateChanged { state } => format!("state:{}", state),
            api::AudioEventType::TrackEnded { .. } => "ended".to_string(),
            api::AudioEventType::NextTrackReady { .. } => "next_ready".to_string(),
            api::AudioEventType::Error { message } => format!("error:{}", message),
            api::AudioEventType::CrossfadeStarted { .. } => "crossfade".to_string(),
            api::AudioEventType::Progress { .. } => continue,
        };
        return new_jstr(env, &s);
    }
}
