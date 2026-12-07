//! 数据访问抽象（P2-3）与写命令投递（P2-4）。
//!
//! 命令协议本身放在 [`pronto_core::commands`]：它是跨语言契约（Rust ↔ Kotlin），
//! 与渲染无关，放在 core 才能在 host 上跑单测（pronto-ui 链接 WebView，桌面单测
//! 会因缺 mingw dlltool 崩溃，见 PLAN.md §14）。这里只负责两件事：
//! 1. 快照从哪来（Provider 注入 / Kotlin 落盘 / 样例）；
//! 2. 当前用哪个仓库实现（文件队列 or 内存）。
//!
//! 为什么并存期不直接写库：`docs/rust/P2-write-ownership.md` 的 E4 证明 Rust 直写
//! `shiguang.db` 不会触发 Room 的失效通知，Kotlin UI 会静默显示旧数据；E3 又要求
//! 同一时刻只有一个写者。所以 UI 的写意图先落命令，由 Kotlin Room（并存期）
//! 或 P5 之后的 Rust 写入器（切换后）消费，消费端按 `requestId` 去重。

use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, OnceLock};

use serde::{Deserialize, Serialize};

use pronto_core::commands::{COMMAND_QUEUE_FILE, CommandQueue};
use pronto_core::model::{Group, Memory};

pub use pronto_core::commands::{
    MAX_PENDING, MemoryCommand, PROTOCOL_VERSION, SubmitOutcome, kind, next_request_id,
};

// ── 快照 ────────────────────────────────────────────────────────────

/// 快照来源，决定 UI 是「真数据」还是「演示数据」。
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum SnapshotSource {
    /// Kotlin Provider 注入的真库数据（走 JNI）。
    Remote,
    /// Kotlin 落盘的 `remote_payload.json`（首帧早于 JNI 注入时的兜底）。
    Disk,
    /// 内置样例：没有真数据可读，仅用于开发与截图。
    #[default]
    Sample,
}

impl SnapshotSource {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Remote => "remote",
            Self::Disk => "disk",
            Self::Sample => "sample",
        }
    }

    /// 是否来自真实数据库（样例数据不允许写入）。
    pub fn is_real(self) -> bool {
        !matches!(self, Self::Sample)
    }
}

/// 一次读操作拿到的完整视图。
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Snapshot {
    pub memories: Vec<Memory>,
    pub groups: Vec<Group>,
    pub source: SnapshotSource,
}

// ── 仓库抽象 ────────────────────────────────────────────────────────

/// UI 与数据层之间唯一的接口。
pub trait Repository: Send + Sync {
    /// 当前完整视图。
    fn snapshot(&self) -> Snapshot;
    /// 提交一条写命令。
    fn submit(&self, command: MemoryCommand) -> SubmitOutcome;
    /// 待消费命令条数。
    fn pending(&self) -> usize;
    /// 看一眼队首（不取走；调试面板与测试用）。
    fn peek(&self, limit: usize) -> Vec<MemoryCommand>;
    /// 取出最多 `limit` 条（消费端用）。
    fn take(&self, limit: usize) -> Vec<MemoryCommand>;
    /// 消费端确认：删除已成功执行的命令，返回真正删掉的条数。
    fn ack(&self, request_ids: &[String]) -> usize;
    /// 库里 `memories` 的下一个可用主键（含软删行）；查不到库的实现返回 `None`。
    ///
    /// UI 侧快照只含未删除行，按「可见行 max+1」分配新记忆 id 会撞上回收站里的行。
    fn next_memory_id(&self) -> Option<i64> {
        None
    }
}

// ── 实现一：文件队列（Android / 桌面）──────────────────────────────

/// 把命令追加进 `files/command_queue.json`，等 Kotlin/Rust 写入器消费。
pub struct FileRepository {
    queue: CommandQueue,
}

impl FileRepository {
    pub fn new(path: impl AsRef<Path>) -> Self {
        Self {
            queue: CommandQueue::new(path),
        }
    }

    pub fn path(&self) -> &Path {
        self.queue.path()
    }
}

impl Repository for FileRepository {
    fn snapshot(&self) -> Snapshot {
        crate::store::read_snapshot()
    }

    fn submit(&self, command: MemoryCommand) -> SubmitOutcome {
        self.queue.submit(command)
    }

    fn pending(&self) -> usize {
        self.queue.pending()
    }

    fn peek(&self, limit: usize) -> Vec<MemoryCommand> {
        self.queue.peek(limit)
    }

    fn take(&self, limit: usize) -> Vec<MemoryCommand> {
        self.queue.take(limit)
    }

    fn ack(&self, request_ids: &[String]) -> usize {
        self.queue.ack(request_ids)
    }
}

// ── 实现二：纯内存（测试 / 预览）───────────────────────────────────

/// 不落盘的仓库：单测与 `pronto-ui-preview` 用，避免污染真实私有目录。
#[derive(Default)]
pub struct InMemoryRepository {
    queue: Mutex<Vec<MemoryCommand>>,
    snapshot: Mutex<Option<Snapshot>>,
}

impl InMemoryRepository {
    pub fn new() -> Self {
        Self::default()
    }

    /// 固定快照（测试注入真数据用）。
    pub fn with_snapshot(snapshot: Snapshot) -> Self {
        Self {
            queue: Mutex::new(Vec::new()),
            snapshot: Mutex::new(Some(snapshot)),
        }
    }

    /// 当前排队的命令（测试断言用）。
    pub fn queued(&self) -> Vec<MemoryCommand> {
        self.queue.lock().map(|q| q.clone()).unwrap_or_default()
    }
}

impl Repository for InMemoryRepository {
    fn snapshot(&self) -> Snapshot {
        if let Some(snapshot) = self.snapshot.lock().ok().and_then(|s| s.clone()) {
            return snapshot;
        }
        crate::store::read_snapshot()
    }

    fn submit(&self, command: MemoryCommand) -> SubmitOutcome {
        let Ok(mut queue) = self.queue.lock() else {
            return SubmitOutcome::Rejected("内存仓库锁中毒".into());
        };
        if queue.iter().any(|c| c.request_id == command.request_id) {
            return SubmitOutcome::Duplicate;
        }
        if queue.len() >= MAX_PENDING {
            return SubmitOutcome::Rejected(format!("命令队列已满（{MAX_PENDING} 条）"));
        }
        queue.push(command);
        SubmitOutcome::Queued {
            pending: queue.len(),
        }
    }

    fn pending(&self) -> usize {
        self.queue.lock().map(|q| q.len()).unwrap_or(0)
    }

    fn peek(&self, limit: usize) -> Vec<MemoryCommand> {
        self.queue
            .lock()
            .map(|q| q.iter().take(limit).cloned().collect())
            .unwrap_or_default()
    }

    fn take(&self, limit: usize) -> Vec<MemoryCommand> {
        self.queue
            .lock()
            .map(|mut q| {
                let count = limit.min(q.len());
                q.drain(..count).collect()
            })
            .unwrap_or_default()
    }

    fn ack(&self, request_ids: &[String]) -> usize {
        let Ok(mut queue) = self.queue.lock() else {
            return 0;
        };
        let before = queue.len();
        queue.retain(|command| !request_ids.iter().any(|id| id == &command.request_id));
        before - queue.len()
    }
}

// ── 当前生效的仓库（进程级单例）───────────────────────────────────

static ACTIVE: OnceLock<Arc<dyn Repository>> = OnceLock::new();

fn default_repository() -> Arc<dyn Repository> {
    // 单测：内存仓库。否则：私有目录里的文件队列。
    if cfg!(test) {
        Arc::new(InMemoryRepository::new())
    } else {
        Arc::new(FileRepository::new(pronto_core::paths::file(
            COMMAND_QUEUE_FILE,
        )))
    }
}

/// 当前仓库。第一次调用时按运行形态选实现。
pub fn active() -> Arc<dyn Repository> {
    ACTIVE.get_or_init(default_repository).clone()
}

/// 替换当前仓库（只在单测里用；进程内只能替换一次）。
pub fn set_active(repository: Arc<dyn Repository>) -> bool {
    ACTIVE.set(repository).is_ok()
}

pub fn snapshot() -> Snapshot {
    active().snapshot()
}

pub fn submit(command: MemoryCommand) -> SubmitOutcome {
    active().submit(command)
}

pub fn pending() -> usize {
    active().pending()
}

pub fn peek(limit: usize) -> Vec<MemoryCommand> {
    active().peek(limit)
}

pub fn take(limit: usize) -> Vec<MemoryCommand> {
    active().take(limit)
}

/// 消费端确认（跨进程桥用）：删除已执行命令，返回删掉的条数。
pub fn ack(request_ids: &[String]) -> usize {
    active().ack(request_ids)
}

/// 库里 `memories` 的下一个可用主键（含软删行）；当前仓库读不到库时返回 `None`。
pub fn next_memory_id() -> Option<i64> {
    active().next_memory_id()
}

/// 运行形态（日志用）。
pub fn active_kind() -> &'static str {
    if cfg!(test) { "memory" } else { "file" }
}

/// 队列文件路径（调试面板展示用；内存仓库返回 `None`）。
pub fn queue_path() -> Option<PathBuf> {
    if cfg!(test) {
        None
    } else {
        Some(pronto_core::paths::file(COMMAND_QUEUE_FILE))
    }
}
