//! 写命令协议（P2-4）：UI 的写意图 → 可投递的 JSON 命令。
//!
//! 为什么命令要放在 core 而不是 UI：协议是**跨语言契约**（Rust ↔ Kotlin），
//! 与渲染无关；而且 core 的测试能在 host 上直接跑（pronto-ui 链接 WebView，
//! 桌面单测会因缺 mingw dlltool 崩溃，见 PLAN.md §14）。
//!
//! 约束（来自 `docs/rust/P2-write-ownership.md` 的写权实验）：
//! - **E4**：Rust 直写库不会触发 Room 失效通知 → 并存期 Rust 只投递命令；
//! - **E3**：SQLite 单写者 → 命令由唯一的写入者（Kotlin Room）串行消费；
//! - **E6**：Rust 永不做 DDL → 命令只表达数据行变更。
//!
//! 投递语义是**至少一次**：消费端按 `requestId` 去重，重复收到同一条命令必须忽略。

use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Mutex;

use serde::{Deserialize, Serialize};

use crate::model::{Group, Memory, Snap};
use crate::timefmt::now_ms;

/// 命令队列文件名（应用私有目录内，由 Kotlin 注入目录后拼接）。
pub const COMMAND_QUEUE_FILE: &str = "command_queue.json";
/// 命令协议版本：消费端遇到未知版本应整体拒绝，而不是猜字段含义。
pub const PROTOCOL_VERSION: u32 = 1;
/// 队列上限：超过就拒绝新命令，避免无限增长吃掉私有目录。
pub const MAX_PENDING: usize = 512;

/// 提醒补丁（`SetReminder` 命令的负载）。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReminderPatch {
    /// epoch ms；0 = 清除提醒。
    pub at: i64,
    pub lead_min: i32,
    pub repeat: i32,
}

/// 跨进程同步的会话消息负载（`session.upsert`）。
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct SessionMessagePayload {
    pub role: String,
    pub content: String,
    pub sort_order: i32,
    pub images: Vec<String>,
    pub created_at: i64,
}

/// 跨进程同步的完整会话负载（`session.upsert`）。
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct SessionPayload {
    pub id: i64,
    pub title: String,
    pub created_at: i64,
    pub updated_at: i64,
    pub messages: Vec<SessionMessagePayload>,
}

/// 命令种类名，消费端按字符串分发（新增种类不改协议版本，改语义才改）。
pub mod kind {
    pub const MEMORY_CREATE: &str = "memory.create";
    pub const MEMORY_UPDATE: &str = "memory.update";
    pub const MEMORY_SOFT_DELETE: &str = "memory.softDelete";
    pub const MEMORY_RESTORE: &str = "memory.restore";
    pub const MEMORY_PURGE: &str = "memory.purge";
    pub const MEMORY_SET_REMINDER: &str = "memory.setReminder";
    pub const GROUP_CREATE: &str = "group.create";
    pub const GROUP_RENAME: &str = "group.rename";
    pub const GROUP_DELETE: &str = "group.delete";
    pub const SNAP_CREATE: &str = "snap.create";
    pub const SESSION_UPSERT: &str = "session.upsert";
    pub const SESSION_DELETE: &str = "session.delete";

    /// 消费端认不认识这类命令。
    pub fn is_known(kind: &str) -> bool {
        matches!(
            kind,
            MEMORY_CREATE
                | MEMORY_UPDATE
                | MEMORY_SOFT_DELETE
                | MEMORY_RESTORE
                | MEMORY_PURGE
                | MEMORY_SET_REMINDER
                | GROUP_CREATE
                | GROUP_RENAME
                | GROUP_DELETE
                | SNAP_CREATE
                | SESSION_UPSERT
                | SESSION_DELETE
        )
    }
}

/// 一条待执行的写命令。
///
/// 字段刻意做成「扁平 + 可选」而不是 serde enum：JSON 线格式对 Kotlin 侧最省事，
/// 不需要 tag 约定；构造函数保证「哪类命令有哪几个字段」。
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MemoryCommand {
    /// 幂等键：消费端重复收到同一个 id 只能执行一次。
    pub request_id: String,
    /// 见 [`kind`]。
    pub kind: String,
    #[serde(default = "default_protocol_version")]
    pub protocol_version: u32,
    /// 入队时间（epoch ms），用于消费端判断顺序与排障。
    pub at: i64,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub memory: Option<Memory>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub group: Option<Group>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub id: Option<i64>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub name: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub reminder: Option<ReminderPatch>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub snap: Option<Snap>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub session: Option<SessionPayload>,
}

fn default_protocol_version() -> u32 {
    PROTOCOL_VERSION
}

impl MemoryCommand {
    fn new(kind: &str) -> Self {
        Self {
            request_id: next_request_id(kind),
            kind: kind.to_string(),
            protocol_version: PROTOCOL_VERSION,
            at: now_ms(),
            memory: None,
            group: None,
            id: None,
            name: None,
            reminder: None,
            snap: None,
            session: None,
        }
    }

    pub fn create(memory: Memory) -> Self {
        Self { memory: Some(memory), ..Self::new(kind::MEMORY_CREATE) }
    }

    pub fn update(memory: Memory) -> Self {
        Self { memory: Some(memory), ..Self::new(kind::MEMORY_UPDATE) }
    }

    pub fn soft_delete(id: i64, at: i64) -> Self {
        Self { id: Some(id), at, ..Self::new(kind::MEMORY_SOFT_DELETE) }
    }

    pub fn restore(id: i64, at: i64) -> Self {
        Self { id: Some(id), at, ..Self::new(kind::MEMORY_RESTORE) }
    }

    pub fn purge(id: i64) -> Self {
        Self { id: Some(id), ..Self::new(kind::MEMORY_PURGE) }
    }

    pub fn set_reminder(id: i64, at: i64, lead_min: i32, repeat: i32) -> Self {
        Self {
            id: Some(id),
            reminder: Some(ReminderPatch { at, lead_min, repeat }),
            ..Self::new(kind::MEMORY_SET_REMINDER)
        }
    }

    pub fn create_group(group: Group) -> Self {
        Self { group: Some(group), ..Self::new(kind::GROUP_CREATE) }
    }

    pub fn rename_group(id: i64, name: &str) -> Self {
        Self { id: Some(id), name: Some(name.to_string()), ..Self::new(kind::GROUP_RENAME) }
    }

    pub fn delete_group(id: i64) -> Self {
        Self { id: Some(id), ..Self::new(kind::GROUP_DELETE) }
    }

    pub fn create_snap(snap: Snap) -> Self {
        Self { snap: Some(snap), ..Self::new(kind::SNAP_CREATE) }
    }

    pub fn upsert_session(session: SessionPayload) -> Self {
        Self { session: Some(session), ..Self::new(kind::SESSION_UPSERT) }
    }

    pub fn delete_session(id: i64) -> Self {
        Self { id: Some(id), ..Self::new(kind::SESSION_DELETE) }
    }

    /// 供消费端日志/统计用。
    pub fn kind(&self) -> &str {
        &self.kind
    }
}

/// 生成幂等键：`<kind>-<毫秒时间戳>-<进程内序号>`。
///
/// 时间戳让排查时能直接看出先后，序号保证同一毫秒内不重复。
pub fn next_request_id(prefix: &str) -> String {
    static SEQ: AtomicU64 = AtomicU64::new(0);
    let seq = SEQ.fetch_add(1, Ordering::Relaxed);
    format!("{prefix}-{}-{seq}", now_ms())
}

/// 提交结果。`Queued` 是唯一「已落地」的成功态。
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SubmitOutcome {
    /// 已入队，`pending` 是入队后的待消费条数。
    Queued { pending: usize },
    /// 同一个 `requestId` 已经在队列里（重复提交被丢弃）。
    Duplicate,
    /// 队列满或落盘失败。
    Rejected(String),
}

/// 落盘的命令队列：`command_queue.json` 里一个 JSON 数组。
pub struct CommandQueue {
    path: PathBuf,
    queue: Mutex<Option<Vec<MemoryCommand>>>,
}

impl CommandQueue {
    pub fn new(path: impl AsRef<Path>) -> Self {
        Self { path: path.as_ref().to_path_buf(), queue: Mutex::new(None) }
    }

    pub fn path(&self) -> &Path {
        &self.path
    }

    fn with_queue<T>(&self, f: impl FnOnce(&mut Vec<MemoryCommand>) -> T) -> T {
        let mut guard = self.queue.lock().unwrap_or_else(|poisoned| poisoned.into_inner());
        let queue = guard.get_or_insert_with(|| load_queue(&self.path));
        f(queue)
    }

    fn persist(&self, queue: &[MemoryCommand]) -> Result<(), String> {
        let json = serde_json::to_string_pretty(queue).map_err(|e| e.to_string())?;
        // 先写临时文件再原子替换：进程在写入中途被杀时，旧队列文件仍完整，
        // 不会留下半截 JSON 被当成空队列。
        let tmp = self.path.with_extension("json.tmp");
        std::fs::write(&tmp, &json).map_err(|e| format!("写命令队列失败: {e}"))?;
        std::fs::rename(&tmp, &self.path).map_err(|e| {
            let _ = std::fs::remove_file(&tmp);
            format!("替换命令队列失败: {e}")
        })
    }

    pub fn pending(&self) -> usize {
        self.with_queue(|queue| queue.len())
    }

    /// 看一眼队首（不取走；调试面板与测试用）。
    pub fn peek(&self, limit: usize) -> Vec<MemoryCommand> {
        self.with_queue(|queue| queue.iter().take(limit).cloned().collect())
    }

    /// 入队（幂等：同 `requestId` 只保留第一条）。
    pub fn submit(&self, command: MemoryCommand) -> SubmitOutcome {
        self.with_queue(|queue| {
            if queue.iter().any(|c| c.request_id == command.request_id) {
                return SubmitOutcome::Duplicate;
            }
            if queue.len() >= MAX_PENDING {
                return SubmitOutcome::Rejected(format!(
                    "命令队列已满（{MAX_PENDING} 条），等待消费端处理"
                ));
            }
            queue.push(command);
            match self.persist(queue) {
                Ok(()) => SubmitOutcome::Queued { pending: queue.len() },
                Err(err) => {
                    queue.pop();
                    SubmitOutcome::Rejected(err)
                }
            }
        })
    }

    /// 取出最多 `limit` 条（消费端用；取走即从队列移除并落盘）。
    ///
    /// 注意：这是「至少一次」语义里最危险的一个动作——取走后没执行就崩，
    /// 命令就永久丢了。跨进程消费请用 `peek` + 执行成功后再 `ack`。
    pub fn take(&self, limit: usize) -> Vec<MemoryCommand> {
        self.with_queue(|queue| {
            let count = limit.min(queue.len());
            let taken: Vec<MemoryCommand> = queue.drain(..count).collect();
            let _ = self.persist(queue);
            taken
        })
    }

    /// 消费端确认：按 `requestId` 删除已成功执行的命令，返回真正删掉的条数。
    ///
    /// 与 `take` 相比这是**至多一次**的删除动作：只有落库成功才对得上 ack 的 id，
    /// 崩溃时未 ack 的命令还留在队列里，重启后重放（消费端按 requestId 去重）。
    pub fn ack(&self, request_ids: &[String]) -> usize {
        self.with_queue(|queue| {
            let before = queue.len();
            queue.retain(|command| !request_ids.iter().any(|id| id == &command.request_id));
            let removed = before - queue.len();
            if removed > 0 {
                let _ = self.persist(queue);
            }
            removed
        })
    }
}

fn load_queue(path: &Path) -> Vec<MemoryCommand> {
    let text = match std::fs::read_to_string(path) {
        Ok(text) => text,
        Err(_) => return Vec::new(),
    };
    match serde_json::from_str::<Vec<MemoryCommand>>(&text) {
        Ok(queue) => queue,
        Err(err) => {
            // 损坏的队列不能静默当成空队列：保留证据文件，再以空队列继续，
            // 否则下一次 submit 会把唯一残留覆盖掉。
            let stamp = std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .map(|d| d.as_secs())
                .unwrap_or(0);
            let backup = path.with_file_name(format!("commands.corrupt-{stamp}.json"));
            let _ = std::fs::rename(path, &backup);
            eprintln!(
                "命令队列损坏（{err}），已备份到 {}，本批未消费命令可能丢失",
                backup.display()
            );
            Vec::new()
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn temp_queue_path(tag: &str) -> PathBuf {
        static SEQ: AtomicU64 = AtomicU64::new(0);
        let seq = SEQ.fetch_add(1, Ordering::Relaxed);
        // 用工作区 target/ 而不是系统临时目录：Windows 上系统 temp 可能被沙箱
        // 拒绝写（os error 5），而 target/ 一定可写且随 cargo clean 清理。
        let dir = PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../target/test-tmp");
        let _ = std::fs::create_dir_all(&dir);
        dir.join(format!("cmd-queue-{}-{tag}-{seq}.json", std::process::id()))
    }

    #[test]
    fn create_command_serializes_camel_case_and_omits_unused_fields() {
        let memory = Memory { id: 7, title: "测试".into(), ..Default::default() };
        let value = serde_json::to_value(MemoryCommand::create(memory)).expect("serialize");
        assert_eq!(value["kind"], kind::MEMORY_CREATE);
        assert_eq!(value["protocolVersion"], PROTOCOL_VERSION);
        assert_eq!(value["memory"]["title"], "测试");
        assert!(value.get("requestId").is_some());
        assert!(value.get("group").is_none());
        assert!(value.get("reminder").is_none());
    }

    #[test]
    fn purge_and_reminder_commands_carry_only_their_payload() {
        let purge = serde_json::to_value(MemoryCommand::purge(42)).expect("serialize");
        assert_eq!(purge["kind"], kind::MEMORY_PURGE);
        assert_eq!(purge["id"], 42);
        assert!(purge.get("memory").is_none());

        let reminder =
            serde_json::to_value(MemoryCommand::set_reminder(42, 1_700_000_000_000, 15, 2))
                .expect("serialize");
        assert_eq!(reminder["kind"], kind::MEMORY_SET_REMINDER);
        assert_eq!(reminder["reminder"]["leadMin"], 15);
        assert_eq!(reminder["reminder"]["at"], 1_700_000_000_000i64);
    }

    #[test]
    fn command_roundtrips_through_json() {
        let command = MemoryCommand::create_group(Group {
            id: 3,
            name: "旅行".into(),
            created_at: 1,
        });
        let json = serde_json::to_string(&command).expect("serialize");
        let parsed: MemoryCommand = serde_json::from_str(&json).expect("deserialize");
        assert_eq!(parsed, command);
        assert!(kind::is_known(parsed.kind()));
    }

    #[test]
    fn unknown_kind_is_detected_by_consumer_helper() {
        assert!(!kind::is_known("memory.archive"));
        assert!(kind::is_known(kind::MEMORY_RESTORE));
    }

    #[test]
    fn request_ids_are_unique_per_call() {
        let a = MemoryCommand::purge(1);
        let b = MemoryCommand::purge(1);
        assert_ne!(a.request_id, b.request_id);
        assert!(a.request_id.starts_with(kind::MEMORY_PURGE));
    }

    #[test]
    fn queue_dedupes_request_ids() {
        let queue = CommandQueue::new(temp_queue_path("dedupe"));
        let command = MemoryCommand::purge(9);
        assert_eq!(queue.submit(command.clone()), SubmitOutcome::Queued { pending: 1 });
        assert_eq!(queue.submit(command), SubmitOutcome::Duplicate);
        assert_eq!(queue.pending(), 1);
        let _ = std::fs::remove_file(queue.path());
    }

    #[test]
    fn queue_survives_reopen() {
        let path = temp_queue_path("reopen");
        let command = MemoryCommand::purge(11);
        {
            let queue = CommandQueue::new(&path);
            assert!(matches!(queue.submit(command.clone()), SubmitOutcome::Queued { .. }));
        }
        let reopened = CommandQueue::new(&path);
        assert_eq!(reopened.pending(), 1);
        assert_eq!(reopened.peek(10), vec![command.clone()]);
        assert_eq!(reopened.take(10), vec![command]);
        assert_eq!(reopened.pending(), 0);
        let text = std::fs::read_to_string(&path).expect("队列文件应存在");
        assert_eq!(text.trim(), "[]");
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn take_respects_limit_and_leaves_rest_queued() {
        let queue = CommandQueue::new(temp_queue_path("take"));
        for id in 0..5 {
            let _ = queue.submit(MemoryCommand::purge(id));
        }
        assert_eq!(queue.take(2).len(), 2);
        assert_eq!(queue.pending(), 3);
        assert_eq!(queue.take(99).len(), 3);
        assert_eq!(queue.pending(), 0);
        let _ = std::fs::remove_file(queue.path());
    }

    #[test]
    fn queue_caps_pending_commands() {
        let queue = CommandQueue::new(temp_queue_path("cap"));
        for _ in 0..MAX_PENDING {
            assert!(matches!(queue.submit(MemoryCommand::purge(1)), SubmitOutcome::Queued { .. }));
        }
        match queue.submit(MemoryCommand::purge(1)) {
            SubmitOutcome::Rejected(message) => assert!(message.contains("已满")),
            other => panic!("队列应拒绝，实际 {other:?}"),
        }
        let _ = std::fs::remove_file(queue.path());
    }

    #[test]
    fn ack_removes_only_confirmed_commands() {
        let queue = CommandQueue::new(temp_queue_path("ack"));
        let keep = MemoryCommand::purge(1);
        let done = MemoryCommand::purge(2);
        let keep_id = keep.request_id.clone();
        let done_id = done.request_id.clone();
        let _ = queue.submit(keep);
        let _ = queue.submit(done);
        assert_eq!(queue.pending(), 2);

        assert_eq!(queue.ack(&[done_id.clone(), "不存在".into()]), 1);
        assert_eq!(queue.pending(), 1);
        assert_eq!(queue.peek(1)[0].request_id, keep_id);
        // 重复 ack 幂等：已经删掉的再 ack 不会误删别的命令
        assert_eq!(queue.ack(&[done_id]), 0);
        let _ = std::fs::remove_file(queue.path());
    }

    #[test]
    fn queue_file_keeps_utf8_raw() {
        let path = temp_queue_path("utf8");
        let queue = CommandQueue::new(&path);
        let memory = Memory { id: 2, title: "人物:张三".into(), ..Default::default() };
        let _ = queue.submit(MemoryCommand::create(memory));
        let text = std::fs::read_to_string(&path).expect("队列文件");
        assert!(text.contains("人物:张三"));
        let _ = std::fs::remove_file(&path);
    }

    #[test]
    fn snap_and_session_commands_roundtrip() {
        let snap_cmd = MemoryCommand::create_snap(Snap {
            id: 9,
            title: "航班订单".into(),
            category: "TRAVEL".into(),
            source_package: "com.example.air".into(),
            captured_at: 1_700_000_000_000,
            ..Default::default()
        });
        let snap_json = serde_json::to_value(&snap_cmd).expect("serialize snap");
        assert_eq!(snap_json["kind"], kind::SNAP_CREATE);
        assert_eq!(snap_json["snap"]["title"], "航班订单");
        assert_eq!(snap_json["snap"]["sourcePackage"], "com.example.air");
        assert!(snap_json.get("memory").is_none());
        let parsed_snap: MemoryCommand =
            serde_json::from_value(snap_json).expect("deserialize snap");
        assert_eq!(parsed_snap, snap_cmd);
        assert!(kind::is_known(parsed_snap.kind()));

        let sess_cmd = MemoryCommand::upsert_session(SessionPayload {
            id: 5,
            title: "周末计划".into(),
            created_at: 100,
            updated_at: 200,
            messages: vec![SessionMessagePayload {
                role: "user".into(),
                content: "帮我看看周六安排".into(),
                sort_order: 0,
                images: vec!["/tmp/a.jpg".into()],
                created_at: 150,
            }],
        });
        let sess_json = serde_json::to_value(&sess_cmd).expect("serialize session");
        assert_eq!(sess_json["kind"], kind::SESSION_UPSERT);
        assert_eq!(sess_json["session"]["title"], "周末计划");
        assert_eq!(sess_json["session"]["messages"][0]["sortOrder"], 0);
        let parsed_sess: MemoryCommand =
            serde_json::from_value(sess_json).expect("deserialize session");
        assert_eq!(parsed_sess, sess_cmd);
        assert!(kind::is_known(parsed_sess.kind()));

        let del_cmd = MemoryCommand::delete_session(5);
        assert_eq!(del_cmd.kind(), kind::SESSION_DELETE);
        assert_eq!(del_cmd.id, Some(5));
        assert!(kind::is_known(del_cmd.kind()));
    }
}
