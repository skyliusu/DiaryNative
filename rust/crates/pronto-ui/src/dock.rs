//! 底部导航栏（dock）：三个标签页（记忆 / 分组 / 提醒事项）共用。
//!
//! 布局与 Kotlin `MemoryBottomBar` 的差异：中间的玻璃胶囊只放三个标签，
//! 两侧的「问拾光」（聊天）与「新建记忆」（+）是独立的 52dp 圆形玻璃钮，
//! 与导航栏同一套玻璃质感，不再挤在胶囊里。

use dioxus::prelude::*;

use crate::icons;

/// 底栏目标（对齐 Kotlin `MemoryPage`：记忆 / 分组 / 提醒事项 + 两侧动作）。
#[derive(Clone, Copy, PartialEq, Eq)]
pub enum Tab {
    Chat,
    Memory,
    Groups,
    Reminders,
    Trash,
    Settings,
    Timeline,
}

impl Tab {
    pub(crate) fn from_key(key: &str) -> Self {
        match key {
            "groups" => Self::Groups,
            "reminders" => Self::Reminders,
            _ => Self::Memory,
        }
    }

    fn icon(self) -> &'static str {
        match self {
            Self::Memory => "doc",
            Self::Groups => "folder",
            Self::Reminders => "event",
            _ => "doc",
        }
    }

    fn label(self) -> &'static str {
        match self {
            Self::Memory => "记忆",
            Self::Groups => "分组",
            Self::Reminders => "提醒事项",
            _ => "",
        }
    }
}

/// 底部 dock：两侧动作钮 + 中间三标签胶囊。`active` 高亮当前页的标签。
#[component]
pub fn BottomDock(
    active: Tab,
    on_tab: EventHandler<Tab>,
    on_new: EventHandler<()>,
) -> Element {
    let tabs = crate::prefs::get().bottom_tabs();
    rsx! {
        div { class: "dock",
            button {
                class: "dock-btn",
                aria_label: "问拾光",
                onclick: move |_| on_tab.call(Tab::Chat),
                {icons::icon("sparkle")}
            }
            nav { class: "tabbar",
                for key in tabs {
                    button {
                        class: "tab",
                        "data-selected": if Tab::from_key(key) == active { "true" } else { "false" },
                        onclick: move |_| on_tab.call(Tab::from_key(key)),
                        span { class: "tile", {icons::icon(Tab::from_key(key).icon())} }
                        span { class: "lbl", "{Tab::from_key(key).label()}" }
                    }
                }
            }
            button {
                class: "dock-btn",
                aria_label: "新建记忆",
                onclick: move |_| on_new.call(()),
                {icons::icon("plus")}
            }
        }
    }
}
