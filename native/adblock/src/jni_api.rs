//! JNI surface. Kotlin counterpart: `com.voluene.monobrowser.adblock.NativeAdblock`.
//!
//! Handles are `Box<MonoEngine>` raw pointers. The Kotlin wrapper guarantees `nativeFree` is never
//! called while another call on the same handle is in flight (read/write lock). `MonoEngine` is
//! `Send + Sync` (adblock built without `single-thread`), so concurrent `check` calls are fine.

use crate::engine::{MonoEngine, Verdict};
use jni::errors::ThrowRuntimeExAndDefault;
use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jint, jlong};
use jni::{Env, EnvUnowned};
use std::path::Path;

type JniResult<T> = Result<T, jni::errors::Error>;

fn engine_ref<'a>(handle: jlong) -> Option<&'a MonoEngine> {
    if handle == 0 {
        None
    } else {
        // SAFETY: handle was produced by `into_handle` and is kept alive by the Kotlin wrapper.
        Some(unsafe { &*(handle as *const MonoEngine) })
    }
}

fn into_handle(engine: MonoEngine) -> jlong {
    Box::into_raw(Box::new(engine)) as jlong
}

fn jstr(env: &Env<'_>, s: &JString<'_>) -> JniResult<String> {
    s.try_to_string(env)
}

fn split_lines(s: &str) -> Vec<&str> {
    s.split('\n').filter(|p| !p.is_empty()).collect()
}

/// Matches Kotlin `ResourceType.ordinal` order: DOCUMENT, SUBDOCUMENT, SCRIPT, STYLESHEET, IMAGE, MEDIA, FONT, XHR, OTHER.
fn request_type_from_ordinal(ordinal: jint) -> &'static str {
    match ordinal {
        0 => "document",
        1 => "sub_frame",
        2 => "script",
        3 => "stylesheet",
        4 => "image",
        5 => "media",
        6 => "font",
        7 => "xhr",
        _ => "other",
    }
}

/// One-time init: routes Rust `log` output to logcat (tag `MonoAdblock`).
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_voluene_monobrowser_adblock_NativeAdblock_nativeInit<'l>(
    _env: EnvUnowned<'l>,
    _class: JClass<'l>,
) {
    #[cfg(target_os = "android")]
    android_logger::init_once(
        android_logger::Config::default()
            .with_max_level(log::LevelFilter::Info)
            .with_tag("MonoAdblock"),
    );
}

/// Builds an engine from newline-separated list file paths. Returns 0 when no list could be read.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_voluene_monobrowser_adblock_NativeAdblock_nativeCreateFromFiles<'l>(
    mut env: EnvUnowned<'l>,
    _class: JClass<'l>,
    paths: JString<'l>,
) -> jlong {
    env.with_env(|env| -> JniResult<jlong> {
        let raw = jstr(env, &paths)?;
        let paths = split_lines(&raw);
        let (engine, loaded) = MonoEngine::from_files(&paths);
        log::info!("engine built from {loaded}/{} lists", paths.len());
        Ok(if loaded == 0 { 0 } else { into_handle(engine) })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

/// Loads a serialized engine; returns 0 when the file is missing, corrupt or from another version.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_voluene_monobrowser_adblock_NativeAdblock_nativeLoad<'l>(
    mut env: EnvUnowned<'l>,
    _class: JClass<'l>,
    path: JString<'l>,
) -> jlong {
    env.with_env(|env| -> JniResult<jlong> {
        let path = jstr(env, &path)?;
        Ok(match MonoEngine::load(Path::new(&path)) {
            Ok(e) => into_handle(e),
            Err(err) => {
                log::warn!("cache load failed: {err}");
                0
            }
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_voluene_monobrowser_adblock_NativeAdblock_nativeSave<'l>(
    mut env: EnvUnowned<'l>,
    _class: JClass<'l>,
    handle: jlong,
    path: JString<'l>,
) -> jboolean {
    env.with_env(|env| -> JniResult<jboolean> {
        let path = jstr(env, &path)?;
        Ok(match engine_ref(handle).map(|e| e.save(Path::new(&path))) {
            Some(Ok(())) => true,
            Some(Err(err)) => {
                log::warn!("cache save failed: {err}");
                false
            }
            None => false,
        })
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

/// `request_type_ordinal`: `ResourceType.ordinal` (0=document, 1=sub_frame, 2=script, 3=stylesheet,
/// 4=image, 5=media, 6=font, 7=xhr, 8=other).
///
/// Returns `null` to let the request through, `""` to block it, or a `data:<mime>;base64,<content>` URL
/// (a redirect resource) to answer it with.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_voluene_monobrowser_adblock_NativeAdblock_nativeCheck<'l>(
    mut env: EnvUnowned<'l>,
    _class: JClass<'l>,
    handle: jlong,
    url: JString<'l>,
    source_url: JString<'l>,
    request_type_ordinal: jint,
) -> JString<'l> {
    env.with_env(|env| -> JniResult<JString<'l>> {
        let Some(engine) = engine_ref(handle) else { return Ok(JString::null()) };
        let url = jstr(env, &url)?;
        let source = jstr(env, &source_url)?;
        let ty = request_type_from_ordinal(request_type_ordinal);
        match engine.verdict(&url, &source, ty) {
            Verdict::Allow => Ok(JString::null()),
            Verdict::Block => JString::from_str(env, ""),
            Verdict::Redirect(data_url) => JString::from_str(env, data_url),
        }
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

/// Combined document-start payload (`"<0|1>:<utf16_script_len>:<script><css>"`) in one pass.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_voluene_monobrowser_adblock_NativeAdblock_nativeCosmeticStart<'l>(
    mut env: EnvUnowned<'l>,
    _class: JClass<'l>,
    handle: jlong,
    page_url: JString<'l>,
) -> JString<'l> {
    env.with_env(|env| -> JniResult<JString<'l>> {
        let packed = match engine_ref(handle) {
            Some(e) => e.cosmetic_start(&jstr(env, &page_url)?).encode(),
            None => String::new(),
        };
        JString::from_str(env, packed)
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

/// Scriptlets (`##+js(...)`) for a page or frame URL as one JavaScript source ("" when none).
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_voluene_monobrowser_adblock_NativeAdblock_nativeInjectedScript<'l>(
    mut env: EnvUnowned<'l>,
    _class: JClass<'l>,
    handle: jlong,
    page_url: JString<'l>,
) -> JString<'l> {
    env.with_env(|env| -> JniResult<JString<'l>> {
        let script = match engine_ref(handle) {
            Some(e) => e.injected_script(&jstr(env, &page_url)?),
            None => String::new(),
        };
        JString::from_str(env, script)
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

/// Hostname-specific cosmetic CSS for a page URL ("" when none).
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_voluene_monobrowser_adblock_NativeAdblock_nativeCosmeticCss<'l>(
    mut env: EnvUnowned<'l>,
    _class: JClass<'l>,
    handle: jlong,
    page_url: JString<'l>,
) -> JString<'l> {
    env.with_env(|env| -> JniResult<JString<'l>> {
        let css = match engine_ref(handle) {
            Some(e) => e.cosmetic_css(&jstr(env, &page_url)?),
            None => String::new(),
        };
        JString::from_str(env, css)
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

/// Generic cosmetic CSS for the given classes / ids (each newline-separated).
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_voluene_monobrowser_adblock_NativeAdblock_nativeGenericCss<'l>(
    mut env: EnvUnowned<'l>,
    _class: JClass<'l>,
    handle: jlong,
    page_url: JString<'l>,
    classes: JString<'l>,
    ids: JString<'l>,
) -> JString<'l> {
    env.with_env(|env| -> JniResult<JString<'l>> {
        let css = match engine_ref(handle) {
            Some(e) => {
                let page = jstr(env, &page_url)?;
                let classes_raw = jstr(env, &classes)?;
                let ids_raw = jstr(env, &ids)?;
                let classes = split_lines(&classes_raw);
                let ids = split_lines(&ids_raw);
                e.generic_css(&page, &classes, &ids)
            }
            None => String::new(),
        };
        JString::from_str(env, css)
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_voluene_monobrowser_adblock_NativeAdblock_nativeFree<'l>(
    _env: EnvUnowned<'l>,
    _class: JClass<'l>,
    handle: jlong,
) {
    if handle != 0 {
        // SAFETY: see module docs; each handle is freed exactly once by the Kotlin wrapper.
        drop(unsafe { Box::from_raw(handle as *mut MonoEngine) });
    }
}
