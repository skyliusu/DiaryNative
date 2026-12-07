//! P5 接管：Rust 作为 Room 库的唯一写者。
//!
//! 并存期（P2–P4）UI 的写意图先落 `command_queue.json`，由 Kotlin 进程消费；
//! 接管后 Kotlin 侧不再参与，写命令直接在本进程内翻译成 SQL 落库。
//!
//! 设计取舍：
//! - 直接复用 `pronto_core::db_write` 的 SQL/绑参契约（列顺序、JSON 编码、DDL 禁令
//!   都有单测锁住），本模块只负责「命令 → 本地 SQL」和锁；
//! - 每次命令单独一个 `BEGIN IMMEDIATE` 事务：写失败即回滚，UI 层由 `store` 的
//!   乐观镜像兜底，下次启动从库重读；
//! - 只允许 Android 构建时真正连库；host 上编译也能过（`DirectRepository::open`
//!   直接返回 Err），这样桌面预览与 CI 不受影响。

use std::sync::Arc;

#[cfg(target_os = "android")]
use std::sync::Mutex;

use pronto_core::commands::{MemoryCommand, SubmitOutcome};

use crate::repository::{Repository, Snapshot};

#[cfg(target_os = "android")]
use pronto_core::db_write::android::Writer;
#[cfg(target_os = "android")]
use pronto_core::db_write::from_command;

/// 直写 Room 库的仓库实现。
pub struct DirectRepository {
    #[cfg(target_os = "android")]
    inner: Mutex<Writer>,
    #[cfg(not(target_os = "android"))]
    _private: (),
}

impl DirectRepository {
    /// 以读写方式打开 `shiguang.db` 并接管写入。
    pub fn open(path: &str) -> Result<Arc<Self>, String> {
        #[cfg(target_os = "android")]
        {
            let writer = Writer::open_rw(path)?;
            Ok(Arc::new(Self {
                inner: Mutex::new(writer),
            }))
        }
        #[cfg(not(target_os = "android"))]
        {
            let _ = path;
            Err("直写模式仅支持 Android".to_string())
        }
    }

    /// 当前库的 Room 指纹（接管期自检用）。
    pub fn fingerprint(&self) -> Result<pronto_core::db_write::RoomFingerprint, String> {
        #[cfg(target_os = "android")]
        {
            let writer = self.inner.lock().map_err(|_| "写库锁中毒".to_string())?;
            writer.fingerprint()
        }
        #[cfg(not(target_os = "android"))]
        {
            Err("直写模式仅支持 Android".to_string())
        }
    }
}

impl Repository for DirectRepository {
    fn snapshot(&self) -> Snapshot {
        crate::store::read_snapshot()
    }

    fn submit(&self, command: MemoryCommand) -> SubmitOutcome {
        #[cfg(target_os = "android")]
        {
            let local = match from_command(&command) {
                Ok(local) => local,
                Err(reason) => {
                    log::warn!("direct write rejected: {reason} kind={}", command.kind);
                    return SubmitOutcome::Rejected(reason);
                }
            };
            let Ok(mut writer) = self.inner.lock() else {
                return SubmitOutcome::Rejected("写库锁中毒".to_string());
            };
            match writer.write_all(&[local]) {
                Ok(_) => SubmitOutcome::Queued { pending: 0 },
                Err(reason) => {
                    log::error!("direct write failed kind={} : {reason}", command.kind);
                    SubmitOutcome::Rejected(reason)
                }
            }
        }
        #[cfg(not(target_os = "android"))]
        {
            let _ = command;
            SubmitOutcome::Rejected("直写模式仅支持 Android".to_string())
        }
    }

    fn pending(&self) -> usize {
        0
    }

    fn peek(&self, _limit: usize) -> Vec<MemoryCommand> {
        Vec::new()
    }

    fn take(&self, _limit: usize) -> Vec<MemoryCommand> {
        Vec::new()
    }

    fn ack(&self, _request_ids: &[String]) -> usize {
        0
    }

    /// 直写模式能读到 Room 库，用库里的真实水位分配新记忆 id（含软删行）。
    fn next_memory_id(&self) -> Option<i64> {
        #[cfg(target_os = "android")]
        {
            let writer = self.inner.lock().ok()?;
            match writer.next_memory_id() {
                Ok(id) => Some(id),
                Err(error) => {
                    log::warn!("next_memory_id failed: {error}");
                    None
                }
            }
        }
        #[cfg(not(target_os = "android"))]
        {
            None
        }
    }
}
