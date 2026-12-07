//! 隐私空间截屏保护（Kotlin `SecureWindow` / FLAG_SECURE）。
//!
//! 解锁隐私记忆时开启，锁定或离开时关闭；桌面环境 no-op。

/// 切换当前窗口的 FLAG_SECURE。线程不敏感：Kotlin 侧会切回主线程。
pub fn set_secure(enabled: bool) {
    set_secure_impl(enabled);
}

#[cfg(target_os = "android")]
fn set_secure_impl(enabled: bool) {
    let Some(vm) = crate::java_vm() else {
        return;
    };
    let Ok(mut env) = vm.attach_current_thread() else {
        return;
    };
    let Ok(cls) = env.find_class("dev/dioxus/main/NativePaths") else {
        let _ = env.exception_clear();
        return;
    };
    match env.call_static_method(
        cls,
        "setSecureWindow",
        "(Z)V",
        &[jni::objects::JValue::Bool(enabled as jni::sys::jboolean)],
    ) {
        Ok(_) => {}
        Err(error) => {
            log::warn!("setSecureWindow failed: {error}");
            let _ = env.exception_clear();
        }
    }
}

#[cfg(not(target_os = "android"))]
fn set_secure_impl(_enabled: bool) {}
