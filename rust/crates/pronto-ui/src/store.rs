//! 会话内存数据源。
//!
//! 初始化优先级：
//! 1. **方案 C**：Kotlin `MainActivity` 经签名级 Provider 取真库 JSON，
//!    JNI `loadRemoteJson` → [`set_remote`]；
//! 2. **方案 B**：内置样例 [`crate::home::sample_memories`]。
//!
//! 写路径（P2-3）：内存只做**乐观镜像**，每次写先经 [`crate::repository`] 落一条
//! 带 `requestId` 的命令到 `files/command_queue.json`，由 Kotlin Room（并存期）或
//! P5 之后的 Rust 写入器消费。原因见 `docs/rust/P2-write-ownership.md`：E4 证明
//! Rust 直写库不会触发 Room 失效通知，所以并存期 Rust 不能直接写库。

use std::collections::{HashMap, HashSet};
use std::sync::{Arc, Mutex, OnceLock};

use pronto_core::commands::{SessionMessagePayload, SessionPayload};
use pronto_core::model::{Group, Memory, Snap};
use pronto_core::timefmt::now_ms;

use crate::home::sample_memories;
use crate::repository;
pub use crate::repository::{MemoryCommand, SubmitOutcome};
pub use crate::repository::{Snapshot, SnapshotSource};

static REMOTE: OnceLock<Mutex<Option<RemoteBundle>>> = OnceLock::new();

#[derive(Clone, Default)]
pub struct RemoteBundle {
    pub memories: Vec<Memory>,
    pub groups: Vec<Group>,
}

/// Kotlin `BackupManager` 使用的备份格式标识。
pub const BACKUP_FORMAT: &str = "shiguang-backup";
/// 当前 Kotlin 备份信封版本；旧 Rust `{ memories, groups }` 包不带版本。
pub const BACKUP_VERSION: u32 = 2;

/// 备份内嵌的单张图片（`memories[i].imageData`）。
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct EmbeddedImage {
    pub name: String,
    pub bytes: Vec<u8>,
}

/// 已解析、尚未投递的备份内容。
///
/// 分组/记忆/识记的源 id 只用于重建映射；恢复时会分配本地新 id。
/// 会话既还原到 Rust 本地会话，也经写命令桥投递到主应用 Room。
#[derive(Debug, Clone, Default)]
pub struct ParsedBackup {
    groups: Vec<Group>,
    memories: Vec<Memory>,
    memory_images: Vec<Vec<EmbeddedImage>>,
    sessions: Vec<ChatSession>,
    snaps: Vec<Snap>,
    errors: Vec<String>,
}

impl ParsedBackup {
    pub fn groups(&self) -> &[Group] {
        &self.groups
    }

    pub fn memories(&self) -> &[Memory] {
        &self.memories
    }

    pub fn sessions(&self) -> &[ChatSession] {
        &self.sessions
    }

    pub fn snaps(&self) -> &[Snap] {
        &self.snaps
    }

    /// 单条数据无法解析/暂不支持产生的警告；格式级错误走 `Err`。
    pub fn errors(&self) -> &[String] {
        &self.errors
    }
}

/// 命令桥恢复结果。`imported_*` 表示命令已被仓库接受，主应用消费端随后落入 Room。
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct RestoreReport {
    pub imported_memories: usize,
    pub imported_groups: usize,
    /// 已写入本地 `chat_history.json` 并投递 `session.upsert` 写命令的会话数。
    pub restored_sessions: usize,
    pub imported_snaps: usize,
    pub restored_images: usize,
    pub errors: Vec<String>,
}

/// 数据世代：`commit_full` / `apply_delta_json` 成功后自增。
/// UI 侧轮询它来感知「后台 Provider 注入完成」，再 `data_rev++` 重绘。
static GENERATION: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);

/// 当前数据世代（进程内单调递增）。
pub fn generation() -> u64 {
    GENERATION.load(std::sync::atomic::Ordering::Relaxed)
}

/// 当前分钟（用于提醒/回收站的「现在」随墙钟刷新）。
pub fn now_minute() -> i64 {
    pronto_core::timefmt::now_ms() / 60_000
}

pub(crate) fn bump_generation() {
    GENERATION.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
}

fn remote_slot() -> &'static Mutex<Option<RemoteBundle>> {
    REMOTE.get_or_init(|| Mutex::new(None))
}

/// JNI 在 UI 启动前灌入真数据。
pub fn set_remote(bundle: RemoteBundle) {
    *remote_slot().lock().expect("remote poisoned") = Some(bundle);
}

fn peek_remote() -> Option<RemoteBundle> {
    remote_slot().lock().expect("remote poisoned").clone()
}

/// 调试：当前远程快照里的记忆条数（0 = 未注入）。
pub fn remote_count() -> i32 {
    load_from_disk()
        .or_else(peek_remote)
        .map(|b| b.memories.len() as i32)
        .unwrap_or(-1)
}

/// 读 Kotlin 在 `MainActivity` 写下的 `files/remote_payload.json`。
///
/// 路径由 Kotlin 注入（[`pronto_core::paths::set_files_dir`]），不再写死包名。
fn load_from_disk() -> Option<RemoteBundle> {
    let path = pronto_core::paths::file("remote_payload.json");
    let text = std::fs::read_to_string(path).ok()?;
    crate::parse_remote_bundle(&text)
}

// ── P2-2 增量同步：落盘 + 水位 ──

/// `remote_payload.json` 的线上格式（与 Kotlin 全量导出一致，便于两边互相覆盖）。
#[derive(serde::Serialize)]
struct BundleFile<'a> {
    memories: &'a [Memory],
    groups: &'a [Group],
}

/// 把完整快照写回 `files/remote_payload.json`（增量合并后由 Rust 负责维护）。
pub fn persist_bundle(bundle: &RemoteBundle) -> bool {
    let path = pronto_core::paths::file("remote_payload.json");
    let file = BundleFile {
        memories: &bundle.memories,
        groups: &bundle.groups,
    };
    match serde_json::to_string_pretty(&file) {
        Ok(text) => {
            // 先写临时文件再原子替换：写到一半被杀/磁盘满时旧快照仍然完整。
            let tmp = path.with_extension("json.tmp");
            if let Err(e) = std::fs::write(&tmp, &text) {
                #[cfg(target_os = "android")]
                log::warn!("persist_bundle failed: {e}");
                #[cfg(not(target_os = "android"))]
                let _ = e;
                let _ = std::fs::remove_file(&tmp);
                return false;
            }
            if let Err(e) = std::fs::rename(&tmp, &path) {
                #[cfg(target_os = "android")]
                log::warn!("persist_bundle rename failed: {e}");
                #[cfg(not(target_os = "android"))]
                let _ = e;
                let _ = std::fs::remove_file(&tmp);
                false
            } else {
                true
            }
        }
        Err(_) => false,
    }
}

/// 解析 Kotlin v2 备份信封或旧 Rust `{ memories, groups }` 包。
///
/// 格式级错误（非 JSON 对象、错误的 app/format/version、旧包缺少数据字段）
/// 直接返回 `Err`；单条坏数据记入 [`ParsedBackup::errors`]，其余条目继续恢复。
pub fn parse_backup_json(text: &str) -> Result<ParsedBackup, String> {
    let root: serde_json::Value =
        serde_json::from_str(text).map_err(|e| format!("备份不是合法 JSON：{e}"))?;
    let object = root
        .as_object()
        .ok_or_else(|| "备份根节点必须是 JSON 对象".to_string())?;

    if object.contains_key("format") {
        if object.get("app").and_then(serde_json::Value::as_str) != Some("diary") {
            return Err("备份 app 不是 diary".into());
        }
        if object.get("format").and_then(serde_json::Value::as_str) != Some(BACKUP_FORMAT) {
            return Err(format!("备份 format 不是 {BACKUP_FORMAT}"));
        }
        if object.get("version").and_then(serde_json::Value::as_u64) != Some(BACKUP_VERSION as u64)
        {
            return Err(format!("备份版本不是 v{BACKUP_VERSION}"));
        }
    } else if !object.contains_key("memories") && !object.contains_key("groups") {
        return Err("备份既不是 Kotlin v2 信封，也不是 Rust memories/groups 数据包".into());
    }

    let mut parsed = ParsedBackup::default();
    for (index, value) in backup_array(object, "groups", &mut parsed.errors)
        .iter()
        .enumerate()
    {
        match serde_json::from_value::<Group>(value.clone()) {
            Ok(group) => parsed.groups.push(group),
            Err(e) => parsed
                .errors
                .push(format!("分组 #{} 无法解析，已跳过：{e}", index + 1)),
        }
    }

    for (index, value) in backup_array(object, "memories", &mut parsed.errors)
        .iter()
        .enumerate()
    {
        match serde_json::from_value::<Memory>(value.clone()) {
            Ok(memory) => {
                let mut embedded = Vec::new();
                if let Some(image_data) = value.get("imageData") {
                    match image_data.as_array() {
                        Some(images) => {
                            for (img_idx, item) in images.iter().enumerate() {
                                let Some(obj) = item.as_object() else {
                                    parsed.errors.push(format!(
                                        "记忆 #{} 的内嵌图片 #{} 不是对象，已跳过",
                                        index + 1,
                                        img_idx + 1
                                    ));
                                    continue;
                                };
                                let raw_b64 = obj
                                    .get("data")
                                    .and_then(serde_json::Value::as_str)
                                    .unwrap_or("")
                                    .trim();
                                if raw_b64.is_empty() {
                                    continue;
                                }
                                let name = obj
                                    .get("name")
                                    .and_then(serde_json::Value::as_str)
                                    .unwrap_or("")
                                    .trim()
                                    .to_string();
                                match pronto_core::webdav::base64_decode(raw_b64) {
                                    Ok(bytes) if !bytes.is_empty() => {
                                        embedded.push(EmbeddedImage { name, bytes });
                                    }
                                    Ok(_) => {}
                                    Err(err) => parsed.errors.push(format!(
                                        "记忆 #{} 的内嵌图片 #{} base64 解码失败，已跳过：{err}",
                                        index + 1,
                                        img_idx + 1
                                    )),
                                }
                            }
                        }
                        None if !image_data.is_null() => parsed.errors.push(format!(
                            "记忆 #{} 的 imageData 不是数组，已跳过图片数据",
                            index + 1
                        )),
                        None => {}
                    }
                }
                parsed.memories.push(memory);
                parsed.memory_images.push(embedded);
            }
            Err(e) => parsed
                .errors
                .push(format!("记忆 #{} 无法解析，已跳过：{e}", index + 1)),
        }
    }

    #[derive(Debug, Default, serde::Deserialize)]
    #[serde(default, rename_all = "camelCase")]
    struct SessionWire {
        title: String,
        created_at: i64,
        updated_at: i64,
        messages: Vec<MessageWire>,
    }

    #[derive(Debug, Default, serde::Deserialize)]
    #[serde(default, rename_all = "camelCase")]
    struct MessageWire {
        role: String,
        content: String,
        sort_order: Option<i32>,
        images: Vec<String>,
        #[serde(alias = "at")]
        created_at: Option<i64>,
    }

    for (index, value) in backup_array(object, "sessions", &mut parsed.errors)
        .iter()
        .enumerate()
    {
        match serde_json::from_value::<SessionWire>(value.clone()) {
            Ok(wire) => {
                let message_times: Vec<i64> = wire
                    .messages
                    .iter()
                    .filter_map(|message| message.created_at.filter(|at| *at > 0))
                    .collect();
                let created_at = if wire.created_at > 0 {
                    wire.created_at
                } else {
                    message_times.iter().copied().min().unwrap_or_else(now_ms)
                };
                let updated_at = if wire.updated_at > 0 {
                    wire.updated_at
                } else {
                    message_times.iter().copied().max().unwrap_or(created_at)
                };
                let has_sort_order = wire
                    .messages
                    .iter()
                    .any(|message| message.sort_order.is_some());
                let mut messages: Vec<(Option<i32>, ChatMessage)> = wire
                    .messages
                    .into_iter()
                    .map(|message| {
                        let role = if message.role.trim().is_empty() {
                            "user".to_string()
                        } else {
                            message.role
                        };
                        (
                            message.sort_order,
                            ChatMessage {
                                role,
                                content: message.content,
                                at: message
                                    .created_at
                                    .filter(|at| *at > 0)
                                    .unwrap_or(updated_at),
                                images: message.images,
                            },
                        )
                    })
                    .collect();
                if has_sort_order {
                    messages.sort_by_key(|(order, _)| order.unwrap_or(i32::MAX));
                }
                parsed.sessions.push(ChatSession {
                    id: 0,
                    title: wire.title,
                    updated_at,
                    messages: messages.into_iter().map(|(_, message)| message).collect(),
                });
            }
            Err(e) => parsed
                .errors
                .push(format!("会话 #{} 无法解析，已跳过：{e}", index + 1)),
        }
    }

    for (index, value) in backup_array(object, "snaps", &mut parsed.errors)
        .iter()
        .enumerate()
    {
        match serde_json::from_value::<Snap>(value.clone()) {
            Ok(mut snap) => {
                if snap
                    .image_path
                    .as_deref()
                    .is_some_and(|p| p.trim().is_empty())
                {
                    snap.image_path = None;
                }
                parsed.snaps.push(snap);
            }
            Err(e) => parsed
                .errors
                .push(format!("识记 #{} 无法解析，已跳过：{e}", index + 1)),
        }
    }

    Ok(parsed)
}

fn backup_array<'a>(
    object: &'a serde_json::Map<String, serde_json::Value>,
    field: &str,
    errors: &mut Vec<String>,
) -> &'a [serde_json::Value] {
    match object.get(field) {
        Some(serde_json::Value::Array(items)) => items,
        None => &[],
        Some(_) => {
            errors.push(format!("备份 {field} 不是数组，已跳过"));
            &[]
        }
    }
}

fn sync_marker_path() -> std::path::PathBuf {
    pronto_core::paths::file(pronto_core::sync::SYNC_MARKER_FILE)
}

/// 上次同步水位；`-1` = 没有可用水位，调用方应走全量导出。
pub fn sync_marker_since() -> i64 {
    pronto_core::sync::SyncMarker::load(&sync_marker_path())
        .map(|m| m.since)
        .unwrap_or(-1)
}

/// 全量注入后的收尾：落盘 + 记水位（`server_time` 缺失时不写，下次仍是全量）。
pub fn commit_full(bundle: RemoteBundle, server_time: Option<i64>) -> bool {
    let persisted = persist_bundle(&bundle);
    let memories = bundle.memories.len() as i64;
    let groups = bundle.groups.len() as i64;
    let mut snapshot = Snapshot {
        memories: bundle.memories.clone(),
        groups: bundle.groups.clone(),
        source: SnapshotSource::Remote,
    };
    normalize(&mut snapshot);
    set_remote(bundle);
    publish_mcp_snapshot(&snapshot.memories);
    // 首帧可能已经建好 Store（或热重载再次注入）；把这次的数据刷进内存视图，
    // 有待发命令时 `refresh_from_snapshot` 会拒绝，不会冲掉乐观写入。
    let _refreshed = refresh_from_snapshot(snapshot);
    #[cfg(not(target_os = "android"))]
    let _ = _refreshed;
    bump_generation();
    if persisted {
        if let Some(raw) = server_time.filter(|t| *t > 0) {
            let marker = pronto_core::sync::SyncMarker::new(raw, memories, groups);
            if !marker.save(&sync_marker_path()) {
                #[cfg(target_os = "android")]
                log::warn!("sync marker save failed");
            }
        }
    } else {
        #[cfg(target_os = "android")]
        log::warn!("commit_full persisted=false, keep sync marker at previous value");
    }
    persisted
}

/// 增量合并：返回合并后的条数；负数 = 失败。
///
/// - `-1`：JSON 解析失败
/// - `-2`：增量不可信（条数/形状对不上），调用方必须回退全量
/// - `-3`：落盘失败（内存已更新，下次冷启动会回到旧文件）
pub fn apply_delta_json(text: &str) -> i32 {
    let delta: pronto_core::sync::MemoryDelta = match serde_json::from_str(text) {
        Ok(d) => d,
        Err(e) => {
            #[cfg(target_os = "android")]
            log::warn!("apply_delta parse failed: {e}");
            #[cfg(not(target_os = "android"))]
            let _ = e;
            return -1;
        }
    };

    let mut bundle = peek_remote().or_else(load_from_disk).unwrap_or_default();
    let report = pronto_core::sync::merge_delta(&mut bundle.memories, &mut bundle.groups, &delta);
    if let Some(reason) = report.requested_full {
        #[cfg(target_os = "android")]
        log::warn!(
            "delta rejected ({reason}) applied={} dropped={} since={} server={}",
            report.applied(),
            report.dropped,
            delta.since,
            delta.server_time
        );
        #[cfg(not(target_os = "android"))]
        let _ = reason;
        return -2;
    }

    let memories = bundle.memories.len() as i64;
    let groups = bundle.groups.len() as i64;
    let persisted = persist_bundle(&bundle);
    let mut snapshot = Snapshot {
        memories: bundle.memories.clone(),
        groups: bundle.groups.clone(),
        source: SnapshotSource::Remote,
    };
    normalize(&mut snapshot);
    set_remote(bundle);
    publish_mcp_snapshot(&snapshot.memories);
    let refreshed = refresh_from_snapshot(snapshot);
    // 落盘失败时不推进同步水位，并返回 -3 让消费端保留远端快照等待重试。
    // 否则「内存已更新、磁盘仍旧、水位已前移」，冷启动后这批行永久丢失。
    if !persisted {
        #[cfg(target_os = "android")]
        log::warn!("apply_delta persisted=false, keep sync marker at previous value");
        return -3;
    }
    if delta.server_time > 0 {
        let _ = pronto_core::sync::SyncMarker::new(delta.server_time, memories, groups)
            .save(&sync_marker_path());
    }
    #[cfg(not(target_os = "android"))]
    let _ = (&report, persisted, refreshed);
    #[cfg(target_os = "android")]
    log::info!(
        "apply_delta ok+{} ~{} -{} ↩{} applied={} total={} refreshed={} persisted={}",
        report.inserted,
        report.updated,
        report.dropped,
        report.restored,
        report.applied(),
        memories,
        refreshed,
        persisted
    );
    bump_generation();
    memories as i32
}

/// 进程内唯一 Store：避免 Dioxus `use_memo` 双调用/时序导致界面与探针不一致。
pub fn global() -> &'static Store {
    GLOBAL.get_or_init(Store::with_sample)
}

static GLOBAL: OnceLock<Store> = OnceLock::new();

/// 外部数据变了（Provider 再次注入、从后台回前台）时刷新内存视图。
///
/// **有待消费的写命令时拒绝刷新**：否则会把用户刚提交、还没落库的改动覆盖掉。
/// 返回是否真的刷新了（UI 可据此决定要不要重渲染）。
pub fn refresh_from_repository() -> bool {
    let Some(store) = GLOBAL.get() else {
        return false;
    };
    if repository::pending() > 0 {
        return false;
    }
    store.apply_snapshot(repository::snapshot());
    true
}

/// 用**指定的**快照刷新（JNI 注入时用：数据已经在手上，不必再读磁盘）。
///
/// 与 [`refresh_from_repository`] 一样，有待消费命令时拒绝刷新。
pub fn refresh_from_snapshot(snapshot: Snapshot) -> bool {
    let Some(store) = GLOBAL.get() else {
        return false;
    };
    if repository::pending() > 0 {
        return false;
    }
    store.apply_snapshot(snapshot);
    true
}

/// 读一次快照（不缓存）：Kotlin 落盘的 Provider 导出 → JNI 注入的 REMOTE → 样例。
///
/// 单独的公开函数是为了让 [`crate::repository`] 的实现能复用它。
pub fn read_snapshot() -> Snapshot {
    if let Some(bundle) = load_from_disk() {
        return Snapshot {
            memories: bundle.memories,
            groups: bundle.groups,
            source: SnapshotSource::Disk,
        };
    }
    if let Some(bundle) = peek_remote() {
        return Snapshot {
            memories: bundle.memories,
            groups: bundle.groups,
            source: SnapshotSource::Remote,
        };
    }
    Snapshot {
        memories: sample_memories(),
        groups: sample_groups(),
        source: SnapshotSource::Sample,
    }
}

/// Provider 省略默认 category/source 时会落成 `""`，统一补齐，筛选/圆点才正常。
fn normalize(snapshot: &mut Snapshot) {
    for m in snapshot.memories.iter_mut() {
        if m.category.trim().is_empty() {
            m.category = "note".into();
        }
        if m.source.trim().is_empty() {
            m.source = "manual".into();
        }
    }
    snapshot
        .memories
        .sort_by(|a, b| b.updated_at.cmp(&a.updated_at));
}

fn next_group_id(groups: &[Group]) -> i64 {
    groups
        .iter()
        .map(|g| g.id)
        .max()
        .unwrap_or(0)
        .saturating_add(1)
        .max(1)
}

/// 新记忆 id：优先用 Room 库里的真实水位（**含软删行**），回退到本地镜像 max+1。
///
/// 分配规则见 [`pronto_core::ids`]；本地镜像只含未删除行，而 Room 的软删（回收站）
/// 只置 `deletedAt`、行仍占着主键，只按镜像分配会撞上不可见行。
fn next_memory_id(memories: &[Memory]) -> i64 {
    pronto_core::ids::next_memory_id(memories, repository::next_memory_id())
}

/// 读取记忆图片并编码成备份 `imageData`（Kotlin `BackupManager.buildJson` 同口径）。
///
/// 并存期若图片路径位于主包私有目录、`app-rs` 无法直接读盘，则回退从
/// [`pronto_core::image::remote_thumb`] 的 data URL 中提取字节。
fn embed_image_data(
    memory_id: i64,
    paths: &[String],
    budget: &mut u64,
    max_bytes: u64,
    total_budget: u64,
) -> Vec<serde_json::Value> {
    let mut out = Vec::new();
    for (index, path) in paths.iter().enumerate() {
        if *budget >= total_budget {
            break;
        }
        let file = std::path::Path::new(path);
        let bytes = match std::fs::metadata(file)
            .ok()
            .filter(|meta| meta.is_file() && meta.len() > 0 && meta.len() <= max_bytes)
            .and_then(|_| std::fs::read(file).ok())
        {
            Some(bytes) => bytes,
            None => {
                let Some(data_url) = pronto_core::image::remote_thumb(path) else {
                    continue;
                };
                let Some((_, b64)) = data_url.split_once(";base64,") else {
                    continue;
                };
                let Ok(decoded) = pronto_core::webdav::base64_decode(b64) else {
                    continue;
                };
                if decoded.is_empty() || decoded.len() as u64 > max_bytes {
                    continue;
                }
                decoded
            }
        };
        let len = bytes.len() as u64;
        if len == 0 || len > max_bytes || *budget + len > total_budget {
            continue;
        }
        *budget += len;
        out.push(serde_json::json!({
            "name": format!("m{memory_id}_{index}.jpg"),
            "data": pronto_core::webdav::base64_encode(&bytes),
        }));
    }
    out
}

fn sanitize_backup_image_name(raw: &str, fallback_id: i64, index: usize) -> String {
    let candidate = if raw.trim().is_empty() {
        format!("m{fallback_id}_{index}.jpg")
    } else {
        raw.trim().to_string()
    };
    let sanitized: String = candidate
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '-') {
                c
            } else {
                '_'
            }
        })
        .collect();
    if sanitized.is_empty() {
        format!("m{fallback_id}_{index}.jpg")
    } else {
        sanitized
    }
}

fn session_to_payload(session: &ChatSession) -> SessionPayload {
    let created_at = session
        .messages
        .iter()
        .map(|m| m.at)
        .filter(|at| *at > 0)
        .min()
        .unwrap_or(session.updated_at);
    SessionPayload {
        id: session.id,
        title: session.title.clone(),
        created_at,
        updated_at: session.updated_at,
        messages: session
            .messages
            .iter()
            .enumerate()
            .map(|(idx, msg)| SessionMessagePayload {
                role: msg.role.clone(),
                content: msg.content.clone(),
                sort_order: i32::try_from(idx).unwrap_or(i32::MAX),
                images: msg.images.clone(),
                created_at: msg.at,
            })
            .collect(),
    }
}

fn sample_groups() -> Vec<Group> {
    let mut groups = vec![
        Group {
            id: 1,
            name: "生活碎片".into(),
            created_at: now_ms(),
        },
        Group {
            id: 2,
            name: "工作备忘".into(),
            created_at: now_ms(),
        },
    ];
    groups.sort_by_key(|g| g.created_at);
    groups
}

/// 写命令提交失败只记日志（UI 不做回滚：内存已按乐观策略更新）。
/// 提交成功后主动唤醒主包消费端。
#[cfg(target_os = "android")]
fn note_submit(op: &str, outcome: &SubmitOutcome) {
    if matches!(outcome, SubmitOutcome::Queued { .. }) {
        crate::request_command_consume();
    } else {
        log::warn!("repository {op} 提交失败: {outcome:?}");
    }
}

#[cfg(not(target_os = "android"))]
fn note_submit(_op: &str, _outcome: &SubmitOutcome) {
    // 桌面/预览与单测用内存仓库，正常不会失败。
}

/// MCP 可见集与 UI 隐私会话解耦：私有/归档/回收站内容永不进入 Agent 接口。
fn publish_mcp_snapshot(memories: &[Memory]) {
    if !pronto_core::mcp::is_running() {
        return;
    }
    pronto_core::mcp::set_snapshot(
        memories
            .iter()
            .filter(|m| !m.privacy && !m.archived && m.deleted_at.is_none())
            .cloned()
            .collect(),
    );
}

/// 可跨组件共享的会话状态。
#[derive(Clone, Default)]
pub struct Store(Arc<Mutex<Session>>);

#[derive(Default)]
struct Session {
    memories: Vec<Memory>,
    groups: Vec<Group>,
    next_group_id: i64,
    remote: bool,
    chats: Vec<ChatSession>,
    next_chat_id: i64,
    snaps: Vec<Snap>,
}

/// 本地历史会话（对齐 Kotlin sessions/messages 的 UI 用途；P4 再写真库）。
#[derive(Debug, Clone, PartialEq, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ChatSession {
    pub id: i64,
    pub title: String,
    pub updated_at: i64,
    pub messages: Vec<ChatMessage>,
}

#[derive(Debug, Clone, PartialEq, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ChatMessage {
    pub role: String,
    pub content: String,
    pub at: i64,
    #[serde(default)]
    pub images: Vec<String>,
}

/// 对话检索范围（对齐 Kotlin `MemoryScope`）。
#[derive(Debug, Clone, PartialEq, Default, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MemoryScope {
    pub mode: ScopeMode,
    pub group_id: i64,
    pub memory_ids: Vec<i64>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum ScopeMode {
    #[default]
    All,
    Group,
    Specific,
}

impl MemoryScope {
    pub fn label(&self, group_name: Option<&str>) -> String {
        match self.mode {
            ScopeMode::All => "全部记忆".into(),
            ScopeMode::Group => match group_name {
                Some(n) => format!("分组：{n}"),
                None => "指定分组".into(),
            },
            ScopeMode::Specific => format!("指定记忆（{}）", self.memory_ids.len()),
        }
    }

    /// 过滤候选记忆。
    pub fn filter<'a>(&self, all: &'a [Memory]) -> Vec<&'a Memory> {
        match self.mode {
            ScopeMode::All => all.iter().collect(),
            ScopeMode::Group => all.iter().filter(|m| m.group_id == self.group_id).collect(),
            ScopeMode::Specific => all
                .iter()
                .filter(|m| self.memory_ids.contains(&m.id))
                .collect(),
        }
    }
}

impl PartialEq for Store {
    fn eq(&self, other: &Self) -> bool {
        Arc::ptr_eq(&self.0, &other.0)
    }
}
impl Eq for Store {}

/// 进程重建后把尚未 ack 的写命令重放到本地镜像，避免「重启后乐观修改消失」。
fn replay_pending_commands(snapshot: &mut Snapshot) {
    let commands = repository::peek(pronto_core::commands::MAX_PENDING);
    replay_commands(snapshot, &commands);
}

fn replay_commands(snapshot: &mut Snapshot, commands: &[MemoryCommand]) {
    use pronto_core::commands::kind;
    for command in commands {
        match command.kind.as_str() {
            kind::MEMORY_CREATE | kind::MEMORY_UPDATE => {
                if let Some(memory) = command.memory.clone() {
                    if let Some(slot) = snapshot.memories.iter_mut().find(|m| m.id == memory.id) {
                        *slot = memory;
                    } else {
                        snapshot.memories.push(memory);
                    }
                }
            }
            kind::MEMORY_SOFT_DELETE => {
                if let Some(id) = command.id {
                    if let Some(m) = snapshot.memories.iter_mut().find(|m| m.id == id) {
                        m.deleted_at = Some(command.at);
                    }
                }
            }
            kind::MEMORY_RESTORE => {
                if let Some(id) = command.id {
                    if let Some(m) = snapshot.memories.iter_mut().find(|m| m.id == id) {
                        m.deleted_at = None;
                    }
                }
            }
            kind::MEMORY_PURGE => {
                if let Some(id) = command.id {
                    snapshot.memories.retain(|m| m.id != id);
                }
            }
            kind::MEMORY_SET_REMINDER => {
                if let (Some(id), Some(patch)) = (command.id, command.reminder.clone()) {
                    if let Some(m) = snapshot.memories.iter_mut().find(|m| m.id == id) {
                        m.reminder_at = patch.at;
                        m.reminder_lead_min = patch.lead_min;
                        m.reminder_repeat = patch.repeat;
                    }
                }
            }
            kind::GROUP_CREATE => {
                if let Some(group) = command.group.clone() {
                    if !snapshot.groups.iter().any(|g| g.id == group.id) {
                        snapshot.groups.push(group);
                    }
                }
            }
            kind::GROUP_RENAME => {
                if let (Some(id), Some(name)) = (command.id, command.name.clone()) {
                    if let Some(g) = snapshot.groups.iter_mut().find(|g| g.id == id) {
                        g.name = name;
                    }
                }
            }
            kind::GROUP_DELETE => {
                if let Some(id) = command.id {
                    snapshot.groups.retain(|g| g.id != id);
                    for m in &mut snapshot.memories {
                        if m.group_id == id {
                            m.group_id = 0;
                        }
                    }
                }
            }
            _ => {}
        }
    }
    snapshot.memories.sort_by(|a, b| b.updated_at.cmp(&a.updated_at));
}

impl Store {
    /// 读一次快照（不缓存）：Kotlin 落盘的 Provider 导出 → JNI 注入的 REMOTE → 样例。
    ///
    /// 读磁盘是为了避开「Dioxus 首帧早于 JNI set_remote」的时序坑。
    pub fn with_sample() -> Self {
        let mut snapshot = repository::snapshot();
        if snapshot.source.is_real() {
            replay_pending_commands(&mut snapshot);
        }
        let store = Self::from_snapshot(snapshot.clone());
        #[cfg(target_os = "android")]
        {
            let probe = if snapshot.source.is_real() {
                format!("from_remote n={}\n", store.list().len())
            } else {
                "sample_only\n".to_string()
            };
            let _ = std::fs::write(pronto_core::paths::file("store_probe.txt"), probe);
        }
        store
    }

    pub fn sample_only() -> Self {
        Self::from_snapshot(Snapshot {
            memories: sample_memories(),
            groups: sample_groups(),
            source: SnapshotSource::Sample,
        })
    }

    /// 兼容入口：JNI `loadRemoteJson` 灌进来的 Provider 数据包。
    pub fn from_remote(bundle: RemoteBundle) -> Self {
        Self::from_snapshot(Snapshot {
            memories: bundle.memories,
            groups: bundle.groups,
            source: SnapshotSource::Remote,
        })
    }

    pub fn from_snapshot(mut snapshot: Snapshot) -> Self {
        normalize(&mut snapshot);
        let next_group_id = next_group_id(&snapshot.groups);
        let remote = snapshot.source.is_real();
        let chats = load_chats().unwrap_or_default();
        let next_chat_id = chats
            .iter()
            .map(|chat| chat.id)
            .max()
            .unwrap_or(0)
            .saturating_add(1)
            .max(1);
        Self(Arc::new(Mutex::new(Session {
            memories: snapshot.memories,
            groups: snapshot.groups,
            next_group_id,
            remote,
            chats,
            next_chat_id,
            snaps: Vec::new(),
        })))
    }

    /// 用新快照替换内存视图（保留聊天会话与未消费的写命令）。
    pub fn apply_snapshot(&self, mut snapshot: Snapshot) {
        normalize(&mut snapshot);
        let next_group_id = next_group_id(&snapshot.groups);
        let remote = snapshot.source.is_real();
        let mut s = self.lock();
        s.memories = snapshot.memories;
        s.groups = snapshot.groups;
        s.next_group_id = next_group_id;
        s.remote = remote;
    }

    /// 导出 Kotlin `BackupManager` 可读取的 shiguang-backup v2 信封。
    ///
    /// Rust 当前没有识记/内嵌图片备份能力，因此对应字段为空；本地聊天映射为
    /// Kotlin sessions/messages，消息顺序写入 `sortOrder`。
    pub fn export_json(&self) -> String {
        self.export_json_opts("ALL", false)
    }

    /// 按范围与是否内嵌图片导出（对齐 Kotlin `BackupManager.buildJson`）。
    ///
    /// - `scope`：`ALL` / `WITHOUT_PRIVACY` / `PRIVACY_ONLY`
    /// - `include_images`：把本机图片读成 base64 塞进 `imageData`（单张 ≤3MB、合计 ≤30MB）
    pub fn export_json_opts(&self, scope: &str, include_images: bool) -> String {
        let s = self.lock();
        #[derive(serde::Serialize)]
        #[serde(rename_all = "camelCase")]
        struct Bundle<'a> {
            app: &'static str,
            format: &'static str,
            version: u32,
            exported_at: i64,
            scope: &'a str,
            groups: Vec<GroupWire<'a>>,
            memories: Vec<MemoryWire<'a>>,
            sessions: Vec<SessionWire<'a>>,
            snaps: Vec<SnapWire<'a>>,
        }
        #[derive(serde::Serialize)]
        #[serde(rename_all = "camelCase")]
        struct SnapWire<'a> {
            title: &'a str,
            summary: &'a str,
            content: &'a str,
            category: &'a str,
            tags: &'a [String],
            source_package: &'a str,
            source_label: &'a str,
            screen_title: &'a str,
            captured_at: i64,
            image_path: &'a str,
            trigger: &'a str,
        }
        #[derive(serde::Serialize)]
        #[serde(rename_all = "camelCase")]
        struct GroupWire<'a> {
            id: i64,
            name: &'a str,
        }
        #[derive(serde::Serialize)]
        #[serde(rename_all = "camelCase")]
        struct MemoryWire<'a> {
            title: &'a str,
            content: &'a str,
            created_at: i64,
            updated_at: i64,
            category: &'a str,
            group_id: i64,
            source: &'a str,
            images: &'a [String],
            image_data: Vec<serde_json::Value>,
            image_hashes: &'a [String],
            links: &'a [String],
            tags: &'a [String],
            image_labels: &'a [String],
            privacy: bool,
            archived: bool,
            realtime: bool,
            reminder_at: i64,
            reminder_lead_min: i32,
            reminder_repeat: i32,
            birthday: &'a str,
        }
        #[derive(serde::Serialize)]
        #[serde(rename_all = "camelCase")]
        struct SessionWire<'a> {
            title: &'a str,
            created_at: i64,
            updated_at: i64,
            messages: Vec<MessageWire<'a>>,
        }
        #[derive(serde::Serialize)]
        #[serde(rename_all = "camelCase")]
        struct MessageWire<'a> {
            role: &'a str,
            content: &'a str,
            sort_order: i32,
            images: &'a [String],
            created_at: i64,
        }

        const IMAGE_MAX_BYTES: u64 = 3_000_000;
        const IMAGE_TOTAL_BUDGET: u64 = 30_000_000;
        let mut image_budget: u64 = 0;

        let groups = s
            .groups
            .iter()
            .map(|group| GroupWire {
                id: group.id,
                name: &group.name,
            })
            .collect();
        let memories = s
            .memories
            .iter()
            .filter(|memory| match scope {
                "PRIVACY_ONLY" => memory.privacy,
                "WITHOUT_PRIVACY" => !memory.privacy,
                _ => true,
            })
            .map(|memory| {
                let image_data = if include_images {
                    embed_image_data(memory.id, &memory.images, &mut image_budget, IMAGE_MAX_BYTES, IMAGE_TOTAL_BUDGET)
                } else {
                    Vec::new()
                };
                MemoryWire {
                    title: &memory.title,
                    content: &memory.content,
                    created_at: memory.created_at,
                    updated_at: memory.updated_at,
                    category: &memory.category,
                    group_id: memory.group_id,
                    source: &memory.source,
                    images: &memory.images,
                    image_data,
                    image_hashes: &memory.image_hashes,
                    links: &memory.links,
                    tags: &memory.tags,
                    image_labels: &memory.image_labels,
                    privacy: memory.privacy,
                    archived: memory.archived,
                    realtime: memory.realtime,
                    reminder_at: memory.reminder_at,
                    reminder_lead_min: memory.reminder_lead_min,
                    reminder_repeat: memory.reminder_repeat,
                    birthday: &memory.birthday,
                }
            })
            .collect();
        let sessions = if scope == "PRIVACY_ONLY" {
            Vec::new()
        } else {
            s.chats
                .iter()
                .map(|session| {
                    let created_at = session
                        .messages
                        .iter()
                        .map(|message| message.at)
                        .filter(|at| *at > 0)
                        .min()
                        .unwrap_or(session.updated_at);
                    SessionWire {
                        title: &session.title,
                        created_at,
                        updated_at: session.updated_at,
                        messages: session
                            .messages
                            .iter()
                            .enumerate()
                            .map(|(index, message)| MessageWire {
                                role: &message.role,
                                content: &message.content,
                                sort_order: i32::try_from(index).unwrap_or(i32::MAX),
                                images: &message.images,
                                created_at: message.at,
                            })
                            .collect(),
                    }
                })
                .collect()
        };
        let snaps = if scope == "PRIVACY_ONLY" {
            Vec::new()
        } else {
            s.snaps
                .iter()
                .map(|snap| SnapWire {
                    title: &snap.title,
                    summary: &snap.summary,
                    content: &snap.content,
                    category: if snap.category.trim().is_empty() {
                        "OTHER"
                    } else {
                        &snap.category
                    },
                    tags: &snap.tags,
                    source_package: &snap.source_package,
                    source_label: &snap.source_label,
                    screen_title: &snap.screen_title,
                    captured_at: snap.captured_at,
                    image_path: snap.image_path.as_deref().unwrap_or(""),
                    trigger: if snap.trigger.trim().is_empty() {
                        "manual"
                    } else {
                        &snap.trigger
                    },
                })
                .collect()
        };
        serde_json::to_string(&Bundle {
            app: "diary",
            format: BACKUP_FORMAT,
            version: BACKUP_VERSION,
            exported_at: now_ms(),
            scope,
            groups,
            memories,
            sessions,
            snaps,
        })
        .unwrap_or_else(|_| "{}".into())
    }

    /// 解析并恢复备份：分组/记忆/识记/会话通过 [`repository::submit`] 入队。
    ///
    /// 只有 [`SubmitOutcome::Queued`] 才会更新本地乐观镜像；Room 持久化由
    /// 主应用消费并 ack。
    pub fn restore_backup_json(&self, text: &str) -> Result<RestoreReport, String> {
        parse_backup_json(text).map(|backup| self.restore_backup_document(backup))
    }

    /// 恢复已解析的备份；便于调用方先校验/预览，再执行同一套命令桥逻辑。
    pub fn restore_backup_document(&self, backup: ParsedBackup) -> RestoreReport {
        let ParsedBackup {
            groups,
            memories,
            mut memory_images,
            sessions,
            snaps,
            errors,
        } = backup;
        let mut report = RestoreReport {
            errors,
            ..RestoreReport::default()
        };
        let mut s = self.lock();
        let mut group_map = HashMap::new();
        let mut source_group_ids = HashSet::new();

        for group in groups {
            if group.id <= 0 {
                report
                    .errors
                    .push(format!("分组「{}」的源 id 无效，已跳过", group.name));
                continue;
            }
            if !source_group_ids.insert(group.id) {
                report.errors.push(format!(
                    "分组源 id {} 重复，仅保留第一条「{}」",
                    group.id, group.name
                ));
                continue;
            }
            let id = s.next_group_id.max(next_group_id(&s.groups)).max(1);
            if s.groups.iter().any(|existing| existing.id == id) {
                report
                    .errors
                    .push("本地分组 id 空间已耗尽，恢复停止".into());
                break;
            }
            let restored = Group {
                id,
                name: group.name,
                created_at: if group.created_at > 0 {
                    group.created_at
                } else {
                    now_ms()
                },
            };
            let accepted = match repository::submit(MemoryCommand::create_group(restored.clone())) {
                SubmitOutcome::Queued { .. } => true,
                SubmitOutcome::Duplicate => {
                    report.errors.push(format!(
                        "分组「{}」的写命令 requestId 重复，未入队",
                        restored.name
                    ));
                    false
                }
                SubmitOutcome::Rejected(reason) => {
                    report
                        .errors
                        .push(format!("分组「{}」写命令被拒绝：{reason}", restored.name));
                    false
                }
            };
            if accepted {
                s.next_group_id = id.saturating_add(1);
                s.groups.push(restored);
                group_map.insert(group.id, id);
                report.imported_groups += 1;
            }
        }

        if memory_images.len() < memories.len() {
            memory_images.resize_with(memories.len(), Vec::new);
        }

        for (mut memory, embedded_images) in memories.into_iter().zip(memory_images.into_iter()) {
            let source_group_id = memory.group_id;
            let group_id = if source_group_id == 0 {
                0
            } else if let Some(id) = group_map.get(&source_group_id) {
                *id
            } else {
                report.errors.push(format!(
                    "记忆「{}」引用了未恢复的分组 {}，已跳过",
                    memory.title, source_group_id
                ));
                continue;
            };
            let id = next_memory_id(&s.memories);
            if id <= 0 || s.memories.iter().any(|existing| existing.id == id) {
                report
                    .errors
                    .push("本地记忆 id 空间已耗尽，恢复停止".into());
                break;
            }
            // 先把图片写盘、等写命令通过后再挂到 memory 上；被拒绝时删掉刚写的文件，
            // 避免孤儿文件堆积和 restored_images 计数虚高。
            let mut restored_paths: Vec<String> = Vec::new();
            if !embedded_images.is_empty() {
                let dir = pronto_core::paths::file("backup_images");
                if let Err(err) = std::fs::create_dir_all(&dir) {
                    report.errors.push(format!(
                        "记忆「{}」创建内嵌图片目录失败：{err}",
                        memory.title
                    ));
                } else {
                    restored_paths.reserve(embedded_images.len());
                    for (img_idx, img) in embedded_images.into_iter().enumerate() {
                        let safe = sanitize_backup_image_name(&img.name, id, img_idx);
                        let out = dir.join(format!("{id}_{safe}"));
                        match std::fs::write(&out, &img.bytes) {
                            Ok(()) => restored_paths.push(out.to_string_lossy().into_owned()),
                            Err(err) => report.errors.push(format!(
                                "记忆「{}」写入内嵌图片 #{} 失败：{err}",
                                memory.title,
                                img_idx + 1
                            )),
                        }
                    }
                }
            }
            let now = now_ms();
            memory.id = id;
            memory.group_id = group_id;
            if memory.created_at <= 0 {
                memory.created_at = now;
            }
            if memory.updated_at <= 0 {
                memory.updated_at = now;
            }
            if memory.category.trim().is_empty() {
                memory.category = "note".into();
            }
            if memory.source.trim().is_empty() {
                memory.source = "manual".into();
            }
            let accepted = match repository::submit(MemoryCommand::create(memory.clone())) {
                SubmitOutcome::Queued { .. } => true,
                SubmitOutcome::Duplicate => {
                    report.errors.push(format!(
                        "记忆「{}」的写命令 requestId 重复，未入队",
                        memory.title
                    ));
                    false
                }
                SubmitOutcome::Rejected(reason) => {
                    report
                        .errors
                        .push(format!("记忆「{}」写命令被拒绝：{reason}", memory.title));
                    false
                }
            };
            if accepted {
                if !restored_paths.is_empty() {
                    report.restored_images += restored_paths.len();
                    memory.thumbnail_path = restored_paths.first().cloned();
                    memory.images = restored_paths;
                }
                s.memories.push(memory);
                report.imported_memories += 1;
            } else {
                for path in &restored_paths {
                    let _ = std::fs::remove_file(path);
                }
            }
        }

        for mut snap in snaps {
            let next_snap_id = s
                .snaps
                .iter()
                .map(|existing| existing.id)
                .max()
                .unwrap_or(0)
                .saturating_add(1)
                .max(1);
            snap.id = next_snap_id;
            if snap.captured_at <= 0 {
                snap.captured_at = now_ms();
            }
            if snap.category.trim().is_empty() {
                snap.category = "OTHER".into();
            }
            if snap.trigger.trim().is_empty() {
                snap.trigger = "manual".into();
            }
            match repository::submit(MemoryCommand::create_snap(snap.clone())) {
                SubmitOutcome::Queued { .. } => {
                    s.snaps.push(snap);
                    report.imported_snaps += 1;
                }
                SubmitOutcome::Duplicate => report
                    .errors
                    .push(format!("识记「{}」写命令 requestId 重复，未入队", snap.title)),
                SubmitOutcome::Rejected(reason) => report
                    .errors
                    .push(format!("识记「{}」写命令被拒绝：{reason}", snap.title)),
            }
        }

        if report.imported_memories > 0 {
            publish_mcp_snapshot(&s.memories);
        }
        drop(s);

        report.restored_sessions = self.restore_chat_sessions(sessions, &mut report.errors);
        if report.imported_groups > 0
            || report.imported_memories > 0
            || report.imported_snaps > 0
            || report.restored_sessions > 0
        {
            crate::request_command_consume();
        }
        report
    }

    fn restore_chat_sessions(&self, sessions: Vec<ChatSession>, errors: &mut Vec<String>) -> usize {
        if sessions.is_empty() {
            return 0;
        }
        let mut s = self.lock();
        let mut chats = s.chats.clone();
        let mut next_id = chats
            .iter()
            .map(|chat| chat.id)
            .max()
            .unwrap_or(0)
            .saturating_add(1)
            .max(1)
            .max(s.next_chat_id);
        let mut restored = 0;
        let mut newly_restored = Vec::new();
        for mut session in sessions {
            if chats.iter().any(|chat| chat.id == next_id) {
                errors.push("本地会话 id 空间已耗尽，剩余会话已跳过".into());
                break;
            }
            session.id = next_id;
            next_id = next_id.saturating_add(1);
            newly_restored.push(session.clone());
            chats.push(session);
            restored += 1;
        }
        if restored == 0 {
            return 0;
        }
        match persist_chats(&chats) {
            Ok(()) => {
                for session in &newly_restored {
                    if let SubmitOutcome::Rejected(reason) =
                        repository::submit(MemoryCommand::upsert_session(session_to_payload(session)))
                    {
                        errors.push(format!(
                            "会话「{}」已存本地，但入队 Room 命令失败：{reason}",
                            session.title
                        ));
                    }
                }
                s.chats = chats;
                s.next_chat_id = next_id;
                restored
            }
            Err(e) => {
                errors.push(format!("本地会话写入失败，未更新内存：{e}"));
                0
            }
        }
    }

    /// 写出备份文件到应用私有目录，返回绝对路径。
    pub fn write_backup_file(&self) -> Result<String, String> {
        let json = self.export_json();
        let path = pronto_core::paths::file("backup-export.json");
        std::fs::write(&path, &json).map_err(|e| e.to_string())?;
        Ok(path.to_string_lossy().into_owned())
    }

    /// 加密导出（SGB1 / PBKDF2+AES-GCM，对齐 Kotlin BackupManager）。
    pub fn write_encrypted_backup(&self, password: &str) -> Result<String, String> {
        if password.len() < 8 {
            return Err("密码至少 8 位".into());
        }
        let cfg = pronto_core::webdav::load_config();
        let json = self.export_json_opts(cfg.scope(), cfg.auto_include_images);
        let blob = pronto_core::backup::encrypt(&json, password).map_err(|e| e.to_string())?;
        let path = pronto_core::paths::file("backup-encrypted.sgbk");
        std::fs::write(&path, &blob).map_err(|e| e.to_string())?;
        Ok(path.to_string_lossy().into_owned())
    }

    // ── 历史会话 ──────────────────────────────────────────

    pub fn list_chats(&self) -> Vec<ChatSession> {
        let mut s = self.lock();
        let mut c = s.chats.clone();
        c.sort_by(|a, b| b.updated_at.cmp(&a.updated_at));
        c
    }

    pub fn get_chat(&self, id: i64) -> Option<ChatSession> {
        self.lock().chats.iter().find(|c| c.id == id).cloned()
    }

    /// 保存/更新会话；`id=0` 新建。返回最终 id。
    pub fn save_chat(&self, mut session: ChatSession) -> i64 {
        let mut s = self.lock();
        let now = now_ms();
        session.updated_at = now;
        if session.id <= 0 {
            let mut id = s.next_chat_id.max(1);
            while s.chats.iter().any(|c| c.id == id) {
                id = id.saturating_add(1);
            }
            s.next_chat_id = id.saturating_add(1);
            session.id = id;
            s.chats.push(session.clone());
        } else if let Some(slot) = s.chats.iter_mut().find(|c| c.id == session.id) {
            *slot = session.clone();
        } else {
            let mut id = s.next_chat_id.max(1);
            while s.chats.iter().any(|c| c.id == id) {
                id = id.saturating_add(1);
            }
            s.next_chat_id = id.saturating_add(1);
            session.id = id;
            s.chats.push(session.clone());
        }
        self.submit(
            "upsert_session",
            MemoryCommand::upsert_session(session_to_payload(&session)),
        );
        drop(s);
        let _ = persist_chats(&self.lock().chats);
        session.id
    }

    /// 用一份外部会话替换内存里的聊天列表（owner 首启从 Room 导入时用）。
    pub fn replace_chats(&self, chats: Vec<ChatSession>) {
        let mut s = self.lock();
        s.next_chat_id = chats
            .iter()
            .map(|chat| chat.id)
            .max()
            .unwrap_or(0)
            .saturating_add(1)
            .max(1);
        s.chats = chats;
    }

    pub fn delete_chat(&self, id: i64) -> bool {
        let mut s = self.lock();
        let before = s.chats.len();
        s.chats.retain(|c| c.id != id);
        let removed = s.chats.len() != before;
        if removed {
            let _ = persist_chats(&s.chats);
            self.submit("delete_session", MemoryCommand::delete_session(id));
        }
        removed
    }

    /// 分组名（范围弹层用）。
    pub fn group_name(&self, id: i64) -> Option<String> {
        self.lock()
            .groups
            .iter()
            .find(|g| g.id == id)
            .map(|g| g.name.clone())
    }

    pub fn is_remote(&self) -> bool {
        self.lock().remote
    }

    fn lock(&self) -> std::sync::MutexGuard<'_, Session> {
        self.0.lock().expect("store poisoned")
    }

    // ── 记忆 ──────────────────────────────────────────────

    /// 未删除；已解锁隐私时可含 privacy 条目。
    /// 若通知记忆开启了「独立空间存放」，带 `space:notification` 标签的通知记忆不在主页混排。
    pub fn list(&self) -> Vec<Memory> {
        let include_privacy = crate::prefs::privacy_unlocked() && crate::prefs::get().privacy_on;
        let hide_notification_space = crate::notification_memory::load_config().separate_space;
        let s = self.lock();
        let mut items: Vec<Memory> = s
            .memories
            .iter()
            .filter(|m| {
                m.deleted_at.is_none()
                    && (include_privacy || !m.privacy)
                    && (!hide_notification_space
                        || !m
                            .tags
                            .iter()
                            .any(|t| t == crate::notification_memory::SEPARATE_SPACE_TAG))
            })
            .cloned()
            .collect();
        items.sort_by(|a, b| b.updated_at.cmp(&a.updated_at));
        items
    }

    /// 通知记忆独立空间：返回带 `space:notification` 标签或 `source == "notification"` 的未删除记忆。
    pub fn list_notification_space(&self) -> Vec<Memory> {
        let s = self.lock();
        let mut items: Vec<Memory> = s
            .memories
            .iter()
            .filter(|m| {
                m.deleted_at.is_none()
                    && (m.source == "notification"
                        || m.tags
                            .iter()
                            .any(|t| t == crate::notification_memory::SEPARATE_SPACE_TAG))
            })
            .cloned()
            .collect();
        items.sort_by(|a, b| b.updated_at.cmp(&a.updated_at));
        items
    }

    /// 回收站保留天数（与 Kotlin 版 `TRASH_KEEP_DAYS` 一致）。
    pub const TRASH_KEEP_DAYS: i64 = 30;

    /// 彻底删除超过保留期的回收站条目，返回删除条数。
    ///
    /// Kotlin 版在启动时调 `purgeExpiredTrash`，Rust 版之前只有「剩 N 天」的展示，
    /// 没有真清理——两边行为不一致，这里补齐（启动时调一次）。
    pub fn purge_expired_trash(&self) -> usize {
        const DAY_MS: i64 = 86_400_000;
        let cutoff = now_ms() - Self::TRASH_KEEP_DAYS * DAY_MS;
        let expired: Vec<i64> = {
            let session = self.0.lock().expect("store poisoned");
            session
                .memories
                .iter()
                .filter(|m| m.deleted_at.is_some_and(|at| at < cutoff))
                .map(|m| m.id)
                .collect()
        };
        expired
            .into_iter()
            .filter(|id| {
                // 收集与执行之间可能已被用户从回收站恢复：purge 前复查删除时间。
                let still_expired = {
                    let session = self.0.lock().expect("store poisoned");
                    session
                        .memories
                        .iter()
                        .any(|m| m.id == *id && m.deleted_at.is_some_and(|at| at < cutoff))
                };
                still_expired && self.purge(*id)
            })
            .count()
    }

    /// 回收站：已软删，按删除时间倒序；未解锁隐私时不返回隐私条目（与 Kotlin 版一致）。
    pub fn trash(&self) -> Vec<Memory> {
        let include_privacy = crate::prefs::privacy_unlocked() && crate::prefs::get().privacy_on;
        let s = self.lock();
        let mut items: Vec<Memory> = s
            .memories
            .iter()
            .filter(|m| m.deleted_at.is_some() && (include_privacy || !m.privacy))
            .cloned()
            .collect();
        items.sort_by(|a, b| b.deleted_at.cmp(&a.deleted_at));
        items
    }

    /// 回收站里被隐藏的隐私条目数（未解锁时用于提示「N 条隐私记忆已隐藏」）。
    pub fn hidden_trash_count(&self) -> usize {
        let include_privacy = crate::prefs::privacy_unlocked() && crate::prefs::get().privacy_on;
        if include_privacy {
            return 0;
        }
        self.lock()
            .memories
            .iter()
            .filter(|m| m.deleted_at.is_some() && m.privacy)
            .count()
    }

    pub fn get(&self, id: i64) -> Option<Memory> {
        self.lock().memories.iter().find(|m| m.id == id).cloned()
    }

    /// 外部路由使用的可见读取：回收站与未解锁隐私记忆不可直达。
    pub fn get_visible(&self, id: i64) -> Option<Memory> {
        let include_privacy = crate::prefs::privacy_unlocked() && crate::prefs::get().privacy_on;
        self.lock()
            .memories
            .iter()
            .find(|m| m.id == id && m.deleted_at.is_none() && (include_privacy || !m.privacy))
            .cloned()
    }

    /// 把写意图交给仓库（P2-4）；失败只记日志，不回滚内存镜像。
    fn submit(&self, op: &str, command: MemoryCommand) {
        // 样例数据不是用户库：绝不能把 sample id 写进主包 Room。
        if !cfg!(test) && !repository::snapshot().source.is_real() {
            note_submit(
                op,
                &SubmitOutcome::Rejected("当前是样例数据，写入已禁用".into()),
            );
            return;
        }
        note_submit(op, &repository::submit(command));
    }

    /// MCP/外部 Agent 使用的可靠新建：只有写命令成功入队才更新内存镜像。
    ///
    /// 普通 UI 走 [`Store::insert`] 的乐观写入；外部调用必须知道持久化意图是否被接受，
    /// 因此不能把队列已满/磁盘写失败误报为成功。
    pub fn insert_checked(&self, mut memory: Memory) -> Result<Memory, String> {
        if !repository::snapshot().source.is_real() {
            return Err("当前是样例数据，外部写入已禁用".into());
        }
        let mut s = self.lock();
        let next = next_memory_id(&s.memories);
        let now = now_ms();
        memory.id = next;
        if memory.created_at <= 0 {
            memory.created_at = now;
        }
        memory.updated_at = now;
        memory.deleted_at = None;
        match repository::submit(MemoryCommand::create(memory.clone())) {
            SubmitOutcome::Queued { .. } => {
                s.memories.push(memory.clone());
                publish_mcp_snapshot(&s.memories);
                // 通知桥/外部写入不经过 UI 事件：必须 bump 世代让当前页重新取数。
                bump_generation();
                crate::request_command_consume();
                Ok(memory)
            }
            SubmitOutcome::Duplicate => Err("写命令 requestId 重复，未写入".into()),
            SubmitOutcome::Rejected(reason) => Err(format!("写命令被拒绝：{reason}")),
        }
    }

    /// 新建；`id` 取库水位（含软删行）与镜像水位的较大者，Room 侧按 id 写入。
    pub fn insert(&self, mut memory: Memory) -> Memory {
        let mut s = self.lock();
        let next = next_memory_id(&s.memories);
        let now = now_ms();
        memory.id = next;
        if memory.created_at <= 0 {
            memory.created_at = now;
        }
        memory.updated_at = now;
        memory.deleted_at = None;
        self.submit("insert", MemoryCommand::create(memory.clone()));
        s.memories.push(memory.clone());
        publish_mcp_snapshot(&s.memories);
        bump_generation();
        memory
    }

    /// 按 id 覆盖更新；找不到返回 `None`。
    pub fn update(&self, memory: Memory) -> Option<Memory> {
        let mut s = self.lock();
        let now = now_ms();
        let slot = s.memories.iter_mut().find(|m| m.id == memory.id)?;
        let mut next = memory;
        if next.created_at <= 0 {
            next.created_at = slot.created_at;
        }
        next.updated_at = now;
        *slot = next.clone();
        self.submit("update", MemoryCommand::update(next.clone()));
        publish_mcp_snapshot(&s.memories);
        Some(next)
    }

    /// 软删除（标 `deleted_at`）。
    pub fn soft_delete(&self, id: i64) -> bool {
        let mut s = self.lock();
        let Some(slot) = s.memories.iter_mut().find(|m| m.id == id) else {
            return false;
        };
        if slot.deleted_at.is_some() {
            return true;
        }
        let at = now_ms();
        slot.deleted_at = Some(at);
        let had_reminder = slot.has_reminder();
        self.submit("soft_delete", MemoryCommand::soft_delete(id, at));
        if had_reminder {
            // 软删时同步撤销提醒：否则回收站条目的通知还会响一次，恢复后旧闹钟复活。
            self.submit(
                "set_reminder",
                MemoryCommand::set_reminder(id, 0, 0, 0),
            );
        }
        publish_mcp_snapshot(&s.memories);
        drop(s);
        if had_reminder {
            self.persist_reminders();
        }
        true
    }

    /// 从回收站恢复。
    pub fn restore(&self, id: i64) -> bool {
        let mut s = self.lock();
        let at = now_ms();
        let Some(slot) = s.memories.iter_mut().find(|m| m.id == id) else {
            return false;
        };
        slot.deleted_at = None;
        slot.updated_at = at;
        self.submit("restore", MemoryCommand::restore(id, at));
        publish_mcp_snapshot(&s.memories);
        true
    }

    /// 彻底删除。
    pub fn purge(&self, id: i64) -> bool {
        let mut s = self.lock();
        let before = s.memories.len();
        s.memories.retain(|m| m.id != id);
        let removed = s.memories.len() != before;
        if removed {
            self.submit("purge", MemoryCommand::purge(id));
            publish_mcp_snapshot(&s.memories);
        }
        removed
    }

    /// 关键词搜索（标题/内容/标签，大小写不敏感）。
    pub fn search(&self, query: &str) -> Vec<Memory> {
        let q = query.trim().to_lowercase();
        if q.is_empty() {
            return self.list();
        }
        self.list()
            .into_iter()
            .filter(|m| {
                m.title.to_lowercase().contains(&q)
                    || m.content.to_lowercase().contains(&q)
                    || m.tags.iter().any(|t| t.to_lowercase().contains(&q))
            })
            .collect()
    }

    /// 提醒列表：有 reminderAt 的未删除记忆，按时间升序（与 Kotlin reminders 一致）。
    pub fn list_reminders(&self) -> Vec<Memory> {
        let mut items: Vec<Memory> = self
            .list()
            .into_iter()
            .filter(|m| m.has_reminder())
            .collect();
        items.sort_by_key(|m| m.reminder_at);
        items
    }

    /// 设置/清除提醒（0 = 清除）。返回是否命中该条。
    /// 同时把全量提醒写到 `files/reminders.json`，Kotlin `ReminderSync` 读它排 Alarm。
    pub fn set_reminder(&self, id: i64, at: i64, lead_min: i32, repeat: i32) -> bool {
        let updated_at = now_ms();
        {
            let mut s = self.lock();
            let Some(slot) = s.memories.iter_mut().find(|m| m.id == id) else {
                return false;
            };
            slot.reminder_at = at;
            if at > 0 {
                slot.reminder_lead_min = lead_min;
                slot.reminder_repeat = repeat;
            }
            slot.updated_at = updated_at;
        }
        self.submit(
            "set_reminder",
            MemoryCommand::set_reminder(id, at, lead_min, repeat),
        );
        self.persist_reminders();
        true
    }

    /// 导出全部有提醒的记忆 → reminders.json（Kotlin ReminderSync 消费）。
    pub fn persist_reminders(&self) {
        #[derive(serde::Serialize)]
        struct R {
            id: i64,
            at: i64,
            #[serde(rename = "leadMin")]
            lead_min: i32,
            repeat: i32,
            title: String,
            content: String,
        }
        // 必须用全量记忆（不过滤隐私/通知空间）：ReminderSync 会把 reminders.json
        // 里消失的 id 当作「已删除」取消闹钟。若这里按可见性过滤，锁定隐私进前台
        // 时会把隐私记忆的提醒整个抹掉。
        let items: Vec<R> = {
            let s = self.lock();
            s.memories
                .iter()
                .filter(|m| m.deleted_at.is_none() && m.has_reminder())
                .map(|m| R {
                    id: m.id,
                    at: m.reminder_at,
                    lead_min: m.reminder_lead_min,
                    repeat: m.reminder_repeat,
                    title: m.title.clone(),
                    content: m.content.clone(),
                })
                .collect()
        };
        let path = pronto_core::paths::file("reminders.json");
        if let Ok(json) = serde_json::to_string_pretty(&items) {
            let _ = std::fs::write(path, json);
        }
    }

    // ── 分组 ──────────────────────────────────────────────

    pub fn list_groups(&self) -> Vec<Group> {
        let s = self.lock();
        let mut g = s.groups.clone();
        g.sort_by_key(|x| x.created_at);
        // P3-S13：用户排序优先；未列出的分组按创建时间追加在后面。
        let order = crate::prefs::get().group_order();
        if !order.is_empty() {
            let rank = |id: i64| order.iter().position(|x| *x == id).unwrap_or(usize::MAX);
            g.sort_by_key(|x| rank(x.id));
        }
        g
    }

    pub fn insert_group(&self, name: &str) -> Group {
        let mut s = self.lock();
        let mut id = s.next_group_id.max(1);
        while s.groups.iter().any(|g| g.id == id) {
            id = id.saturating_add(1);
        }
        s.next_group_id = id.saturating_add(1);
        let g = Group {
            id,
            name: name.trim().to_string(),
            created_at: now_ms(),
        };
        s.groups.push(g.clone());
        self.submit("create_group", MemoryCommand::create_group(g.clone()));
        g
    }

    pub fn rename_group(&self, id: i64, name: &str) -> bool {
        let mut s = self.lock();
        let Some(g) = s.groups.iter_mut().find(|g| g.id == id) else {
            return false;
        };
        g.name = name.trim().to_string();
        self.submit("rename_group", MemoryCommand::rename_group(id, name));
        true
    }

    pub fn delete_group(&self, id: i64) -> bool {
        let mut s = self.lock();
        let before = s.groups.len();
        s.groups.retain(|g| g.id != id);
        // 组内记忆 groupId 归 0（未分组）
        for m in s.memories.iter_mut() {
            if m.group_id == id {
                m.group_id = 0;
            }
        }
        let removed = s.groups.len() != before;
        if removed {
            self.submit("delete_group", MemoryCommand::delete_group(id));
        }
        removed
    }

    /// 组内未删除记忆数。
    pub fn count_in_group(&self, group_id: i64) -> usize {
        self.lock()
            .memories
            .iter()
            .filter(|m| m.group_id == group_id && m.deleted_at.is_none())
            .count()
    }
}

fn chat_path() -> std::path::PathBuf {
    pronto_core::paths::file("chat_history.json")
}

fn load_chats() -> Option<Vec<ChatSession>> {
    load_chats_result().ok().flatten()
}

/// `chat_history.json` 的读取结果：不存在 / 读取成功 / 文件损坏。
///
/// 损坏必须与「不存在」区分开：导入路径会据此先备份损坏文件，而不是
/// 把它当成空历史直接覆盖，导致 Rust 侧新会话全部丢失。
fn load_chats_result() -> Result<Option<Vec<ChatSession>>, String> {
    let path = chat_path();
    let text = match std::fs::read_to_string(&path) {
        Ok(text) => text,
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(None),
        Err(e) => return Err(e.to_string()),
    };
    serde_json::from_str::<Vec<ChatSession>>(&text)
        .map(Some)
        .map_err(|e| e.to_string())
}

fn persist_chats(chats: &[ChatSession]) -> Result<(), String> {
    let json = serde_json::to_string_pretty(chats).map_err(|e| e.to_string())?;
    std::fs::write(chat_path(), json).map_err(|e| e.to_string())
}

/// P5 owner 接管：用 Room 里导出的会话初始化本地聊天历史。
///
/// 只在本地 `chat_history.json` 还不存在（或为空）时生效，避免覆盖用户在
/// Rust 版里新产生的对话。返回导入的会话数。
pub fn import_chats_from_json(text: &str) -> usize {
    let Ok(chats) = serde_json::from_str::<Vec<ChatSession>>(text) else {
        return 0;
    };
    if chats.is_empty() {
        return 0;
    }
    match load_chats_result() {
        Ok(Some(existing)) if !existing.is_empty() => return 0,
        Ok(_) => {}
        Err(err) => {
            // 本地聊天历史损坏：先备份原文件再导入，不静默覆盖。
            let stamp = std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .map(|d| d.as_secs())
                .unwrap_or(0);
            let backup = chat_path().with_file_name(format!("chat_history.corrupt-{stamp}.json"));
            let _ = std::fs::rename(chat_path(), &backup);
            eprintln!(
                "chat_history.json 损坏（{err}），已备份到 {}，将用 Room 历史重新导入",
                backup.display()
            );
        }
    }
    let _ = persist_chats(&chats);
    if let Some(store) = GLOBAL.get() {
        store.replace_chats(chats.clone());
    }
    chats.len()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn insert_assigns_incrementing_ids() {
        let store = Store::with_sample();
        let before = store.list().len();
        let a = store.insert(Memory {
            title: "a".into(),
            ..Default::default()
        });
        let b = store.insert(Memory {
            title: "b".into(),
            ..Default::default()
        });
        assert!(b.id > a.id);
        assert_eq!(store.list().len(), before + 2);
        assert!(a.created_at > 0);
    }

    #[test]
    fn soft_delete_and_restore() {
        let store = Store::with_sample();
        let id = store.list()[0].id;
        assert!(store.soft_delete(id));
        assert!(store.list().iter().all(|m| m.id != id));
        assert_eq!(store.trash().len(), 1);
        assert!(store.restore(id));
        assert!(store.list().iter().any(|m| m.id == id));
        assert!(store.trash().is_empty());
    }

    #[test]
    fn search_matches_title_and_tag() {
        let store = Store::with_sample();
        assert!(!store.search("咖啡").is_empty());
        assert!(!store.search("阿雅").is_empty());
        assert!(store.search("不存在的词xyz").is_empty());
    }

    #[test]
    fn groups_crud_and_count() {
        let store = Store::with_sample();
        let g = store.insert_group("旅行");
        assert!(store.rename_group(g.id, "旅途"));
        assert_eq!(store.count_in_group(g.id), 0);
        assert!(store.delete_group(g.id));
        assert!(store.list_groups().iter().all(|x| x.id != g.id));
    }

    #[test]
    fn purge_removes_forever() {
        let store = Store::with_sample();
        let id = store.list()[0].id;
        store.soft_delete(id);
        assert!(store.purge(id));
        assert!(store.get(id).is_none());
        assert!(store.trash().is_empty());
    }

    // ── P2-3/P2-4：写命令队列 ─────────────────────────────

    #[test]
    fn mutations_queue_write_commands() {
        let store = Store::with_sample();
        let title = format!("queue-probe-{}", repository::next_request_id("t"));
        let memory = store.insert(Memory {
            title: title.clone(),
            ..Default::default()
        });

        let queued = repository::peek(repository::MAX_PENDING);
        let create = queued
            .iter()
            .find(|c| c.memory.as_ref().is_some_and(|m| m.title == title))
            .expect("insert 应落一条 memory.create 命令");
        assert_eq!(create.kind(), repository::kind::MEMORY_CREATE);
        assert_eq!(create.memory.as_ref().expect("memory").id, memory.id);

        assert!(store.soft_delete(memory.id));
        let queued = repository::peek(repository::MAX_PENDING);
        let deletes = queued
            .iter()
            .filter(|c| c.kind() == repository::kind::MEMORY_SOFT_DELETE && c.id == Some(memory.id))
            .count();
        assert_eq!(deletes, 1, "软删应落恰好一条 memory.softDelete 命令");
    }

    #[test]
    fn group_mutations_queue_write_commands() {
        let store = Store::with_sample();
        let name = format!("队列分组-{}", repository::next_request_id("g"));
        let group = store.insert_group(&name);
        let queued = repository::peek(repository::MAX_PENDING);
        let created = queued
            .iter()
            .find(|c| {
                c.kind() == repository::kind::GROUP_CREATE
                    && c.group.as_ref().is_some_and(|g| g.id == group.id)
            })
            .expect("insert_group 应落一条 group.create 命令");
        assert_eq!(created.group.as_ref().expect("group").name, name);
    }

    #[test]
    fn refresh_is_refused_while_commands_pending() {
        let store = global();
        let id = store
            .insert(Memory {
                title: format!("refresh-probe-{}", now_ms()),
                ..Default::default()
            })
            .id;
        assert!(repository::pending() > 0);
        assert!(
            !refresh_from_repository(),
            "有未消费命令时不得用快照覆盖内存"
        );
        assert!(store.get(id).is_some(), "乐观写入不能被快照冲掉");
    }

    #[test]
    fn apply_snapshot_replaces_view_and_normalizes() {
        let store = Store::with_sample();
        let before = store.list().len();
        store.apply_snapshot(Snapshot {
            memories: vec![Memory {
                id: 9_001,
                title: "外来数据".into(),
                ..Default::default()
            }],
            groups: vec![],
            source: SnapshotSource::Remote,
        });
        assert_eq!(store.list().len(), 1);
        assert_ne!(before, 1);
        let memory = store.get(9_001).expect("快照内的记忆");
        assert_eq!(memory.category, "note", "空 category 应补齐");
        assert_eq!(memory.source, "manual", "空 source 应补齐");
        let exported: serde_json::Value =
            serde_json::from_str(&store.export_json()).expect("导出 JSON");
        assert_eq!(exported["app"], "diary");
        assert_eq!(exported["format"], BACKUP_FORMAT);
        assert_eq!(exported["version"], BACKUP_VERSION);
        assert_eq!(exported["scope"], "ALL");
        assert_eq!(exported["snaps"], serde_json::json!([]));
        assert_eq!(exported["memories"][0]["imageData"], serde_json::json!([]));
        assert_eq!(exported["memories"][0]["reminderAt"], 0);
    }

    #[test]
    fn export_json_maps_local_chats_to_kotlin_sessions() {
        let store = Store::sample_only();
        {
            let mut session = store.0.lock().expect("store");
            session.chats.clear();
            session.chats.push(ChatSession {
                id: 7,
                title: "备份会话".into(),
                updated_at: 30,
                messages: vec![
                    ChatMessage {
                        role: "user".into(),
                        content: "第一条".into(),
                        at: 10,
                        images: vec!["/tmp/a.jpg".into()],
                    },
                    ChatMessage {
                        role: "assistant".into(),
                        content: "回复".into(),
                        at: 20,
                        images: Vec::new(),
                    },
                ],
            });
        }
        let exported: serde_json::Value =
            serde_json::from_str(&store.export_json()).expect("导出 JSON");
        assert_eq!(exported["sessions"][0]["title"], "备份会话");
        assert_eq!(exported["sessions"][0]["createdAt"], 10);
        assert_eq!(exported["sessions"][0]["updatedAt"], 30);
        assert_eq!(exported["sessions"][0]["messages"][0]["sortOrder"], 0);
        assert_eq!(exported["sessions"][0]["messages"][1]["createdAt"], 20);
    }

    #[test]
    fn parse_backup_accepts_legacy_and_kotlin_envelopes() {
        let legacy = parse_backup_json(
            r#"{
                "memories":[{"id":9,"title":"旧包","groupId":4}],
                "groups":[{"id":4,"name":"旧分组"}],
                "sessions":[{"id":3,"title":"旧会话","updatedAt":20,"messages":[
                    {"role":"user","content":"本地消息","at":10,"images":[]}
                ]}]
            }"#,
        )
        .expect("旧 Rust 包");
        assert_eq!(legacy.memories.len(), 1);
        assert_eq!(legacy.memories()[0].id, 9);
        assert_eq!(legacy.groups()[0].id, 4);
        assert_eq!(legacy.sessions()[0].messages[0].at, 10);
        assert!(legacy.errors().is_empty());

        let kotlin = parse_backup_json(
            r#"{
                "app":"diary","format":"shiguang-backup","version":2,"scope":"ALL",
                "groups":[{"id":41,"name":"旅行"}],
                "memories":[{"title":"新包","groupId":41,"imageData":[],"reminderAt":123,"reminderLeadMin":15,"reminderRepeat":2}],
                "sessions":[{"title":"对话","createdAt":1,"updatedAt":3,"messages":[
                    {"role":"assistant","content":"后","sortOrder":2,"createdAt":3},
                    {"role":"user","content":"先","sortOrder":1,"createdAt":2}
                ]}],"snaps":[]}"#,
        )
        .expect("Kotlin v2 包");
        assert_eq!(kotlin.memories()[0].reminder_at, 123);
        assert_eq!(kotlin.memories()[0].reminder_lead_min, 15);
        assert_eq!(kotlin.memories()[0].reminder_repeat, 2);
        assert_eq!(kotlin.sessions()[0].messages[0].content, "先");
        assert!(kotlin.errors().is_empty());
        assert!(parse_backup_json(
            r#"{"app":"diary","format":"shiguang-backup","version":3,"memories":[],"groups":[]}"#
        )
        .is_err());
    }

    #[test]
    fn restore_queues_fresh_ids_and_remaps_groups() {
        let store = Store::sample_only();
        let tag = repository::next_request_id("backup-restore-test");
        let json = serde_json::json!({
            "app": "diary",
            "format": BACKUP_FORMAT,
            "version": BACKUP_VERSION,
            "scope": "ALL",
            "groups": [{ "id": 900, "name": format!("备份分组-{tag}") }],
            "memories": [{
                "title": format!("备份记忆-{tag}"),
                "content": "正文",
                "groupId": 900,
                "reminderAt": 1_800_000_000_000i64,
                "reminderLeadMin": 20,
                "reminderRepeat": 3
            }],
            "sessions": [],
            "snaps": []
        })
        .to_string();
        let report = store.restore_backup_json(&json).expect("恢复备份");
        assert_eq!(report.imported_groups, 1);
        assert_eq!(report.imported_memories, 1);
        assert!(report.errors.is_empty(), "{:?}", report.errors);

        let group = store
            .list_groups()
            .into_iter()
            .find(|group| group.name == format!("备份分组-{tag}"))
            .expect("本地分组镜像");
        assert_ne!(group.id, 900);
        let memory = store
            .list()
            .into_iter()
            .find(|memory| memory.title == format!("备份记忆-{tag}"))
            .expect("本地记忆镜像");
        assert_ne!(memory.id, 0);
        assert_eq!(memory.group_id, group.id);
        assert_eq!(memory.reminder_at, 1_800_000_000_000);
        assert_eq!(memory.reminder_lead_min, 20);
        assert_eq!(memory.reminder_repeat, 3);

        let queued = repository::peek(repository::MAX_PENDING);
        assert!(queued.iter().any(|command| {
            command.kind() == repository::kind::GROUP_CREATE
                && command
                    .group
                    .as_ref()
                    .is_some_and(|item| item.id == group.id)
        }));
        assert!(queued.iter().any(|command| {
            command.kind() == repository::kind::MEMORY_CREATE
                && command
                    .memory
                    .as_ref()
                    .is_some_and(|item| item.id == memory.id && item.group_id == group.id)
        }));
    }

    #[test]
    fn restore_restores_embedded_images_snaps_and_sessions() {
        let dir = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/test-tmp/restore-full");
        std::fs::create_dir_all(&dir).expect("建临时目录");
        let _ = pronto_core::paths::set_files_dir(&dir);

        let store = Store::sample_only();
        let tag = repository::next_request_id("restore-full");
        let img_b64 = pronto_core::webdav::base64_encode(b"fake-jpeg-bytes");
        let json = serde_json::json!({
            "app": "diary",
            "format": BACKUP_FORMAT,
            "version": BACKUP_VERSION,
            "scope": "ALL",
            "groups": [],
            "memories": [{
                "title": format!("带图记忆-{tag}"),
                "content": "含内嵌图",
                "imageData": [{ "name": "photo.jpg", "data": img_b64 }]
            }],
            "sessions": [{
                "title": format!("恢复会话-{tag}"),
                "createdAt": 100,
                "updatedAt": 200,
                "messages": [{
                    "role": "user",
                    "content": "你好",
                    "sortOrder": 0,
                    "createdAt": 120
                }]
            }],
            "snaps": [{
                "title": format!("恢复识记-{tag}"),
                "summary": "摘要",
                "content": "正文",
                "category": "WORK",
                "tags": ["重要"],
                "sourcePackage": "com.example.work",
                "sourceLabel": "办公",
                "screenTitle": "详情",
                "capturedAt": 300,
                "imagePath": "",
                "trigger": "manual"
            }]
        })
        .to_string();

        let report = store.restore_backup_json(&json).expect("恢复完整备份");
        assert_eq!(report.imported_memories, 1);
        assert_eq!(report.restored_images, 1);
        assert_eq!(report.imported_snaps, 1);
        assert_eq!(report.restored_sessions, 1);
        assert!(report.errors.is_empty(), "{:?}", report.errors);

        let memory = store
            .list()
            .into_iter()
            .find(|m| m.title == format!("带图记忆-{tag}"))
            .expect("带图记忆");
        assert_eq!(memory.images.len(), 1);
        assert_eq!(
            std::fs::read(&memory.images[0]).expect("写出图片"),
            b"fake-jpeg-bytes"
        );
    }

    /// P2-2 端到端：增量 JSON → 合并 → 落盘 → 水位，且坏增量不破坏已有文件。
    #[test]
    fn apply_delta_json_merges_persists_and_keeps_marker() {
        let dir = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/test-tmp/delta-store");
        std::fs::create_dir_all(&dir).expect("建临时目录");
        let _ = pronto_core::paths::set_files_dir(&dir);
        for name in ["remote_payload.json", "sync_marker.json"] {
            let _ = std::fs::remove_file(dir.join(name));
        }

        let first = r#"{"protocolVersion":1,"mode":"delta","serverTime":1000,"since":1,
            "memories":[{"id":7,"title":"增量标题","content":"正文","createdAt":10,"updatedAt":10}],
            "groups":[],"state":[[7,10,null]],"counts":{"memories":1,"groups":0}}"#;
        assert_eq!(apply_delta_json(first), 1);
        assert_eq!(sync_marker_since(), 1000);
        let disk = std::fs::read_to_string(dir.join("remote_payload.json")).expect("落盘副本");
        assert!(disk.contains("增量标题"));
        assert!(disk.contains("\"groups\""));

        // 第二次：该行从 state 里消失 = 已被删除/永久删，本地副本同步丢弃
        let second = r#"{"protocolVersion":1,"mode":"delta","serverTime":2000,"since":1000,
            "memories":[],"groups":[],"state":[],"counts":{"memories":0,"groups":0}}"#;
        assert_eq!(apply_delta_json(second), 0);
        assert_eq!(sync_marker_since(), 2000);

        // 不可信增量：返回 -2，水位与副本都不动（调用方回退全量）
        let broken = r#"{"protocolVersion":1,"mode":"delta","serverTime":3000,"since":2000,
            "memories":[],"groups":[],"state":[[9,1,null]],"counts":{"memories":1,"groups":0}}"#;
        assert_eq!(apply_delta_json(broken), -2);
        assert_eq!(sync_marker_since(), 2000);
        assert!(!std::fs::read_to_string(dir.join("remote_payload.json"))
            .expect("副本还在")
            .contains("\"id\": 9"));
    }

    #[test]
    fn pending_commands_replay_into_snapshot_after_restart() {
        let mut snapshot = Snapshot {
            memories: vec![Memory {
                id: 1,
                content: "旧内容".into(),
                group_id: 2,
                ..Default::default()
            }],
            groups: vec![Group { id: 2, name: "旧分组".into(), ..Default::default() }],
            source: SnapshotSource::Remote,
        };
        let commands = vec![
            MemoryCommand::update(Memory {
                id: 1,
                content: "新内容".into(),
                group_id: 2,
                ..Default::default()
            }),
            MemoryCommand::set_reminder(1, 1234, 5, 1),
            MemoryCommand::rename_group(2, "新分组"),
        ];
        replay_commands(&mut snapshot, &commands);
        assert_eq!(snapshot.memories[0].content, "新内容");
        assert_eq!(snapshot.memories[0].reminder_at, 1234);
        assert_eq!(snapshot.groups[0].name, "新分组");
    }
}
