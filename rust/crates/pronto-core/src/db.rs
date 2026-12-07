//! SQLite 只读访问层（仅 Android 编译）。
//!
//! 阶段约定（见 `docs/rust/PLAN.md` §5/§6）：
//! - **P0–P2 Rust 只读**：绝不 DDL、绝不写业务表。Room 的 `room_master_table` 里存着
//!   实体 schema 的 identity hash，一旦我们动了表结构，Kotlin 版（包括用户回滚装的旧版）
//!   打开数据库时会直接判定 schema 不一致而崩溃。
//! - 打开方式：`READ_ONLY` + `PRAGMA query_only=1`，即使代码有 bug 也写不进去。
//! - 与 Room 同时打开同一文件是安全的：SQLite 用文件锁 + WAL，多个只读连接可以并存。

use std::fmt;

use rusqlite::{Connection, OpenFlags};

use crate::map::{group_from_row, memory_from_row};
use crate::model::{Group, Memory};
use crate::row::{MapError, RowSource};

/// 数据库层错误。所有公开 API 都返回这个类型，不向上抛 panic。
#[derive(Debug)]
pub enum DbError {
    /// SQLite 自身报错（文件不存在、被锁、SQL 错误等）。
    Sqlite(rusqlite::Error),
    /// 某一行映射失败（列缺失 / 类型不符）。
    Map(MapError),
}

impl fmt::Display for DbError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            DbError::Sqlite(e) => write!(f, "SQLite 错误：{e}"),
            DbError::Map(e) => write!(f, "行映射失败：{e}"),
        }
    }
}

impl std::error::Error for DbError {}

impl From<rusqlite::Error> for DbError {
    fn from(value: rusqlite::Error) -> Self {
        DbError::Sqlite(value)
    }
}

impl From<MapError> for DbError {
    fn from(value: MapError) -> Self {
        DbError::Map(value)
    }
}

/// 记忆表 SELECT 列表：顺序与 [`crate::map::MEMORY_COLUMNS`] 一致。
const MEMORY_SELECT: &str = "SELECT id, title, content, createdAt, updatedAt, images, source, thumbnailPath, \
     imageHashes, links, category, groupId, reminderAt, reminderLeadMin, reminderRepeat, realtime, \
     privacy, archived, deletedAt, tags, imageLabels, birthday FROM memories";

/// 只读数据库句柄。Drop 时关闭连接。
pub struct Database {
    conn: Connection,
}

impl Database {
    /// 以只读方式打开 Room 写的数据库文件。
    ///
    /// 路径一般来自 Kotlin 侧 `context.getDatabasePath("shiguang.db").absolutePath`。
    pub fn open_read_only(path: &str) -> Result<Self, DbError> {
        let conn = Connection::open_with_flags(
            path,
            OpenFlags::SQLITE_OPEN_READ_ONLY | OpenFlags::SQLITE_OPEN_NO_MUTEX,
        )?;
        // 双保险：即便将来有人误加 INSERT/UPDATE，也只会在 prepare 阶段失败。
        conn.execute_batch("PRAGMA query_only = 1;")?;
        Ok(Self { conn })
    }

    /// Room 的 schema 版本（`PRAGMA user_version`）。用于握手校验：Rust 只认 7。
    pub fn schema_version(&self) -> Result<i64, DbError> {
        let version = self
            .conn
            .query_row("PRAGMA user_version", [], |row| row.get::<_, i64>(0))?;
        Ok(version)
    }

    /// 未删除（不在回收站）的记忆条数。
    pub fn count_memories(&self) -> Result<i64, DbError> {
        let count = self.conn.query_row(
            "SELECT COUNT(*) FROM memories WHERE deletedAt IS NULL",
            [],
            |row| row.get::<_, i64>(0),
        )?;
        Ok(count)
    }

    /// 首页列表：未删除，按 `updatedAt` 倒序（与 Kotlin 版列表默认排序一致）。
    pub fn list_memories(&self, limit: i64) -> Result<Vec<Memory>, DbError> {
        let sql = format!("{MEMORY_SELECT} WHERE deletedAt IS NULL ORDER BY updatedAt DESC LIMIT ?1");
        let mut stmt = self.conn.prepare(&sql)?;
        let rows = stmt.query_map([limit.max(1)], |row| {
            memory_from_row(row).map_err(|e| {
                rusqlite::Error::FromSqlConversionFailure(0, rusqlite::types::Type::Null, Box::new(e))
            })
        })?;
        let mut out = Vec::new();
        for row in rows {
            out.push(row?);
        }
        Ok(out)
    }

    /// 未删除的私密记忆条数（主页默认隐藏，但调试/统计要用）。
    pub fn count_private_memories(&self) -> Result<i64, DbError> {
        let count = self.conn.query_row(
            "SELECT COUNT(*) FROM memories WHERE deletedAt IS NULL AND privacy = 1",
            [],
            |row| row.get::<_, i64>(0),
        )?;
        Ok(count)
    }

    /// 分组列表，按创建时间升序。
    pub fn list_groups(&self) -> Result<Vec<Group>, DbError> {
        let mut stmt = self
            .conn
            .prepare("SELECT id, name, createdAt FROM memory_groups ORDER BY createdAt ASC")?;
        let rows = stmt.query_map([], |row| {
            group_from_row(row).map_err(|e| {
                rusqlite::Error::FromSqlConversionFailure(0, rusqlite::types::Type::Null, Box::new(e))
            })
        })?;
        let mut out = Vec::new();
        for row in rows {
            out.push(row?);
        }
        Ok(out)
    }

    /// 给 JNI/UI 用：把首页列表序列化成 JSON（camelCase，与 Kotlin 模型字段同名）。
    pub fn list_memories_json(&self, limit: i64) -> Result<String, DbError> {
        let memories = self.list_memories(limit)?;
        Ok(serde_json::to_string(&memories).unwrap_or_else(|_| "[]".to_string()))
    }

    /// 全部未删除记忆（owner 模式启动时整包灌进 store；`limit` 取 `i64::MAX`）。
    pub fn list_all_memories(&self) -> Result<Vec<Memory>, DbError> {
        self.list_memories(i64::MAX)
    }

    /// 导出会话为 `chat_history.json` 的 JSON 形状。
    ///
    /// 字段与 `rust/crates/pronto-ui/src/store.rs` 的 `ChatSession` / `ChatMessage`
    /// 完全同名（camelCase）：`{id,title,updatedAt,messages:[{role,content,at,images}]}`。
    /// owner 模式首次启动时若本地还没有这份 JSON，就用它初始化聊天列表。
    pub fn export_chats_json(&self) -> Result<String, DbError> {
        let mut sessions = self
            .conn
            .prepare("SELECT id, title, createdAt, updatedAt FROM sessions ORDER BY updatedAt DESC")?;
        let rows = sessions.query_map([], |row| {
            Ok((
                row.get::<_, i64>(0)?,
                row.get::<_, Option<String>>(1)?.unwrap_or_default(),
                row.get::<_, i64>(2)?,
                row.get::<_, i64>(3)?,
            ))
        })?;
        let mut out = Vec::new();
        for row in rows {
            let (id, title, created_at, updated_at) = row?;
            let mut messages_stmt = self.conn.prepare(
                "SELECT role, content, sortOrder, images, createdAt FROM messages \
                 WHERE sessionId = ?1 ORDER BY sortOrder ASC, id ASC",
            )?;
            let message_rows = messages_stmt.query_map([id], |row| {
                Ok((
                    row.get::<_, Option<String>>(0)?.unwrap_or_else(|| "user".into()),
                    row.get::<_, Option<String>>(1)?.unwrap_or_default(),
                    row.get::<_, i64>(2).unwrap_or(0),
                    row.get::<_, Option<String>>(3)?,
                    row.get::<_, i64>(4).unwrap_or(0),
                ))
            })?;
            let mut messages = Vec::new();
            for message in message_rows {
                let (role, content, _sort_order, images, at) = message?;
                messages.push(serde_json::json!({
                    "role": role,
                    "content": content,
                    "at": at,
                    "images": crate::codec::parse_string_list(images.as_deref()),
                }));
            }
            out.push(serde_json::json!({
                "id": id,
                "title": title,
                "updatedAt": updated_at,
                "messages": messages,
            }));
        }
        Ok(serde_json::Value::Array(out).to_string())
    }
}

/// `rusqlite::Row` → [`RowSource`]。
///
/// TEXT / INTEGER 用 Option 读再降级：老库可能有 NULL，宁可给默认值也不要整行报错。
impl RowSource for rusqlite::Row<'_> {
    fn get_i64(&self, column: &str) -> Result<i64, MapError> {
        self.get::<&str, i64>(column)
            .map_err(|e| MapError::new(column, e.to_string()))
    }

    fn get_opt_i64(&self, column: &str) -> Result<Option<i64>, MapError> {
        self.get::<&str, Option<i64>>(column)
            .map_err(|e| MapError::new(column, e.to_string()))
    }

    fn get_text(&self, column: &str) -> Result<String, MapError> {
        self.get::<&str, Option<String>>(column)
            .map(|v| v.unwrap_or_default())
            .map_err(|e| MapError::new(column, e.to_string()))
    }

    fn get_opt_text(&self, column: &str) -> Result<Option<String>, MapError> {
        self.get::<&str, Option<String>>(column)
            .map_err(|e| MapError::new(column, e.to_string()))
    }
}
