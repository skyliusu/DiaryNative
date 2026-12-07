//! 记忆分类：与 Kotlin `data/db/MemoryCategories.kt` 的 `MemorySections` 一一对应。
//!
//! 结构：三个分组（生活 / 工作 / 隡手记），分组下挂具体分类；
//! 筛选胶囊用分组 id（「全部」为空串），卡片/详情用分类 id 取标签与圆点色。

/// 一个具体分类（`memories.category` 列存的 id）。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Category {
    pub id: &'static str,
    pub label: &'static str,
    /// 圆点颜色，`#RRGGBB`（与 Compose `Color(0xFF…)` 对应）。
    pub color: &'static str,
}

/// 筛选分组（全部 / 生活 / 工作 / 隡手记）。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Section {
    /// 「全部」用空串；其余为 `life` / `work` / `note`。
    pub id: &'static str,
    pub label: &'static str,
    pub categories: &'static [Category],
}

/// 生日分类 id（编辑页据此显示生日选择器）。
pub const BIRTHDAY_ID: &str = "birthday";

const LIFE_CATEGORIES: &[Category] = &[
    Category { id: "account", label: "账号", color: "#6366F1" },
    Category { id: "meal", label: "取餐", color: "#FF7043" },
    Category { id: "parcel", label: "快递", color: "#42A5F5" },
    Category { id: "card", label: "卡证", color: "#8D6E63" },
    Category { id: "ticket", label: "票券", color: "#AB47BC" },
    Category { id: "queue", label: "排队", color: "#26C6DA" },
    Category { id: "appointment", label: "预约", color: "#EC407A" },
    Category { id: BIRTHDAY_ID, label: "生日", color: "#FF6F91" },
];

const WORK_CATEGORIES: &[Category] = &[
    Category { id: "todo", label: "待办", color: "#66BB6A" },
    Category { id: "schedule", label: "日程", color: "#4C8DFF" },
];

const NOTE_CATEGORIES: &[Category] = &[Category {
    id: "note",
    label: "随手记",
    color: "#FFC107",
}];

/// 筛选栏顺序：全部 / 生活 / 工作 / 隡手记。
pub const SECTIONS: &[Section] = &[
    Section { id: "", label: "全部", categories: &[] },
    Section { id: "life", label: "生活", categories: LIFE_CATEGORIES },
    Section { id: "work", label: "工作", categories: WORK_CATEGORIES },
    Section { id: "note", label: "随手记", categories: NOTE_CATEGORIES },
];

/// 默认分类：随手记。
pub const DEFAULT_CATEGORY: Category = NOTE_CATEGORIES[0];

fn all_categories() -> impl Iterator<Item = Category> {
    SECTIONS
        .iter()
        .filter(|s| !s.id.is_empty())
        .flat_map(|s| s.categories.iter().copied())
}

/// 按 id 查分类；未知 id 返回 `None`。
pub fn category_by_id(id: &str) -> Option<Category> {
    all_categories().find(|c| c.id == id)
}

/// 分类展示名（未知 id 原样返回）。
pub fn label_of(category_id: &str) -> String {
    category_by_id(category_id)
        .map(|c| c.label.to_string())
        .unwrap_or_else(|| category_id.to_string())
}

/// 分类圆点颜色（未知 id 用强调蓝，与 Kotlin 一致）。
pub fn color_of(category_id: &str) -> &'static str {
    category_by_id(category_id)
        .map(|c| c.color)
        .unwrap_or("#4C8DFF")
}

/// 分类所属分组 id（未知分类回落到随手记分组）。
pub fn section_id_of_category(category_id: &str) -> &'static str {
    SECTIONS
        .iter()
        .filter(|s| !s.id.is_empty())
        .find(|s| s.categories.iter().any(|c| c.id == category_id))
        .map(|s| s.id)
        .unwrap_or("note")
}

/// 该记忆是否属于筛选分组 `section_id`（空串 = 全部）。
pub fn matches_section(category_id: &str, section_id: &str) -> bool {
    if section_id.is_empty() {
        return true;
    }
    section_id_of_category(category_id) == section_id
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn default_category_is_note() {
        assert_eq!(DEFAULT_CATEGORY.id, "note");
        assert_eq!(label_of("note"), "随手记");
        assert_eq!(color_of("note"), "#FFC107");
    }

    #[test]
    fn section_mapping_matches_kotlin() {
        assert_eq!(section_id_of_category("meal"), "life");
        assert_eq!(section_id_of_category("todo"), "work");
        assert_eq!(section_id_of_category("note"), "note");
        assert_eq!(section_id_of_category("unknown"), "note");
        assert!(matches_section("meal", ""));
        assert!(matches_section("meal", "life"));
        assert!(!matches_section("meal", "work"));
    }

    #[test]
    fn unknown_label_passthrough() {
        assert_eq!(label_of("mystery"), "mystery");
        assert_eq!(color_of("mystery"), "#4C8DFF");
    }
}
