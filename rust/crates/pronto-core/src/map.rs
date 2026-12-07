//! 行 → 模型映射。列名逐字取自 Room 生成的 camelCase（`Entities.kt` 的字段名）。
//!
//! 这些列名是**跨版本契约**：改一个字母就等于读不到老库。所以集中放在这里，
//! 并用单元测试（假行）锁住，避免散落在 SQL 字符串里各写一遍。

use crate::codec;
use crate::model::{Group, Memory, Message, Session, Snap};
use crate::row::{MapError, RowSource};

/// `memories` 表全部列（顺序即 `SELECT` 用到的顺序，仅作文档用途）。
pub const MEMORY_COLUMNS: &[&str] = &[
    "id",
    "title",
    "content",
    "createdAt",
    "updatedAt",
    "images",
    "source",
    "thumbnailPath",
    "imageHashes",
    "links",
    "category",
    "groupId",
    "reminderAt",
    "reminderLeadMin",
    "reminderRepeat",
    "realtime",
    "privacy",
    "archived",
    "deletedAt",
    "tags",
    "imageLabels",
    "birthday",
];

/// `MemoryEntity` 映射。
pub fn memory_from_row<R: RowSource + ?Sized>(row: &R) -> Result<Memory, MapError> {
    Ok(Memory {
        id: row.get_i64("id")?,
        title: row.get_text("title")?,
        content: row.get_text("content")?,
        created_at: row.get_i64("createdAt")?,
        updated_at: row.get_i64("updatedAt")?,
        images: codec::parse_string_list(row.get_opt_text("images")?.as_deref()),
        source: row.get_text("source")?,
        thumbnail_path: row.get_opt_text("thumbnailPath")?,
        image_hashes: codec::parse_string_list(row.get_opt_text("imageHashes")?.as_deref()),
        links: codec::parse_string_list(row.get_opt_text("links")?.as_deref()),
        category: row.get_text("category")?,
        group_id: row.get_i64("groupId")?,
        reminder_at: row.get_i64("reminderAt")?,
        reminder_lead_min: row.get_i32("reminderLeadMin")?,
        reminder_repeat: row.get_i32("reminderRepeat")?,
        realtime: row.get_bool("realtime")?,
        privacy: row.get_bool("privacy")?,
        archived: row.get_bool("archived")?,
        deleted_at: row.get_opt_i64("deletedAt")?,
        tags: codec::parse_string_list(row.get_opt_text("tags")?.as_deref()),
        image_labels: codec::parse_string_list(row.get_opt_text("imageLabels")?.as_deref()),
        birthday: row.get_text("birthday")?,
    })
}

/// `GroupEntity` 映射。
pub fn group_from_row<R: RowSource + ?Sized>(row: &R) -> Result<Group, MapError> {
    Ok(Group {
        id: row.get_i64("id")?,
        name: row.get_text("name")?,
        created_at: row.get_i64("createdAt")?,
    })
}

/// `SessionEntity` 映射。
pub fn session_from_row<R: RowSource + ?Sized>(row: &R) -> Result<Session, MapError> {
    Ok(Session {
        id: row.get_i64("id")?,
        title: row.get_text("title")?,
        created_at: row.get_i64("createdAt")?,
        updated_at: row.get_i64("updatedAt")?,
    })
}

/// `MessageEntity` 映射。
pub fn message_from_row<R: RowSource + ?Sized>(row: &R) -> Result<Message, MapError> {
    Ok(Message {
        id: row.get_i64("id")?,
        session_id: row.get_i64("sessionId")?,
        role: row.get_text("role")?,
        content: row.get_text("content")?,
        sort_order: row.get_i32("sortOrder")?,
        images: codec::parse_string_list(row.get_opt_text("images")?.as_deref()),
        created_at: row.get_i64("createdAt")?,
    })
}

/// `SnapEntity` 映射。
pub fn snap_from_row<R: RowSource + ?Sized>(row: &R) -> Result<Snap, MapError> {
    Ok(Snap {
        id: row.get_i64("id")?,
        title: row.get_text("title")?,
        summary: row.get_text("summary")?,
        content: row.get_text("content")?,
        category: row.get_text("category")?,
        tags: codec::parse_string_list(row.get_opt_text("tags")?.as_deref()),
        source_package: row.get_text("sourcePackage")?,
        source_label: row.get_text("sourceLabel")?,
        screen_title: row.get_text("screenTitle")?,
        captured_at: row.get_i64("capturedAt")?,
        image_path: row.get_opt_text("imagePath")?,
        elements: codec::parse_elements(row.get_opt_text("elements")?.as_deref()),
        trigger: row.get_text("trigger")?,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::row::fake::FakeRow;

    fn full_memory_row() -> FakeRow {
        FakeRow::new()
            .int("id", 7)
            .text("title", "周一")
            .text("content", "内容")
            .int("createdAt", 1_700_000_000_000)
            .int("updatedAt", 1_700_000_001_000)
            .text("images", r#"["/a/b.jpg","/a/c.jpg"]"#)
            .text("source", "manual")
            .text("thumbnailPath", "/a/thumb.jpg")
            .text("imageHashes", r#"["hash1"]"#)
            .text("links", "[]")
            .text("category", "note")
            .int("groupId", 3)
            .int("reminderAt", 1_700_000_500_000)
            .int("reminderLeadMin", 15)
            .int("reminderRepeat", 1)
            .int("realtime", 0)
            .int("privacy", 1)
            .int("archived", 0)
            .null("deletedAt")
            .text("tags", r#"["人物:张三","旅行"]"#)
            .text("imageLabels", r#"["猫"]"#)
            .text("birthday", "")
    }

    #[test]
    fn memory_maps_every_column() {
        let memory = memory_from_row(&full_memory_row()).expect("映射失败");
        assert_eq!(memory.id, 7);
        assert_eq!(memory.title, "周一");
        assert_eq!(memory.images, vec!["/a/b.jpg", "/a/c.jpg"]);
        assert_eq!(memory.thumbnail_path.as_deref(), Some("/a/thumb.jpg"));
        assert_eq!(memory.image_hashes, vec!["hash1"]);
        assert!(memory.links.is_empty());
        assert_eq!(memory.group_id, 3);
        assert_eq!(memory.reminder_lead_min, 15);
        assert!(memory.has_reminder());
        assert!(!memory.realtime);
        assert!(memory.privacy);
        assert!(!memory.archived);
        assert!(memory.deleted_at.is_none());
        assert!(!memory.is_deleted());
        assert_eq!(memory.tags, vec!["人物:张三", "旅行"]);
        assert_eq!(memory.image_labels, vec!["猫"]);
        assert_eq!(memory.birthday, "");
    }

    #[test]
    fn memory_tolerates_null_json_columns() {
        // 老版本或异常写入可能留下 NULL 的 JSON 列，必须降级为空列表而不是报错。
        let row = full_memory_row()
            .null("images")
            .null("tags")
            .null("imageLabels")
            .null("thumbnailPath")
            .null("deletedAt");
        let memory = memory_from_row(&row).expect("NULL 列不应导致映射失败");
        assert!(memory.images.is_empty());
        assert!(memory.tags.is_empty());
        assert!(memory.image_labels.is_empty());
        assert_eq!(memory.thumbnail_path, None);
        assert_eq!(memory.deleted_at, None);
    }

    #[test]
    fn memory_reports_missing_column_with_name() {
        let row = FakeRow::new().int("id", 1);
        let err = memory_from_row(&row).expect_err("缺列必须报错");
        assert!(!err.column.is_empty(), "错误里要带列名，否则排查不动");
    }

    #[test]
    fn other_tables_map() {
        let group = group_from_row(&FakeRow::new().int("id", 2).text("name", "生活").int("createdAt", 9))
            .expect("group");
        assert_eq!(group.name, "生活");

        let session = session_from_row(
            &FakeRow::new()
                .int("id", 5)
                .text("title", "聊天")
                .int("createdAt", 1)
                .int("updatedAt", 2),
        )
        .expect("session");
        assert_eq!(session.updated_at, 2);

        let message = message_from_row(
            &FakeRow::new()
                .int("id", 11)
                .int("sessionId", 5)
                .text("role", "user")
                .text("content", "hi")
                .int("sortOrder", 3)
                .text("images", r#"["x.png"]"#)
                .int("createdAt", 4),
        )
        .expect("message");
        assert_eq!(message.sort_order, 3);
        assert_eq!(message.images, vec!["x.png"]);

        let snap = snap_from_row(
            &FakeRow::new()
                .int("id", 1)
                .text("title", "截图")
                .text("summary", "摘要")
                .text("content", "正文")
                .text("category", "OTHER")
                .text("tags", "[]")
                .text("sourcePackage", "com.example")
                .text("sourceLabel", "示例")
                .text("screenTitle", "首页")
                .int("capturedAt", 8)
                .null("imagePath")
                .text("elements", r#"[{"text":"确定","type":"Button","clickable":true,"bounds":"0,0,1,1"}]"#)
                .text("trigger", "manual"),
        )
        .expect("snap");
        assert_eq!(snap.category, "OTHER");
        assert_eq!(snap.elements.len(), 1);
        assert_eq!(snap.elements[0].type_, "Button");
        assert_eq!(snap.image_path, None);
    }
}
