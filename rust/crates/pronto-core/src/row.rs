//! 行读取抽象。
//!
//! 之所以不直接把 `rusqlite::Row` 写进映射代码：数据库实现只在 Android 上编译
//! （要自带 SQLite 源码），但「列名 → 模型字段 → JSON 列解码 → 默认值」这套映射逻辑
//! 是数据兼容的关键，必须在桌面 `cargo test` 里能测。所以映射层只依赖这个 trait，
//! 真实现 `impl RowSource for rusqlite::Row` 放在 `db.rs`（`cfg(target_os = "android")`），
//! 测试里用内存 Map 假行。

use std::fmt;

/// 单列读取失败（列不存在 / 类型不符）。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MapError {
    pub column: String,
    pub detail: String,
}

impl MapError {
    pub fn new(column: &str, detail: impl Into<String>) -> Self {
        Self {
            column: column.to_string(),
            detail: detail.into(),
        }
    }
}

impl fmt::Display for MapError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "读取列 `{}` 失败：{}", self.column, self.detail)
    }
}

impl std::error::Error for MapError {}

/// 一行数据的只读视图。列名用 Room 生成的 camelCase 名字，例如 `updatedAt`。
pub trait RowSource {
    fn get_i64(&self, column: &str) -> Result<i64, MapError>;
    fn get_opt_i64(&self, column: &str) -> Result<Option<i64>, MapError>;
    fn get_text(&self, column: &str) -> Result<String, MapError>;
    fn get_opt_text(&self, column: &str) -> Result<Option<String>, MapError>;

    /// Integer 列当 Int 读：Room 的 `Int` 字段在 SQLite 里也是 INTEGER。
    fn get_i32(&self, column: &str) -> Result<i32, MapError> {
        let raw = self.get_i64(column)?;
        i32::try_from(raw).map_err(|_| MapError::new(column, format!("{raw} 超出 Int 范围")))
    }

    /// Room 的 `Boolean` 字段以 INTEGER 0/1 存储。
    fn get_bool(&self, column: &str) -> Result<bool, MapError> {
        Ok(self.get_i64(column)? != 0)
    }
}

#[cfg(test)]
pub(crate) mod fake {
    use super::*;
    use std::collections::BTreeMap;

    /// 假行：`Map<列名, 值>`，用来在任何平台上测映射逻辑。
    #[derive(Debug, Default, Clone)]
    pub struct FakeRow(pub BTreeMap<String, FakeValue>);

    #[derive(Debug, Clone, PartialEq)]
    pub enum FakeValue {
        Int(i64),
        Text(String),
        Null,
    }

    impl FakeRow {
        pub fn new() -> Self {
            Self::default()
        }

        pub fn int(mut self, column: &str, value: i64) -> Self {
            self.0.insert(column.to_string(), FakeValue::Int(value));
            self
        }

        pub fn text(mut self, column: &str, value: &str) -> Self {
            self.0
                .insert(column.to_string(), FakeValue::Text(value.to_string()));
            self
        }

        pub fn null(mut self, column: &str) -> Self {
            self.0.insert(column.to_string(), FakeValue::Null);
            self
        }

        fn lookup(&self, column: &str) -> Result<&FakeValue, MapError> {
            self.0
                .get(column)
                .ok_or_else(|| MapError::new(column, "列不存在"))
        }
    }

    impl RowSource for FakeRow {
        fn get_i64(&self, column: &str) -> Result<i64, MapError> {
            match self.lookup(column)? {
                FakeValue::Int(v) => Ok(*v),
                other => Err(MapError::new(column, format!("期望 INTEGER，实际 {other:?}"))),
            }
        }

        fn get_opt_i64(&self, column: &str) -> Result<Option<i64>, MapError> {
            match self.lookup(column)? {
                FakeValue::Int(v) => Ok(Some(*v)),
                FakeValue::Null => Ok(None),
                other => Err(MapError::new(column, format!("期望 INTEGER，实际 {other:?}"))),
            }
        }

        fn get_text(&self, column: &str) -> Result<String, MapError> {
            match self.lookup(column)? {
                FakeValue::Text(v) => Ok(v.clone()),
                FakeValue::Null => Ok(String::new()),
                other => Err(MapError::new(column, format!("期望 TEXT，实际 {other:?}"))),
            }
        }

        fn get_opt_text(&self, column: &str) -> Result<Option<String>, MapError> {
            match self.lookup(column)? {
                FakeValue::Text(v) => Ok(Some(v.clone())),
                FakeValue::Null => Ok(None),
                other => Err(MapError::new(column, format!("期望 TEXT，实际 {other:?}"))),
            }
        }
    }
}
