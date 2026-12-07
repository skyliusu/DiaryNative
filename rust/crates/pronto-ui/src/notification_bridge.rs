//! 通知监听服务 → Rust Store 的同进程 JNI 桥。
//!
//! 通知服务不直接写 `command_queue.json`，而是把完整 Memory JSON 交给 Rust，
//! 由唯一的 [`crate::repository::FileRepository`] 入队，避免跨进程并发覆盖队列。

#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_NotificationMemoryBridge_enqueue(
    mut env: jni::JNIEnv,
    _this: jni::objects::JObject,
    payload: jni::objects::JString,
) -> jni::sys::jboolean {
    let Ok(raw) = env.get_string(&payload) else {
        return jni::sys::JNI_FALSE;
    };
    let text: String = raw.to_string_lossy().into_owned();
    let memory: pronto_core::model::Memory = match serde_json::from_str(&text) {
        Ok(memory) => memory,
        Err(error) => {
            #[cfg(target_os = "android")]
            log::warn!("notification memory parse failed: {error}");
            return jni::sys::JNI_FALSE;
        }
    };
    match crate::store::global().insert_checked(memory) {
        Ok(_) => jni::sys::JNI_TRUE,
        Err(error) => {
            #[cfg(target_os = "android")]
            log::warn!("notification memory enqueue rejected: {error}");
            jni::sys::JNI_FALSE
        }
    }
}
