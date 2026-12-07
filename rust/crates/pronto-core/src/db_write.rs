//! Room 兼容写入层（P2 持久化阶段）。
//!
//! 为什么单独一层：写库是数据安全风险最高的动作，所以把「SQL 文本、列顺序、
//! JSON 编码、Room 指纹校验」这些契约做成**不依赖 SQLite 的纯逻辑**，host 上
//! `cargo test -p pronto-core` 就能锁住；真正连库的部分只在 Android 编译。
//!
//! 阶段约定（`docs/rust/PLAN.md` §5/§6、`docs/rust/P2-write-ownership.md`）：
//! - 并存期（P2–P4）Kotlin Room 仍是唯一写者，本模块只用于**副本库实验**；
//! - 切换后（P5+）Rust 成为唯一写者，届时由本模块承担 `memories` 的增改删；
//! - 两个阶段都遵守同一条硬约束：**绝不 DDL**。Room 的 `room_master_table`
//!   存着实体 schema 的 identity hash，动表结构会让 Kotlin 版（含用户回滚装的
//!   旧版）直接判定 schema 不一致 —— 见实验 E6。

use crate::codec;
use crate::commands::{MemoryCommand, SessionPayload, kind};
use crate::model::{Group, Memory, Snap};

/// Room `AppDatabase` 的 version，对应 `PRAGMA user_version`。
pub const ROOM_SCHEMA_VERSION: i64 = 7;

/// `room_master_table` 里 Room 固定写入的行 id（`RoomOpenHelper` 约定）。
pub const ROOM_MASTER_ROW_ID: i64 = 42;

/// 写实验用的保留 id 区间起点：远离业务雪花 id，且实验结束会删干净。
pub const PROBE_ID_BASE: i64 = 9_800_000_000;

/// 插入 `memories`。列顺序必须等于 [`MEMORY_COLUMNS`]（有单测锁住）。
///
/// 不写 `INSERT OR REPLACE`：Room 的 `@Insert(onConflict = REPLACE)` 语义相同，
/// 但显式分开 INSERT / UPDATE 更容易在日志里定位，也避免无意覆盖 `id` 相同的行。
pub const INSERT_MEMORY_SQL: &str = "INSERT INTO memories (\
id, title, content, createdAt, updatedAt, images, source, thumbnailPath, imageHashes, links, \
category, groupId, reminderAt, reminderLeadMin, reminderRepeat, realtime, privacy, archived, \
deletedAt, tags, imageLabels, birthday) VALUES (\
?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17, ?18, ?19, ?20, ?21, ?22)";

/// 整行更新（`id` 只出现在 WHERE，不允许改主键）。
pub const UPDATE_MEMORY_SQL: &str = "UPDATE memories SET \
title = ?1, content = ?2, createdAt = ?3, updatedAt = ?4, images = ?5, source = ?6, \
thumbnailPath = ?7, imageHashes = ?8, links = ?9, category = ?10, groupId = ?11, \
reminderAt = ?12, reminderLeadMin = ?13, reminderRepeat = ?14, realtime = ?15, privacy = ?16, \
archived = ?17, deletedAt = ?18, tags = ?19, imageLabels = ?20, birthday = ?21 WHERE id = ?22";

/// 软删（进回收站）：与 Kotlin `deletedAt = now` 的口径一致。
pub const SOFT_DELETE_SQL: &str = "UPDATE memories SET deletedAt = ?1, updatedAt = ?2 WHERE id = ?3";

/// 从回收站恢复。
pub const RESTORE_SQL: &str = "UPDATE memories SET deletedAt = NULL, updatedAt = ?1 WHERE id = ?2";

/// 物理删除（回收站 30 天清理、实验清场用）。
pub const PURGE_SQL: &str = "DELETE FROM memories WHERE id = ?1";

/// 设置 / 清除提醒（Kotlin `MemoryDao.setReminderSchedule(id, at, lead, repeat, now)`）。
pub const SET_REMINDER_SQL: &str =
    "UPDATE memories SET reminderAt = ?1, reminderLeadMin = ?2, reminderRepeat = ?3, updatedAt = ?4 WHERE id = ?5";

/// `memories` 下一个可用主键。
///
/// **不能像 Kotlin `MemoryDao.nextId()` 那样只算未删除行**：Room 的软删只是把
/// `deletedAt` 置位，行仍占着主键；UI 侧快照又只含未删除行，若按「可见行 max+1」
/// 分配，撞上软删行就会 `UNIQUE constraint failed: memories.id`（备份恢复踩过）。
pub const NEXT_MEMORY_ID_SQL: &str = "SELECT COALESCE(MAX(id), 0) + 1 FROM memories";

/// 新建分组（`memory_groups`，注意表名不是 groups）。
pub const INSERT_GROUP_SQL: &str = "INSERT INTO memory_groups (id, name, createdAt) VALUES (?1, ?2, ?3)";

/// 重命名分组。
pub const RENAME_GROUP_SQL: &str = "UPDATE memory_groups SET name = ?1 WHERE id = ?2";

/// 删分组前先把它下面的记忆挪回默认分组（对齐 Kotlin `RustCommandClient` 的 delete 语义）。
pub const CLEAR_GROUP_OF_MEMORIES_SQL: &str =
    "UPDATE memories SET groupId = 0, updatedAt = ?1 WHERE groupId = ?2";

/// 删除分组行。
pub const DELETE_GROUP_SQL: &str = "DELETE FROM memory_groups WHERE id = ?1";

/// 截屏记忆写入（`snap.create`；REPLACE 对齐 Kotlin `@Insert(onConflict = REPLACE)`）。
pub const REPLACE_SNAP_SQL: &str = "INSERT OR REPLACE INTO snaps (\
id, title, summary, content, category, tags, sourcePackage, sourceLabel, screenTitle, \
capturedAt, imagePath, elements, trigger) VALUES (\
?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13)";

/// 会话行写入（`session.upsert`）。
pub const REPLACE_SESSION_SQL: &str =
    "INSERT OR REPLACE INTO sessions (id, title, createdAt, updatedAt) VALUES (?1, ?2, ?3, ?4)";

/// 更新会话时先清掉旧消息（Kotlin `messageDao.deleteOf(id)` 的等价语句）。
pub const DELETE_MESSAGES_OF_SESSION_SQL: &str = "DELETE FROM messages WHERE sessionId = ?1";

/// 逐条插入会话消息（`messages.id` 自增，不写显式 id）。
pub const INSERT_MESSAGE_SQL: &str =
    "INSERT INTO messages (sessionId, role, content, sortOrder, images, createdAt) VALUES (?1, ?2, ?3, ?4, ?5, ?6)";

/// 删除会话行。
pub const DELETE_SESSION_SQL: &str = "DELETE FROM sessions WHERE id = ?1";

/// SQLite 参数。存在的意义：让「模型 → 列值」的映射能在没有 SQLite 的 host 上单测。
#[derive(Debug, Clone, PartialEq)]
pub enum Param {
    Null,
    Int(i64),
    Text(String),
    Real(f64),
}

fn opt_text(value: &Option<String>) -> Param {
    match value {
        Some(text) => Param::Text(text.clone()),
        None => Param::Null,
    }
}

fn opt_int(value: Option<i64>) -> Param {
    match value {
        Some(v) => Param::Int(v),
        None => Param::Null,
    }
}

/// `Memory` → 22 个绑定位，顺序同 [`MEMORY_COLUMNS`]。
///
/// JSON 列（images / imageHashes / links / tags / imageLabels）走 [`codec`]，
/// 与 Kotlin `Converters` 的 `JSONArray` 口径一致；`Option` 列落 `NULL` 而不是空串。
pub fn insert_params(memory: &Memory) -> Vec<Param> {
    vec![
        Param::Int(memory.id),
        Param::Text(memory.title.clone()),
        Param::Text(memory.content.clone()),
        Param::Int(memory.created_at),
        Param::Int(memory.updated_at),
        Param::Text(codec::encode_string_list(&memory.images)),
        Param::Text(memory.source.clone()),
        opt_text(&memory.thumbnail_path),
        Param::Text(codec::encode_string_list(&memory.image_hashes)),
        Param::Text(codec::encode_string_list(&memory.links)),
        Param::Text(memory.category.clone()),
        Param::Int(memory.group_id),
        Param::Int(memory.reminder_at),
        Param::Int(i64::from(memory.reminder_lead_min)),
        Param::Int(i64::from(memory.reminder_repeat)),
        Param::Int(i64::from(memory.realtime)),
        Param::Int(i64::from(memory.privacy)),
        Param::Int(i64::from(memory.archived)),
        opt_int(memory.deleted_at),
        Param::Text(codec::encode_string_list(&memory.tags)),
        Param::Text(codec::encode_string_list(&memory.image_labels)),
        Param::Text(memory.birthday.clone()),
    ]
}

/// `Memory` → 22 个绑定位，顺序同 [`UPDATE_MEMORY_SQL`]（`id` 在最后）。
pub fn update_params(memory: &Memory) -> Vec<Param> {
    let mut params = insert_params(memory);
    let id = params.remove(0);
    params.push(id);
    params
}

/// `Group` → [`INSERT_GROUP_SQL`] 的 3 个绑定位。
pub fn insert_group_params(group: &Group) -> Vec<Param> {
    vec![
        Param::Int(group.id),
        Param::Text(group.name.clone()),
        Param::Int(group.created_at),
    ]
}

/// `Snap` → [`REPLACE_SNAP_SQL`] 的 13 个绑定位（JSON 列走 [`codec`]）。
pub fn snap_params(snap: &Snap) -> Vec<Param> {
    vec![
        Param::Int(snap.id),
        Param::Text(snap.title.clone()),
        Param::Text(snap.summary.clone()),
        Param::Text(snap.content.clone()),
        Param::Text(snap.category.clone()),
        Param::Text(codec::encode_string_list(&snap.tags)),
        Param::Text(snap.source_package.clone()),
        Param::Text(snap.source_label.clone()),
        Param::Text(snap.screen_title.clone()),
        Param::Int(snap.captured_at),
        opt_text(&snap.image_path),
        Param::Text(codec::encode_elements(&snap.elements)),
        Param::Text(snap.trigger.clone()),
    ]
}

/// `SessionPayload` → [`REPLACE_SESSION_SQL`] 的 4 个绑定位。
pub fn session_params(session: &SessionPayload) -> Vec<Param> {
    vec![
        Param::Int(session.id),
        Param::Text(session.title.clone()),
        Param::Int(session.created_at),
        Param::Int(session.updated_at),
    ]
}

/// 一条消息 → [`INSERT_MESSAGE_SQL`] 的 6 个绑定位。
pub fn message_params(session_id: i64, message: &crate::commands::SessionMessagePayload) -> Vec<Param> {
    vec![
        Param::Int(session_id),
        Param::Text(message.role.clone()),
        Param::Text(message.content.clone()),
        Param::Int(i64::from(message.sort_order)),
        Param::Text(codec::encode_string_list(&message.images)),
        Param::Int(message.created_at),
    ]
}

/// 写实验的命令集合：覆盖增、改、软删、恢复、物理删五条路径。
///
/// P5 接管后又扩展了分组 / 提醒 / 截屏 / 会话四类命令 —— 覆盖 Rust 版本
/// 全部会落库的写入点（见 [`from_command`] 的映射表）。
#[derive(Debug, Clone, PartialEq)]
pub enum WriteCommand {
    Insert(Memory),
    Update(Memory),
    SoftDelete { id: i64, at: i64 },
    Restore { id: i64, at: i64 },
    Purge { id: i64 },
    /// 设置 / 清除提醒时间。
    SetReminder { id: i64, at: i64, lead_min: i32, repeat: i32, now: i64 },
    /// 新建分组。
    InsertGroup(Group),
    /// 重命名分组。
    RenameGroup { id: i64, name: String },
    /// 删分组：先把组内记忆挪回默认分组，再删分组行。
    DeleteGroup { id: i64, now: i64 },
    /// 新建截屏记忆。
    UpsertSnap(Snap),
    /// 会话 upsert：写会话行，再整体替换它的消息。
    UpsertSession(SessionPayload),
    /// 删除会话与其消息。
    DeleteSession { id: i64 },
}

/// 把一条跨进程写命令映射成本地 SQL 命令。
///
/// 这是 P5「Rust 唯一写者」的核心分派表：Kotlin 消费端
/// （`RustCommandClient.applyOne`）怎么落在 DAO 上，这里就怎么落在 SQL 上。
/// 未知种类或缺少必填负载返回 `Err`，调用方应记日志并跳过（不重试）。
pub fn from_command(command: &MemoryCommand) -> Result<WriteCommand, String> {
    let id = || command.id.ok_or_else(|| format!("{} 缺少 id", command.kind));
    match command.kind.as_str() {
        kind::MEMORY_CREATE => command
            .memory
            .clone()
            .map(WriteCommand::Insert)
            .ok_or_else(|| "memory.create 缺少 memory".to_string()),
        kind::MEMORY_UPDATE => command
            .memory
            .clone()
            .map(WriteCommand::Update)
            .ok_or_else(|| "memory.update 缺少 memory".to_string()),
        kind::MEMORY_SOFT_DELETE => Ok(WriteCommand::SoftDelete { id: id()?, at: command.at }),
        kind::MEMORY_RESTORE => Ok(WriteCommand::Restore { id: id()?, at: command.at }),
        kind::MEMORY_PURGE => Ok(WriteCommand::Purge { id: id()? }),
        kind::MEMORY_SET_REMINDER => {
            let patch = command
                .reminder
                .as_ref()
                .ok_or_else(|| "memory.setReminder 缺少 reminder".to_string())?;
            Ok(WriteCommand::SetReminder {
                id: id()?,
                at: patch.at,
                lead_min: patch.lead_min,
                repeat: patch.repeat,
                now: command.at,
            })
        }
        kind::GROUP_CREATE => command
            .group
            .clone()
            .map(WriteCommand::InsertGroup)
            .ok_or_else(|| "group.create 缺少 group".to_string()),
        kind::GROUP_RENAME => {
            let name = command
                .name
                .clone()
                .filter(|name| !name.is_empty())
                .ok_or_else(|| "group.rename 缺少 name".to_string())?;
            Ok(WriteCommand::RenameGroup { id: id()?, name })
        }
        kind::GROUP_DELETE => Ok(WriteCommand::DeleteGroup { id: id()?, now: command.at }),
        kind::SNAP_CREATE => command
            .snap
            .clone()
            .map(WriteCommand::UpsertSnap)
            .ok_or_else(|| "snap.create 缺少 snap".to_string()),
        kind::SESSION_UPSERT => command
            .session
            .clone()
            .map(WriteCommand::UpsertSession)
            .ok_or_else(|| "session.upsert 缺少 session".to_string()),
        kind::SESSION_DELETE => Ok(WriteCommand::DeleteSession { id: id()? }),
        other => Err(format!("未知写命令种类：{other}")),
    }
}

/// Room 打开数据库时会校验的两项指纹。
#[derive(Debug, Clone, Default, PartialEq)]
pub struct RoomFingerprint {
    /// `PRAGMA user_version`。
    pub user_version: i64,
    /// `room_master_table.identityHash`（Room 用实体 schema 算出的哈希）。
    pub identity_hash: Option<String>,
}

impl RoomFingerprint {
    /// 写入前后比对：版本必须仍是 7、identity hash 必须原样。
    ///
    /// 这是「Rust 写库后 Room 还能不能打开」的等价断言 —— 实验 E6 证明
    /// 动了 schema 的对象（哪怕只加一列）Room 会直接判定校验失败。
    pub fn verify_unchanged(&self, after: &Self) -> Result<(), String> {
        if after.user_version != ROOM_SCHEMA_VERSION {
            return Err(format!(
                "schema version 被改动：{} → {}（Room 只认 {ROOM_SCHEMA_VERSION}）",
                self.user_version, after.user_version
            ));
        }
        let before_hash = self
            .identity_hash
            .as_deref()
            .ok_or_else(|| "写入前读不到 room_master_table.identityHash".to_string())?;
        let after_hash = after
            .identity_hash
            .as_deref()
            .ok_or_else(|| "写入后读不到 room_master_table.identityHash".to_string())?;
        if before_hash != after_hash {
            return Err(format!("identity hash 被改动：{before_hash} → {after_hash}"));
        }
        Ok(())
    }
}

/// 把任意字符串转成 SQLite 字符串字面量（单引号翻倍）。
///
/// 只用于 `VACUUM INTO` 这类**不接受参数绑定**的语句（副本库路径来自 Kotlin 缓存目录）。
pub fn sql_string_literal(text: &str) -> String {
    format!("'{}'", text.replace('\'', "''"))
}

/// 是否包含会动 schema 的语句。用于单测守住「本模块永不改 schema」这条硬约束。
///
/// 只认成对的关键字（`CREATE TABLE` / `ALTER TABLE` …）：单看 `CREATE` 会被
/// `createdAt` 这个列名误伤。
pub fn contains_ddl(sql: &str) -> bool {
    let upper = sql.to_ascii_uppercase();
    [
        "CREATE TABLE",
        "CREATE INDEX",
        "CREATE UNIQUE INDEX",
        "CREATE VIEW",
        "CREATE TRIGGER",
        "ALTER TABLE",
        "DROP TABLE",
        "DROP INDEX",
        "DROP VIEW",
        "DROP TRIGGER",
        "PRAGMA ",
        "VACUUM",
    ]
    .iter()
    .any(|keyword| upper.contains(keyword))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::map::MEMORY_COLUMNS;

    /// 取出 `INSERT INTO memories (...)` 里的列名列表。
    fn columns_of_insert() -> Vec<&'static str> {
        let start = INSERT_MEMORY_SQL.find('(').expect("缺左括号") + 1;
        let end = INSERT_MEMORY_SQL.find(')').expect("缺右括号");
        INSERT_MEMORY_SQL[start..end]
            .split(',')
            .map(str::trim)
            .collect()
    }

    #[test]
    fn insert_columns_match_model_contract() {
        // 列名写错一个字母 = 写进老库后 Kotlin 读不到，所以逐字对齐 map::MEMORY_COLUMNS。
        assert_eq!(columns_of_insert(), MEMORY_COLUMNS.to_vec());
        assert_eq!(columns_of_insert().len(), 22);
    }

    #[test]
    fn insert_placeholders_match_column_count() {
        let values = INSERT_MEMORY_SQL
            .rsplit_once("VALUES")
            .expect("缺 VALUES")
            .1;
        assert_eq!(values.matches('?').count(), 22);
        assert!(values.contains("?22)"));
    }

    #[test]
    fn update_sets_every_column_except_id() {
        let rest = UPDATE_MEMORY_SQL
            .split_once("SET ")
            .expect("缺 SET")
            .1;
        let (set_part, where_part) = rest.split_once(" WHERE ").expect("缺 WHERE");
        let set_columns: Vec<&str> = set_part
            .split(',')
            .map(|piece| piece.split('=').next().unwrap().trim())
            .collect();
        assert_eq!(set_columns, MEMORY_COLUMNS[1..].to_vec());
        assert_eq!(where_part, "id = ?22");
        // 主键不允许出现在 SET 里
        assert!(!set_columns.contains(&"id"));
    }

    #[test]
    fn statements_never_contain_ddl() {
        for sql in [
            INSERT_MEMORY_SQL,
            UPDATE_MEMORY_SQL,
            SOFT_DELETE_SQL,
            RESTORE_SQL,
            PURGE_SQL,
        ] {
            assert!(!contains_ddl(sql), "语句里出现 DDL：{sql}");
        }
    }

    #[test]
    fn params_follow_column_order_with_json_columns() {
        let memory = Memory {
            id: 1,
            title: "早上的咖啡".into(),
            content: "楼下那家".into(),
            created_at: 10,
            updated_at: 20,
            images: vec!["/a b/图 1.jpg".into()],
            source: "manual".into(),
            thumbnail_path: None,
            image_hashes: vec!["abc".into()],
            links: Vec::new(),
            category: "note".into(),
            group_id: 3,
            reminder_at: 0,
            reminder_lead_min: 0,
            reminder_repeat: 0,
            realtime: false,
            privacy: false,
            archived: false,
            deleted_at: None,
            tags: vec!["人物:张三".into()],
            image_labels: Vec::new(),
            birthday: String::new(),
        };
        let params = insert_params(&memory);
        assert_eq!(params.len(), 22);
        assert_eq!(params[0], Param::Int(1));
        assert_eq!(params[5], Param::Text(r#"["/a b/图 1.jpg"]"#.into()));
        assert_eq!(params[7], Param::Null); // thumbnailPath
        assert_eq!(params[9], Param::Text("[]".into())); // links 空数组
        assert_eq!(params[18], Param::Null); // deletedAt
        assert_eq!(params[19], Param::Text(r#"["人物:张三"]"#.into()));
        assert_eq!(params[21], Param::Text(String::new()));
    }

    #[test]
    fn update_params_move_id_to_tail() {
        let memory = Memory {
            id: 77,
            ..Memory::default()
        };
        let params = update_params(&memory);
        assert_eq!(params.len(), 22);
        assert_eq!(params[21], Param::Int(77));
        assert_eq!(params[0], Param::Text(String::new())); // title 现在是第一个
    }

    #[test]
    fn bools_and_options_map_to_ints_and_null() {
        let memory = Memory {
            id: 5,
            thumbnail_path: Some("/thumb".into()),
            deleted_at: Some(1_700_000_000_000),
            realtime: true,
            privacy: true,
            archived: true,
            reminder_lead_min: 15,
            reminder_repeat: 10,
            ..Memory::default()
        };
        let params = insert_params(&memory);
        assert_eq!(params[7], Param::Text("/thumb".into()));
        assert_eq!(params[18], Param::Int(1_700_000_000_000));
        assert_eq!(params[15], Param::Int(1));
        assert_eq!(params[16], Param::Int(1));
        assert_eq!(params[17], Param::Int(1));
        assert_eq!(params[13], Param::Int(15));
        assert_eq!(params[14], Param::Int(10));
    }

    #[test]
    fn fingerprint_accepts_untouched_database() {
        let before = RoomFingerprint {
            user_version: 7,
            identity_hash: Some("8f2a".into()),
        };
        assert!(before.verify_unchanged(&before).is_ok());
    }

    #[test]
    fn fingerprint_rejects_version_and_hash_changes() {
        let before = RoomFingerprint {
            user_version: 7,
            identity_hash: Some("8f2a".into()),
        };
        let version_bumped = RoomFingerprint {
            user_version: 8,
            identity_hash: Some("8f2a".into()),
        };
        assert!(before.verify_unchanged(&version_bumped).is_err());

        let hash_changed = RoomFingerprint {
            user_version: 7,
            identity_hash: Some("ffff".into()),
        };
        assert!(before.verify_unchanged(&hash_changed).is_err());

        let missing_hash = RoomFingerprint {
            user_version: 7,
            identity_hash: None,
        };
        assert!(before.verify_unchanged(&missing_hash).is_err());
    }

    #[test]
    fn sql_literal_escapes_quotes() {
        assert_eq!(sql_string_literal("/tmp/a.db"), "'/tmp/a.db'");
        assert_eq!(
            sql_string_literal("/tmp/o'brien.db"),
            "'/tmp/o''brien.db'"
        );
    }

    #[test]
    fn ddl_detector_catches_the_dangerous_ones() {
        assert!(contains_ddl("ALTER TABLE memories ADD COLUMN x TEXT"));
        assert!(contains_ddl("create table t (id integer)"));
        assert!(contains_ddl("DROP TABLE memories"));
        assert!(contains_ddl("CREATE UNIQUE INDEX i ON memories(id)"));
        assert!(contains_ddl("PRAGMA user_version = 8"));
        assert!(!contains_ddl(INSERT_MEMORY_SQL));
        // 列名 createdAt 不能误判成 CREATE
        assert!(!contains_ddl(UPDATE_MEMORY_SQL));
    }

    #[test]
    fn p5_statements_never_contain_ddl() {
        for sql in [
            SET_REMINDER_SQL,
            INSERT_GROUP_SQL,
            RENAME_GROUP_SQL,
            CLEAR_GROUP_OF_MEMORIES_SQL,
            DELETE_GROUP_SQL,
            REPLACE_SNAP_SQL,
            REPLACE_SESSION_SQL,
            DELETE_MESSAGES_OF_SESSION_SQL,
            INSERT_MESSAGE_SQL,
            DELETE_SESSION_SQL,
        ] {
            assert!(!contains_ddl(sql), "语句里出现 DDL：{sql}");
        }
    }

    #[test]
    fn p5_placeholders_match_params() {
        assert_eq!(SET_REMINDER_SQL.matches('?').count(), 5);
        assert_eq!(INSERT_GROUP_SQL.matches('?').count(), 3);
        assert_eq!(REPLACE_SNAP_SQL.matches('?').count(), 13);
        assert_eq!(REPLACE_SESSION_SQL.matches('?').count(), 4);
        assert_eq!(INSERT_MESSAGE_SQL.matches('?').count(), 6);

        let group = Group {
            id: 7,
            name: "工作".into(),
            created_at: 11,
        };
        assert_eq!(insert_group_params(&group).len(), 3);

        let snap = Snap {
            id: 9,
            title: "截图".into(),
            category: "OTHER".into(),
            tags: vec!["a".into()],
            image_path: None,
            elements: vec![crate::model::SnapElement {
                text: "确定".into(),
                type_: "android.widget.Button".into(),
                clickable: true,
                bounds: "[0,0][10,10]".into(),
            }],
            ..Snap::default()
        };
        let params = snap_params(&snap);
        assert_eq!(params.len(), 13);
        assert_eq!(params[4], Param::Text("OTHER".into()));
        assert_eq!(params[10], Param::Null);
        assert!(matches!(&params[11], Param::Text(text) if text.contains("确定")));

        let session = SessionPayload {
            id: 3,
            title: "会话".into(),
            created_at: 1,
            updated_at: 2,
            messages: vec![crate::commands::SessionMessagePayload {
                role: "user".into(),
                content: "你好".into(),
                sort_order: 0,
                images: vec!["/a.jpg".into()],
                created_at: 5,
            }],
        };
        assert_eq!(session_params(&session).len(), 4);
        let message = message_params(3, &session.messages[0]);
        assert_eq!(message.len(), 6);
        assert_eq!(message[0], Param::Int(3));
        assert_eq!(message[3], Param::Int(0));
        assert_eq!(message[4], Param::Text(r#"["/a.jpg"]"#.into()));
    }

    #[test]
    fn from_command_maps_every_known_kind() {
        let memory = Memory {
            id: 1,
            ..Memory::default()
        };
        assert_eq!(
            from_command(&MemoryCommand::create(memory.clone())).unwrap(),
            WriteCommand::Insert(memory.clone())
        );
        assert_eq!(
            from_command(&MemoryCommand::update(memory.clone())).unwrap(),
            WriteCommand::Update(memory)
        );
        assert_eq!(
            from_command(&MemoryCommand::soft_delete(4, 500)).unwrap(),
            WriteCommand::SoftDelete { id: 4, at: 500 }
        );
        assert_eq!(
            from_command(&MemoryCommand::restore(4, 600)).unwrap(),
            WriteCommand::Restore { id: 4, at: 600 }
        );
        assert_eq!(
            from_command(&MemoryCommand::purge(4)).unwrap(),
            WriteCommand::Purge { id: 4 }
        );

        let set_reminder = MemoryCommand::set_reminder(4, 900, 15, 10);
        let command_at = set_reminder.at;
        assert_eq!(
            from_command(&set_reminder).unwrap(),
            WriteCommand::SetReminder {
                id: 4,
                at: 900,
                lead_min: 15,
                repeat: 10,
                now: command_at
            }
        );

        let group = Group {
            id: 7,
            name: "工作".into(),
            created_at: 1,
        };
        assert_eq!(
            from_command(&MemoryCommand::create_group(group.clone())).unwrap(),
            WriteCommand::InsertGroup(group)
        );
        assert_eq!(
            from_command(&MemoryCommand::rename_group(7, "新名字")).unwrap(),
            WriteCommand::RenameGroup {
                id: 7,
                name: "新名字".into()
            }
        );
        let delete_group = MemoryCommand::delete_group(7);
        let delete_at = delete_group.at;
        assert_eq!(
            from_command(&delete_group).unwrap(),
            WriteCommand::DeleteGroup { id: 7, now: delete_at }
        );

        let snap = Snap {
            id: 9,
            ..Snap::default()
        };
        assert_eq!(
            from_command(&MemoryCommand::create_snap(snap.clone())).unwrap(),
            WriteCommand::UpsertSnap(snap)
        );

        let session = SessionPayload {
            id: 3,
            ..SessionPayload::default()
        };
        assert_eq!(
            from_command(&MemoryCommand::upsert_session(session.clone())).unwrap(),
            WriteCommand::UpsertSession(session)
        );
        assert_eq!(
            from_command(&MemoryCommand::delete_session(3)).unwrap(),
            WriteCommand::DeleteSession { id: 3 }
        );
    }

    #[test]
    fn from_command_rejects_missing_payload_and_unknown_kind() {
        let mut command = MemoryCommand::create(Memory::default());
        command.memory = None;
        assert!(from_command(&command).is_err());

        let mut command = MemoryCommand::rename_group(7, "");
        command.name = Some(String::new());
        assert!(from_command(&command).is_err());

        let mut command = MemoryCommand::purge(1);
        command.kind = "memory.unknown".into();
        assert!(from_command(&command).is_err());
    }
}

/// 真正连库的写入器（仅 Android）。
///
/// 注意：本模块当前只用于**副本库**实验（`VACUUM INTO` 快照），
/// 业务写入路径要等 P5 切换时才接进来，见 `docs/rust/P2-write-ownership.md`。
#[cfg(target_os = "android")]
pub mod android {
    use super::*;
    use rusqlite::types::Value as SqlValue;
    use rusqlite::{Connection, OpenFlags, TransactionBehavior};
    use std::path::Path;
    use std::time::{Duration, Instant};

    /// 第二写者等锁上限。实验 E3：busy_timeout=3000 时会阻塞约 3.3s 再报
    /// `database is locked`；不设 timeout 则 4.6ms 就失败。写路径统一用它。
    pub const BUSY_TIMEOUT_MS: u64 = 3_000;

    fn to_sql(param: &Param) -> SqlValue {
        match param {
            Param::Null => SqlValue::Null,
            Param::Int(v) => SqlValue::Integer(*v),
            Param::Text(v) => SqlValue::Text(v.clone()),
            Param::Real(v) => SqlValue::Real(*v),
        }
    }

    /// Room 库的读写句柄。
    pub struct Writer {
        conn: Connection,
    }

    impl Writer {
        /// 以读写方式打开。**不改 journal_mode**（Room 用 WAL，改了会坑 Kotlin 侧）。
        pub fn open_rw(path: &str) -> Result<Self, String> {
            let conn = Connection::open_with_flags(
                path,
                OpenFlags::SQLITE_OPEN_READ_WRITE | OpenFlags::SQLITE_OPEN_NO_MUTEX,
            )
            .map_err(|e| format!("打开数据库失败：{e}"))?;
            conn.busy_timeout(Duration::from_millis(BUSY_TIMEOUT_MS))
                .map_err(|e| format!("设置 busy_timeout 失败：{e}"))?;
            // Room 会打开外键，这里保持一致；不做任何 DDL。
            conn.execute_batch("PRAGMA foreign_keys = ON;")
                .map_err(|e| format!("设置 foreign_keys 失败：{e}"))?;
            Ok(Self { conn })
        }

        /// 读 Room 指纹（`user_version` + `identityHash`）。
        pub fn fingerprint(&self) -> Result<RoomFingerprint, String> {
            let user_version = self
                .conn
                .query_row("PRAGMA user_version", [], |row| row.get::<_, i64>(0))
                .map_err(|e| format!("读 user_version 失败：{e}"))?;
            let identity_hash = self
                .conn
                .query_row(
                    "SELECT identityHash FROM room_master_table WHERE id = ?1",
                    [ROOM_MASTER_ROW_ID],
                    |row| row.get::<_, String>(0),
                )
                .ok();
            Ok(RoomFingerprint {
                user_version,
                identity_hash,
            })
        }

        /// `memories` 的下一个可用主键（含回收站/软删行，见 [`NEXT_MEMORY_ID_SQL`]）。
        ///
        /// UI 侧快照只含未删除行，恢复备份/新建记忆时必须用这个水位，否则会撞
        /// 软删行的主键。查询失败或水位异常时返回 `Err`，调用方回退到本地镜像水位。
        pub fn next_memory_id(&self) -> Result<i64, String> {
            let id = self
                .conn
                .query_row(NEXT_MEMORY_ID_SQL, [], |row| row.get::<_, i64>(0))
                .map_err(|e| format!("读取 memories id 水位失败：{e}"))?;
            if id <= 0 {
                return Err(format!("memories id 水位异常：{id}"));
            }
            Ok(id)
        }

        /// 有效的记忆行数（回收站里的不算）。
        pub fn live_count(&self) -> Result<i64, String> {
            self.conn
                .query_row(
                    "SELECT COUNT(*) FROM memories WHERE deletedAt IS NULL",
                    [],
                    |row| row.get::<_, i64>(0),
                )
                .map_err(|e| format!("统计行数失败：{e}"))
        }

        /// 单事务执行一批写入：`BEGIN IMMEDIATE` → 全部成功 → `COMMIT`，任一失败即回滚。
        ///
        /// 用 IMMEDIATE 而不是默认的 DEFERRED：立刻拿写锁，把「读到一半才发现要等锁」
        /// 的窗口消掉（实验 E3 的单写者语义）。
        pub fn write_all(&mut self, commands: &[WriteCommand]) -> Result<usize, String> {
            let tx = self
                .conn
                .transaction_with_behavior(TransactionBehavior::Immediate)
                .map_err(|e| format!("BEGIN IMMEDIATE 失败：{e}"))?;
            let mut affected = 0;
            for cmd in commands {
                affected += apply_in(&tx, cmd)?;
            }
            tx.commit().map_err(|e| format!("COMMIT 失败：{e}"))?;
            Ok(affected)
        }
    }

    fn apply_in(conn: &Connection, cmd: &WriteCommand) -> Result<usize, String> {
        match cmd {
            WriteCommand::Insert(memory) => exec(conn, INSERT_MEMORY_SQL, insert_params(memory)),
            WriteCommand::Update(memory) => exec(conn, UPDATE_MEMORY_SQL, update_params(memory)),
            WriteCommand::SoftDelete { id, at } => exec(
                conn,
                SOFT_DELETE_SQL,
                vec![Param::Int(*at), Param::Int(*at), Param::Int(*id)],
            ),
            WriteCommand::Restore { id, at } => {
                exec(conn, RESTORE_SQL, vec![Param::Int(*at), Param::Int(*id)])
            }
            WriteCommand::Purge { id } => exec(conn, PURGE_SQL, vec![Param::Int(*id)]),
            WriteCommand::SetReminder {
                id,
                at,
                lead_min,
                repeat,
                now,
            } => exec(
                conn,
                SET_REMINDER_SQL,
                vec![
                    Param::Int(*at),
                    Param::Int(i64::from(*lead_min)),
                    Param::Int(i64::from(*repeat)),
                    Param::Int(*now),
                    Param::Int(*id),
                ],
            ),
            WriteCommand::InsertGroup(group) => {
                exec(conn, INSERT_GROUP_SQL, insert_group_params(group))
            }
            WriteCommand::RenameGroup { id, name } => exec(
                conn,
                RENAME_GROUP_SQL,
                vec![Param::Text(name.clone()), Param::Int(*id)],
            ),
            WriteCommand::DeleteGroup { id, now } => {
                let mut affected = exec(
                    conn,
                    CLEAR_GROUP_OF_MEMORIES_SQL,
                    vec![Param::Int(*now), Param::Int(*id)],
                )?;
                affected += exec(conn, DELETE_GROUP_SQL, vec![Param::Int(*id)])?;
                Ok(affected)
            }
            WriteCommand::UpsertSnap(snap) => exec(conn, REPLACE_SNAP_SQL, snap_params(snap)),
            WriteCommand::UpsertSession(session) => {
                let mut affected = exec(conn, REPLACE_SESSION_SQL, session_params(session))?;
                affected += exec(
                    conn,
                    DELETE_MESSAGES_OF_SESSION_SQL,
                    vec![Param::Int(session.id)],
                )?;
                for message in &session.messages {
                    affected += exec(conn, INSERT_MESSAGE_SQL, message_params(session.id, message))?;
                }
                Ok(affected)
            }
            WriteCommand::DeleteSession { id } => {
                let mut affected = exec(
                    conn,
                    DELETE_MESSAGES_OF_SESSION_SQL,
                    vec![Param::Int(*id)],
                )?;
                affected += exec(conn, DELETE_SESSION_SQL, vec![Param::Int(*id)])?;
                Ok(affected)
            }
        }
    }

    fn exec(conn: &Connection, sql: &str, params: Vec<Param>) -> Result<usize, String> {
        let values: Vec<SqlValue> = params.iter().map(to_sql).collect();
        conn.execute(sql, rusqlite::params_from_iter(values))
            .map_err(|e| format!("执行写入失败（{sql}）：{e}"))
    }

    fn probe_memory(id: i64, seq: usize) -> Memory {
        let now = 1_700_000_000_000 + id;
        Memory {
            id,
            title: format!("写实验 #{seq}"),
            content: format!("P2 写权实验样本 {seq}：验证 JSON 列与 Room 指纹不变"),
            created_at: now,
            updated_at: now,
            images: vec![format!("/data/probe/图 {seq}.jpg")],
            source: "manual".into(),
            thumbnail_path: None,
            image_hashes: vec![format!("hash-{seq}")],
            links: Vec::new(),
            category: "note".into(),
            group_id: 0,
            reminder_at: 0,
            reminder_lead_min: 0,
            reminder_repeat: 0,
            realtime: false,
            privacy: false,
            archived: false,
            deleted_at: None,
            tags: vec!["人物:张三".into(), format!("实验:{seq}")],
            image_labels: Vec::new(),
            birthday: String::new(),
        }
    }

    /// P2 写权实验：在**副本**上跑完整写入链路，再核对 Room 指纹与完整性。
    ///
    /// 为什么用副本：`VACUUM INTO` 拿到一致性快照后，所有写操作都发生在缓存目录里，
    /// 用户库一个字节都不会变。返回 JSON 报告（字段名 camelCase，方便 Kotlin/日志直读）。
    pub fn probe(db_path: &str, copy_path: &str, rows: usize) -> Result<String, String> {
        let started = Instant::now();
        for suffix in ["", "-wal", "-shm"] {
            let _ = std::fs::remove_file(format!("{copy_path}{suffix}"));
        }
        if let Some(parent) = Path::new(copy_path).parent() {
            std::fs::create_dir_all(parent).map_err(|e| format!("建副本目录失败：{e}"))?;
        }

        // 1) 一致性快照（读写连接上执行，不碰业务表）
        let snapshot_started = Instant::now();
        {
            let snapshot = Connection::open_with_flags(
                db_path,
                OpenFlags::SQLITE_OPEN_READ_WRITE | OpenFlags::SQLITE_OPEN_NO_MUTEX,
            )
            .map_err(|e| format!("打开源库失败：{e}"))?;
            snapshot
                .busy_timeout(Duration::from_millis(BUSY_TIMEOUT_MS))
                .map_err(|e| format!("源库设置 busy_timeout 失败：{e}"))?;
            snapshot
                .execute_batch(&format!("VACUUM INTO {}", sql_string_literal(copy_path)))
                .map_err(|e| format!("VACUUM INTO 失败：{e}"))?;
        }
        let snapshot_ms = snapshot_started.elapsed().as_secs_f64() * 1000.0;

        // 2) 在副本上跑增改删，逐步计时
        let mut writer = Writer::open_rw(copy_path)?;
        let before = writer.fingerprint()?;
        let before_rows = writer.live_count()?;
        let ids: Vec<i64> = (0..rows as i64).map(|i| PROBE_ID_BASE + i).collect();

        let mut timings = serde_json::Map::new();
        let mut measure = |name: &str, writer: &mut Writer, cmds: Vec<WriteCommand>| -> Result<usize, String> {
            let t0 = Instant::now();
            let affected = writer.write_all(&cmds)?;
            timings.insert(
                name.to_string(),
                serde_json::json!(t0.elapsed().as_secs_f64() * 1000.0),
            );
            Ok(affected)
        };

        // 先清场：万一上次实验中途退出，残留同 id 行会让 INSERT 主键冲突
        let purge_cmds: Vec<WriteCommand> = ids.iter().map(|id| WriteCommand::Purge { id: *id }).collect();
        let _ = writer.write_all(&purge_cmds);

        let inserts: Vec<WriteCommand> = ids
            .iter()
            .enumerate()
            .map(|(seq, id)| WriteCommand::Insert(probe_memory(*id, seq)))
            .collect();
        let inserted = measure("insertMs", &mut writer, inserts)?;
        let after_insert_rows = writer.live_count()?;

        let updates: Vec<WriteCommand> = ids
            .iter()
            .map(|id| {
                let mut memory = probe_memory(*id, 0);
                memory.title = format!("写实验更新 {id}");
                memory.tags = vec!["地点:上海".into()];
                memory.updated_at += 1_000;
                WriteCommand::Update(memory)
            })
            .collect();
        let updated = measure("updateMs", &mut writer, updates)?;

        let soft: Vec<WriteCommand> = ids
            .iter()
            .map(|id| WriteCommand::SoftDelete {
                id: *id,
                at: 1_700_000_500_000,
            })
            .collect();
        let soft_deleted = measure("softDeleteMs", &mut writer, soft)?;
        let live_after_soft_delete = writer.live_count()?;

        let restore: Vec<WriteCommand> = ids
            .iter()
            .map(|id| WriteCommand::Restore {
                id: *id,
                at: 1_700_000_600_000,
            })
            .collect();
        let restored = measure("restoreMs", &mut writer, restore)?;
        let live_after_restore = writer.live_count()?;

        let cleanup = measure("purgeMs", &mut writer, purge_cmds)?;
        let after_rows = writer.live_count()?;

        // 3) 收尾断言：行数回到原值、指纹未变、integrity_check 通过
        let after = writer.fingerprint()?;
        let invariants = before.verify_unchanged(&after);
        let integrity: String = writer
            .conn
            .query_row("PRAGMA integrity_check", [], |row| row.get::<_, String>(0))
            .map_err(|e| format!("integrity_check 失败：{e}"))?;
        drop(writer);

        // 4) 删副本（含 WAL/SHM）
        for suffix in ["", "-wal", "-shm"] {
            let _ = std::fs::remove_file(format!("{copy_path}{suffix}"));
        }

        let report = serde_json::json!({
            "ok": invariants.is_ok() && integrity == "ok" && after_rows == before_rows,
            "dbPath": db_path,
            "copyPath": copy_path,
            "sourceRows": before_rows,
            "rowsAfterCleanup": after_rows,
            "rowsInserted": inserted,
            "rowsUpdated": updated,
            "rowsSoftDeleted": soft_deleted,
            "rowsRestored": restored,
            "rowsPurged": cleanup,
            "liveAfterInsert": after_insert_rows,
            "liveAfterSoftDelete": live_after_soft_delete,
            "liveAfterRestore": live_after_restore,
            "snapshotMs": round3(snapshot_ms),
            "timings": timings,
            "totalMs": round3(started.elapsed().as_secs_f64() * 1000.0),
            "fingerprintBefore": { "userVersion": before.user_version, "identityHash": before.identity_hash },
            "fingerprintAfter": { "userVersion": after.user_version, "identityHash": after.identity_hash },
            "roomInvariantsOk": invariants.is_ok(),
            "roomInvariantsError": invariants.err(),
            "integrityCheck": integrity,
            "sqliteVersion": rusqlite::version(),
            "busyTimeoutMs": BUSY_TIMEOUT_MS,
        });
        Ok(report.to_string())
    }

    fn round3(value: f64) -> f64 {
        (value * 1000.0).round() / 1000.0
    }
}
