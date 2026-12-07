//! 领域模型：与 Kotlin `app/src/main/java/com/mt/pronto/data/db/Entities.kt` 一一对应。
//!
//! 字段命名规则：
//! - Rust 侧用 snake_case（惯用法），serde 输出 camelCase，正好等于 Room 的列名，
//!   所以同一个结构体既能直接映射数据库列，又能原样喂给 UI（JSON over JNI）。
//! - `type` 是 Rust 关键字，`SnapElement::type_` 用 `#[serde(rename = "type")]` 对齐。

use serde::{Deserialize, Serialize};

/// 记忆（`memories` / Kotlin `MemoryEntity`）。
///
/// `default`：kotlinx `encodeDefaults=false` 会省略等于默认值的字段，
/// 反序列化时缺失字段必须能落到 `Default`，否则 Provider 导出会整包解析失败。
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct Memory {
    pub id: i64,
    pub title: String,
    pub content: String,
    pub created_at: i64,
    pub updated_at: i64,
    /// 已归档图片的绝对路径（DB 里是 JSON 数组文本）。
    pub images: Vec<String>,
    /// manual / chat / shared / agent
    pub source: String,
    pub thumbnail_path: Option<String>,
    /// 图片内容 SHA-256，用于分享去重。
    pub image_hashes: Vec<String>,
    /// 来源链接，用于链接去重与检索。
    pub links: Vec<String>,
    /// 分类 id（MemoryCategories）。
    pub category: String,
    /// 所属分组 id，0 = 未分组。
    pub group_id: i64,
    /// 提醒时间（epoch ms），0 = 无提醒；循环提醒存「下一次」目标时刻。
    pub reminder_at: i64,
    /// 提前提醒分钟数。
    pub reminder_lead_min: i32,
    /// 0 不重复 / 1 每天 / 2 每周 / 3 每月 / 4 每年 / >=10 每 (值-10) 天。
    pub reminder_repeat: i32,
    pub realtime: bool,
    /// 隐私记忆：仅解锁可见，主页列表默认隐藏。
    pub privacy: bool,
    pub archived: bool,
    /// 移入回收站的时间（epoch ms）；None = 未删除。30 天后自动清理。
    pub deleted_at: Option<i64>,
    /// `人物:张三` / `地点:上海` / 普通标签 `旅行`。
    pub tags: Vec<String>,
    /// AI 生成的图片短关键词，用于「以图搜记忆」。
    pub image_labels: Vec<String>,
    /// 生日：BirthdayUtils 编码串，空 = 无。
    pub birthday: String,
}

impl Memory {
    /// 是否设置了提醒（与 Kotlin `MemoryEntity.hasReminder` 同义）。
    pub fn has_reminder(&self) -> bool {
        self.reminder_at > 0
    }

    /// 是否在回收站里。
    pub fn is_deleted(&self) -> bool {
        self.deleted_at.is_some()
    }
}

/// 分组（`memory_groups` / Kotlin `GroupEntity`）。
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct Group {
    pub id: i64,
    pub name: String,
    pub created_at: i64,
}

/// AI 会话（`sessions` / Kotlin `SessionEntity`）。
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct Session {
    pub id: i64,
    pub title: String,
    pub created_at: i64,
    pub updated_at: i64,
}

/// 会话消息（`messages` / Kotlin `MessageEntity`）。
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct Message {
    pub id: i64,
    pub session_id: i64,
    /// user / assistant
    pub role: String,
    pub content: String,
    pub sort_order: i32,
    pub images: Vec<String>,
    pub created_at: i64,
}

/// 截屏结构化元素（Kotlin `snap.SnapElement`；DB 里存 JSON）。
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct SnapElement {
    pub text: String,
    #[serde(rename = "type")]
    pub type_: String,
    pub clickable: bool,
    pub bounds: String,
}

/// 截屏记忆（`snaps` / Kotlin `SnapEntity`）。
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct Snap {
    pub id: i64,
    pub title: String,
    pub summary: String,
    pub content: String,
    /// SnapCategory 的枚举名（Room 以字符串存储）。
    pub category: String,
    pub tags: Vec<String>,
    pub source_package: String,
    pub source_label: String,
    pub screen_title: String,
    pub captured_at: i64,
    pub image_path: Option<String>,
    pub elements: Vec<SnapElement>,
    /// manual / auto / …
    pub trigger: String,
}
