//! 运行时私有目录（P1 边界冻结）。
//!
//! ## 为什么必须有这一层
//!
//! P1 之前 Rust 侧的私有文件全部写死成
//! `/data/user/0/com.diary.app.rs/files/...`（`app-rs` 的包名）。正式替换时
//! `applicationId` 要切回 `com.diary.app`，这些字面量会让所有导出/偏好/提醒
//! 文件继续读写旧包目录 —— 要么读不到，要么写到已经被卸载的目录。
//! 因此约定：**Rust 不再拼包名路径**，一律走 [`file`]，由 Kotlin 壳在启动
//! 最早期调用 [`set_files_dir`] 注入真实 `Context.filesDir`。
//!
//! ## 回退顺序
//!
//! 1. 已注入 `filesDir` → 直接用；
//! 2. 未注入且编译目标是 Android → 旧路径常量 [`LEGACY_FILES_DIR`]（过渡期
//!    保证 `app-rs` 的现有真机行为不变，正式包名切换前必须删掉）；
//! 3. 桌面 / 单测（非 Android）→ `%TEMP%/shiguang-rs/`，避免污染仓库。
//!
//! ## 数据库不在 filesDir
//!
//! Room 的库在 `<dataDir>/databases/shiguang.db`，比 filesDir 高一层。写权交接
//! （Phase 2）后由 Rust 打开时用 [`database_path`]，不要自己拼。

use std::path::{Path, PathBuf};
use std::sync::OnceLock;

/// 过渡期回退：P1 之前 `app-rs` 固定使用的私有目录。
///
/// 只在「Kotlin 还没注入」时生效，用来保住现网 `app-rs` 的真机行为；
/// 正式包名切回 `com.diary.app` 后这里必须删除（见 docs/rust/P1-boundary.md）。
pub const LEGACY_FILES_DIR: &str = "/data/user/0/com.diary.app.rs/files";

/// 桌面 / 单测的落盘子目录名（`%TEMP%/shiguang-rs`）。
const DESKTOP_SUBDIR: &str = "shiguang-rs";

static FILES_DIR: OnceLock<PathBuf> = OnceLock::new();

/// Kotlin 壳注入 `Context.filesDir`。重复调用返回 `false`（后者不覆盖前者）。
///
/// 传空串或相对路径会被拒绝，避免把文件写到进程当前目录。
pub fn set_files_dir(dir: impl Into<PathBuf>) -> bool {
    let dir = dir.into();
    if dir.as_os_str().is_empty() || !dir.is_absolute() {
        return false;
    }
    FILES_DIR.set(dir).is_ok()
}

/// 是否已经由 Kotlin 注入（探针用；未注入时 Android 上会退回旧常量）。
pub fn is_injected() -> bool {
    FILES_DIR.get().is_some()
}

/// 当前生效的私有目录；非 Android 且未注入时返回 `None`。
pub fn files_dir() -> Option<PathBuf> {
    FILES_DIR.get().cloned().or_else(default_files_dir)
}

fn default_files_dir() -> Option<PathBuf> {
    if cfg!(target_os = "android") {
        Some(PathBuf::from(LEGACY_FILES_DIR))
    } else {
        None
    }
}

/// 私有文件路径：`<filesDir>/<name>`。
///
/// `name` 只允许文件名，不允许嵌套路径（防止 `../` 逃出私有目录）。
/// 未注入的桌面 / 单测会落到 `%TEMP%/shiguang-rs/`，并顺手建好目录，
/// 这样调用方可以直接 `fs::write` 而不必先 mkdir。
pub fn file(name: &str) -> PathBuf {
    let safe = Path::new(name)
        .file_name()
        .map(|n| n.to_os_string())
        .unwrap_or_else(|| "unnamed".into());
    match files_dir() {
        Some(dir) => dir.join(safe),
        None => {
            let dir = std::env::temp_dir().join(DESKTOP_SUBDIR);
            let _ = std::fs::create_dir_all(&dir);
            dir.join(safe)
        }
    }
}

/// Room 数据库路径：`<dataDir>/databases/shiguang.db`。
///
/// filesDir 是 `<dataDir>/files`，因此取父目录再拼 `databases`。
/// 未注入（桌面）或无法推断父目录时返回 `None`，调用方必须显式处理。
pub fn database_path() -> Option<PathBuf> {
    let data_dir = files_dir()?.parent()?.to_path_buf();
    Some(data_dir.join("databases").join("shiguang.db"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn file_keeps_basename_only() {
        // 防目录穿越：只取最后一段文件名
        let p = file("../../etc/passwd");
        assert_eq!(p.file_name().and_then(|n| n.to_str()), Some("passwd"));
    }

    #[test]
    fn file_name_is_preserved() {
        let p = file("remote_payload.json");
        assert_eq!(p.file_name().and_then(|n| n.to_str()), Some("remote_payload.json"));
    }

    #[test]
    fn empty_dir_is_rejected() {
        // OnceLock 只能成功设置一次，这里只验证空串被拒绝（未设置成功即安全）
        assert!(!set_files_dir(""));
    }

    #[test]
    fn database_path_sits_next_to_files_dir() {
        // 桌面未注入：无 filesDir，也就没有库路径
        if files_dir().is_none() {
            assert!(database_path().is_none());
        }
    }
}
