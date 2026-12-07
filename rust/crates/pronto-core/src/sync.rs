//! P2-2 增量同步：Provider `/export?since=<ms>` 的线格式 + 合并算法 + 水位标记。
//!
//! 为什么在 core 而不是 ui：
//! - 合并算法与渲染无关，放这里才能在宿主上跑单测（`pronto-ui` 的测试二进制在
//!   Windows 上因桌面 WebView 缺 dlltool 起不来，见 PLAN §14）；
//! - 水位标记（`files/sync_marker.json`）是「下次从哪开始拉」的持久契约。
//!
//! 设计要点（为什么不能只按 `updatedAt` 增量）：
//! - Room 的软删/恢复**故意不改** `updatedAt`（保留记忆自己的时间），硬删更不留痕；
//! - 只按时间戳做增量会漏「恢复」「永久删除」两类变化，Rust 的视图会长期偏差；
//! - 所以增量响应里额外带一份 `state`（每行的 `id / updatedAt / deletedAt`，只读元数据），
//!   客户端拿它做三件事：删掉的 drop、恢复的清 `deletedAt`、并校验条数。
//! - `state` 每行约 20 字节，5000 条 ≈ 100 KB，仍远小于全量导出（每行 1–3 KB）。

use std::collections::HashMap;

use crate::model::{Group, Memory};

/// 与 Kotlin `ExportDelta` 对齐；不匹配就请求全量。
pub const SYNC_PROTOCOL_VERSION: u32 = 1;
/// 水位标记文件名（落在 Kotlin 注入的 filesDir 下）。
pub const SYNC_MARKER_FILE: &str = "sync_marker.json";
/// 增量模式的 `mode` 取值；`full` 表示对方回退成全量。
pub const MODE_DELTA: &str = "delta";

/// 一次同步的水位：`since` = 上次响应里的 `serverTime`，下次增量就从这里开始。
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
pub struct SyncMarker {
    #[serde(default = "default_protocol_version")]
    pub protocol_version: u32,
    pub since: i64,
    #[serde(default)]
    pub memory_count: i64,
    #[serde(default)]
    pub group_count: i64,
}

fn default_protocol_version() -> u32 {
    SYNC_PROTOCOL_VERSION
}

/// 缺省模式按增量处理：Kotlin `@Serializable` 在 `encodeDefaults=false` 时会省略
/// 与默认值相同的字段，`mode="delta"` 恰好就是默认值，不能因为缺字段就判成坏增量。
fn default_mode() -> String {
    MODE_DELTA.to_string()
}

impl SyncMarker {
    pub fn new(since: i64, memory_count: i64, group_count: i64) -> Self {
        Self { protocol_version: SYNC_PROTOCOL_VERSION, since, memory_count, group_count }
    }

    /// 读失败/版本不符一律返回 `None` → 调用方回退全量，永不静默沿用坏水位。
    pub fn load(path: &std::path::Path) -> Option<Self> {
        let text = std::fs::read_to_string(path).ok()?;
        let marker: Self = serde_json::from_str(&text).ok()?;
        if marker.protocol_version != SYNC_PROTOCOL_VERSION || marker.since <= 0 {
            return None;
        }
        Some(marker)
    }

    pub fn save(&self, path: &std::path::Path) -> bool {
        let Ok(text) = serde_json::to_string_pretty(self) else {
            return false;
        };
        std::fs::write(path, text).is_ok()
    }
}

#[derive(Debug, Clone, Default, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
pub struct Counts {
    pub memories: i64,
    pub groups: i64,
}

/// 每行的同步元数据：`[id, updatedAt, deletedAt]`（`deletedAt` 为 null 表示未删除）。
///
/// 用扁平数组而不是对象，是为了 5000 行时省掉约 60% 的键名开销。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct StateRow {
    pub id: i64,
    pub updated_at: i64,
    pub deleted_at: Option<i64>,
}

impl StateRow {
    pub fn from_values(values: &[Option<i64>]) -> Option<Self> {
        match values {
            [Some(id), Some(updated_at), deleted_at] => {
                Some(Self { id: *id, updated_at: *updated_at, deleted_at: *deleted_at })
            }
            _ => None,
        }
    }
}

#[derive(Debug, Clone, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MemoryDelta {
    #[serde(default = "default_protocol_version")]
    pub protocol_version: u32,
    #[serde(default = "default_mode")]
    pub mode: String,
    #[serde(default)]
    pub server_time: i64,
    #[serde(default)]
    pub since: i64,
    #[serde(default)]
    pub memories: Vec<Memory>,
    #[serde(default)]
    pub groups: Vec<Group>,
    #[serde(default)]
    pub state: Vec<Vec<Option<i64>>>,
    #[serde(default)]
    pub counts: Counts,
}

impl MemoryDelta {
    pub fn is_delta(&self) -> bool {
        self.protocol_version == SYNC_PROTOCOL_VERSION && self.mode == MODE_DELTA
    }

    pub fn states(&self) -> Vec<StateRow> {
        self.state.iter().filter_map(|row| StateRow::from_values(row)).collect()
    }
}

/// 合并结果。`requested_full` 非空表示这次增量不可信，调用方必须改走全量导出。
#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct MergeReport {
    pub inserted: usize,
    pub updated: usize,
    pub dropped: usize,
    pub restored: usize,
    pub marked_deleted: usize,
    pub requested_full: Option<&'static str>,
}

impl MergeReport {
    pub fn applied(&self) -> usize {
        self.inserted + self.updated
    }
}

/// 把一份增量合进 `memories` / `groups`（原地修改）。
///
/// 顺序很重要：
/// 1. 先按 `memories` 覆盖/插入（内容是权威）；
/// 2. 再按 `state` 删掉对方已经不存在的行（永久删除 + 归档清理）；
/// 3. 最后按 `state.deletedAt` 修正软删/恢复；
/// 4. 条数必须与 `counts` 对上，否则判定这次增量不可信（`requested_full`）。
pub fn merge_delta(
    memories: &mut Vec<Memory>,
    groups: &mut Vec<Group>,
    delta: &MemoryDelta,
) -> MergeReport {
    let mut report = MergeReport::default();
    if !delta.is_delta() {
        report.requested_full = Some("protocol");
        return report;
    }
    let states = delta.states();
    if states.len() != delta.state.len() {
        report.requested_full = Some("state-shape");
        return report;
    }
    if states.len() as i64 != delta.counts.memories {
        report.requested_full = Some("state-count");
        return report;
    }

    let mut index: HashMap<i64, StateRow> = HashMap::with_capacity(states.len());
    for row in &states {
        index.insert(row.id, *row);
    }

    // 1. 变更行 upsert
    for changed in &delta.memories {
        match memories.iter_mut().find(|m| m.id == changed.id) {
            Some(slot) => {
                *slot = changed.clone();
                report.updated += 1;
            }
            None => {
                memories.push(changed.clone());
                report.inserted += 1;
            }
        }
    }

    // 2. 对方已没有的行 = 永久删除
    let before = memories.len();
    memories.retain(|m| index.contains_key(&m.id));
    report.dropped = before - memories.len();

    // 3. 软删 / 恢复对齐
    for memory in memories.iter_mut() {
        let Some(state) = index.get(&memory.id) else {
            continue;
        };
        match (memory.deleted_at, state.deleted_at) {
            // 恢复：内容没变，只是标记反转
            (Some(_), None) => {
                memory.deleted_at = None;
                report.restored += 1;
            }
            // 软删：`state` 里带着删除时间，直接对齐（不必让服务端再发一遍整行）
            (None, Some(at)) => {
                memory.deleted_at = Some(at);
                report.marked_deleted += 1;
            }
            _ => {}
        }
    }

    // 4. 分组是小表，直接整体替换（重命名没有 updatedAt 可用）
    if delta.counts.groups >= 0 {
        *groups = delta.groups.clone();
    }

    memories.sort_by(|a, b| b.updated_at.cmp(&a.updated_at));

    if memories.len() as i64 != delta.counts.memories {
        report.requested_full = Some("count-mismatch");
    }
    if groups.len() as i64 != delta.counts.groups {
        report.requested_full = Some("group-count-mismatch");
    }
    report
}

#[cfg(test)]
mod tests {
    use super::*;

    fn memory(id: i64, updated_at: i64, deleted_at: Option<i64>) -> Memory {
        let mut m = Memory::default();
        m.id = id;
        m.title = format!("m{id}");
        m.content = "内容".into();
        m.updated_at = updated_at;
        m.deleted_at = deleted_at;
        m
    }

    fn delta(
        memories: Vec<Memory>,
        groups: Vec<Group>,
        states: Vec<StateRow>,
        server_time: i64,
        since: i64,
    ) -> MemoryDelta {
        MemoryDelta {
            protocol_version: SYNC_PROTOCOL_VERSION,
            mode: MODE_DELTA.into(),
            server_time,
            since,
            memories,
            groups: groups.clone(),
            state: states
                .iter()
                .map(|s| vec![Some(s.id), Some(s.updated_at), s.deleted_at])
                .collect(),
            counts: Counts { memories: states.len() as i64, groups: groups.len() as i64 },
        }
    }

    #[test]
    fn delta_upserts_new_and_changed_rows() {
        let mut memories = vec![memory(1, 100, None), memory(2, 200, None)];
        let groups = vec![];
        let changed = memory(2, 300, None);
        let added = memory(3, 400, None);
        let d = delta(
            vec![changed, added],
            groups,
            vec![StateRow { id: 1, updated_at: 100, deleted_at: None }, StateRow { id: 2, updated_at: 300, deleted_at: None }, StateRow { id: 3, updated_at: 400, deleted_at: None }],
            500,
            50,
        );
        let report = merge_delta(&mut memories, &mut Vec::new(), &d);
        assert_eq!(report.requested_full, None);
        assert_eq!((report.updated, report.inserted), (1, 1));
        assert_eq!(memories.len(), 3);
        assert_eq!(memories[0].id, 3); // 按 updatedAt 倒序
        assert_eq!(memories.iter().find(|m| m.id == 2).unwrap().updated_at, 300);
    }

    #[test]
    fn delta_drops_rows_missing_from_state() {
        let mut memories = vec![memory(1, 100, None), memory(2, 200, None), memory(3, 300, None)];
        let d = delta(
            vec![],
            vec![],
            vec![StateRow { id: 1, updated_at: 100, deleted_at: None }],
            500,
            50,
        );
        let report = merge_delta(&mut memories, &mut Vec::new(), &d);
        assert_eq!(report.requested_full, None);
        assert_eq!(report.dropped, 2);
        assert_eq!(memories.len(), 1);
        assert_eq!(memories[0].id, 1);
    }

    #[test]
    fn delta_clears_deleted_at_on_restore_without_content() {
        let mut memories = vec![memory(1, 100, Some(150))];
        let d = delta(
            vec![],
            vec![],
            vec![StateRow { id: 1, updated_at: 100, deleted_at: None }],
            500,
            50,
        );
        let report = merge_delta(&mut memories, &mut Vec::new(), &d);
        assert_eq!(report.requested_full, None);
        assert_eq!(report.restored, 1);
        assert_eq!(memories[0].deleted_at, None);
    }

    #[test]
    fn delta_marks_deleted_with_state_timestamp() {
        let mut memories = vec![memory(1, 100, None)];
        // 软删发生在 since 之后 → server 会把行带进 memories，但这里测兜底分支
        let mut deleted = memory(1, 100, Some(480));
        deleted.updated_at = 480;
        let d = delta(
            vec![deleted],
            vec![],
            vec![StateRow { id: 1, updated_at: 480, deleted_at: Some(480) }],
            500,
            50,
        );
        let report = merge_delta(&mut memories, &mut Vec::new(), &d);
        assert_eq!(report.requested_full, None);
        assert_eq!(report.updated, 1);
        assert_eq!(memories[0].deleted_at, Some(480));
    }

    #[test]
    fn delta_aligns_delete_timestamp_from_state_without_row() {
        let mut memories = vec![memory(1, 100, None)];
        // 软删不改 updatedAt：行不会进 `memories`，只能靠 state 的 deletedAt 对齐
        let d = delta(
            vec![],
            vec![],
            vec![StateRow { id: 1, updated_at: 100, deleted_at: Some(90) }],
            500,
            50,
        );
        let report = merge_delta(&mut memories, &mut Vec::new(), &d);
        assert_eq!(report.requested_full, None);
        assert_eq!(report.marked_deleted, 1);
        assert_eq!(memories[0].deleted_at, Some(90));
    }

    #[test]
    fn delta_requests_full_on_count_mismatch() {
        // 本地是空库，服务端声称 2 行却一行内容都没发 → 缺行，必须回退全量
        let mut memories = Vec::new();
        let d = delta(
            vec![],
            vec![],
            vec![
                StateRow { id: 1, updated_at: 100, deleted_at: None },
                StateRow { id: 2, updated_at: 200, deleted_at: None },
            ],
            500,
            50,
        );
        let report = merge_delta(&mut memories, &mut Vec::new(), &d);
        assert_eq!(report.requested_full, Some("count-mismatch"));
    }

    #[test]
    fn delta_tolerates_omitted_defaults_from_kotlin() {
        // kotlinx.serialization 的 `encodeDefaults=false` 会省掉与默认值相同的字段
        // （mode/protocolVersion 正好都是默认值），Rust 侧不能因此判成坏增量。
        let text = r#"{"serverTime":500,"since":10,"memories":[],"groups":[],"state":[]}"#;
        let d: MemoryDelta = serde_json::from_str(text).expect("省略默认字段仍应解析成功");
        assert!(d.is_delta());
        assert_eq!(d.protocol_version, SYNC_PROTOCOL_VERSION);
        assert_eq!(d.counts.memories, 0);
        assert_eq!(d.server_time, 500);
    }

    #[test]
    fn delta_rejects_wrong_protocol_or_mode() {
        let mut memories = vec![memory(1, 100, None)];
        let mut d = delta(vec![], vec![], vec![StateRow { id: 1, updated_at: 100, deleted_at: None }], 500, 50);
        d.mode = "full".into();
        assert_eq!(merge_delta(&mut memories, &mut Vec::new(), &d).requested_full, Some("protocol"));

        let mut d2 = delta(vec![], vec![], vec![StateRow { id: 1, updated_at: 100, deleted_at: None }], 500, 50);
        d2.protocol_version = 99;
        assert_eq!(merge_delta(&mut memories, &mut Vec::new(), &d2).requested_full, Some("protocol"));
    }

    #[test]
    fn delta_replaces_groups_wholesale() {
        let mut memories = Vec::new();
        let mut groups = vec![Group { id: 1, name: "旧".into(), created_at: 1 }];
        let new_groups = vec![
            Group { id: 1, name: "新".into(), created_at: 1 },
            Group { id: 2, name: "第二个".into(), created_at: 2 },
        ];
        let d = delta(vec![], new_groups, vec![], 500, 50);
        let report = merge_delta(&mut memories, &mut groups, &d);
        assert_eq!(report.requested_full, None);
        assert_eq!(groups.len(), 2);
        assert_eq!(groups[0].name, "新");
    }

    #[test]
    fn marker_roundtrip_and_rejects_bad_file() {
        let dir = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../target/test-tmp");
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join("sync_marker_test.json");
        let marker = SyncMarker::new(1_764_000_000_000, 42, 3);
        assert!(marker.save(&path));
        assert_eq!(SyncMarker::load(&path), Some(marker));

        std::fs::write(&path, "{\"since\":0}").unwrap();
        assert_eq!(SyncMarker::load(&path), None);
        std::fs::write(&path, "not json").unwrap();
        assert_eq!(SyncMarker::load(&path), None);
        let _ = std::fs::remove_file(&path);
    }
}
