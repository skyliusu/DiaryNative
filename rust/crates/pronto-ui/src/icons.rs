//! 图标层：路径与 Kotlin `ui/SgIcons.kt` 同源。
//!
//! 数据来自 `icons_data.rs`（由 `tools/icon-sync/gen.py` 从 SgIcons.kt 的
//! ImageVector DSL 解析生成，`moveTo/lineTo/quadTo/curveTo/circle/roundRect`
//! 已转成等价 SVG 路径），所以网格 24×24、1.8px 描边、圆角端点与连接、
//! 无填充这些规格天然一致，页面只给名字与颜色。
//!
//! 名字沿用页面侧的短名（`back` / `trash` / `event` …），`canonical()`
//! 负责映射到 SgIcons 的图形；新增图标时先看 SgIcons 里有没有同名图形，
//! 有就加一行别名，没有再自己画（保持 24×24 / 1.8 规格）。

use dioxus::prelude::*;

use crate::icons_data::ICONS;

/// 页面短名 → SgIcons 图形名。未列出的名字按同名直接查表。
fn canonical(name: &str) -> &str {
    match name {
        "search" => "search",
        "layout" => "gridview",
        "more" => "morehoriz",
        "doc" => "description",
        "event" => "eventnote",
        "sparkle" => "autoawesome",
        "plus" => "add",
        "back" => "arrowback",
        "trash" => "deleteoutline",
        "clock" => "history",
        "chevron" => "chevronright",
        "bell" => "notificationsactive",
        "copy" => "contentpaste",
        "image" => "image",
        other => other,
    }
}

fn lookup(name: &str) -> (&'static str, bool) {
    let key = canonical(name);
    ICONS
        .iter()
        .find(|(n, _, _)| *n == key)
        .map(|(_, d, filled)| (*d, *filled))
        .unwrap_or(("", false))
}

/// 渲染一枚图标。`name` 未收录时返回空 svg（占位不塌）。
pub fn icon(name: &'static str) -> Element {
    let (d, filled) = lookup(name);
    let fill = if filled { "currentColor" } else { "none" };
    let stroke = if filled { "none" } else { "currentColor" };
    rsx! {
        svg {
            class: "ic",
            view_box: "0 0 24 24",
            fill: "{fill}",
            stroke: "{stroke}",
            stroke_width: "1.8",
            stroke_linecap: "round",
            stroke_linejoin: "round",
            path { d: "{d}" }
        }
    }
}
