//! 电量状态（「仅充电时自动备份」）。
//!
//! Android 走 `NativePaths.isCharging()`；拿不到状态一律按「未充电」处理，
//! 与 Kotlin `BackupManager.isCharging` 一致——宁可这次不备份。

/// 当前是否正在充电；失败返回 `false`。
pub fn is_charging() -> bool {
    is_charging_impl()
}

#[cfg(target_os = "android")]
fn is_charging_impl() -> bool {
    let Some(vm) = crate::java_vm() else {
        return false;
    };
    let Ok(mut env) = vm.attach_current_thread() else {
        return false;
    };
    let Ok(cls) = env.find_class("dev/dioxus/main/NativePaths") else {
        let _ = env.exception_clear();
        return false;
    };
    match env.call_static_method(cls, "isCharging", "()Z", &[]) {
        Ok(value) => value.z().unwrap_or(false),
        Err(error) => {
            log::warn!("isCharging failed: {error}");
            let _ = env.exception_clear();
            false
        }
    }
}

#[cfg(not(target_os = "android"))]
fn is_charging_impl() -> bool {
    false
}
