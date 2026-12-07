//! 提醒事项页（对齐 Kotlin `RemindersScreen` + `ReminderCard`）。

use dioxus::prelude::*;
use pronto_core::categories::{color_of, label_of};
use pronto_core::model::Memory;
use pronto_core::reminder;
use pronto_core::timefmt::{format_full, now_ms};

use crate::dock::{BottomDock, Tab};
use crate::icons;
use crate::store::Store;

#[component]
pub fn RemindersPage(
    store: Store,
    rev: u32,
    on_tab: EventHandler<Tab>,
    on_new: EventHandler<()>,
    on_open: EventHandler<Memory>,
) -> Element {
    let _ = rev;
    let now = use_memo(now_ms);
    // 每次渲染读 store，清除提醒后立即刷新
    let items = store.list_reminders();
    let _now = *now.read();

    rsx! {
        div { class: "app memory-bg",
            header { class: "topbar",
                div { class: "heading",
                    h1 { "提醒事项" }
                    span { class: "sub", "按提醒时间排序" }
                }
                div { class: "actions" }
            }
            BottomDock { active: Tab::Reminders, on_tab: on_tab, on_new: on_new }
            main { class: "content",
                if items.is_empty() {
                    div { class: "empty-state",
                        div { class: "empty-icon", "✓" }
                        h2 { "暂无提醒事项" }
                        p { "设置提醒时间的记忆将显示在这里" }
                    }
                }
                for m in items {
                    ReminderCard {
                        key: "{m.id}",
                        memory: m.clone(),
                        now: *now.read(),
                        on_open: {
                            let on_open = on_open.clone();
                            let mem = m.clone();
                            move |_| on_open.call(mem.clone())
                        },
                        on_clear: {
                            let store = store.clone();
                            let id = m.id;
                            move |_| {
                                if store.set_reminder(id, 0, 0, 0) {
                                    crate::request_reminder_sync();
                                }
                            }
                        },
                    }
                }
                div { class: "detail-spacer" }
            }
        }
    }
}

#[component]
fn ReminderCard(
    memory: Memory,
    now: i64,
    on_open: EventHandler<()>,
    on_clear: EventHandler<()>,
) -> Element {
    let overdue = memory.reminder_at > 0 && memory.reminder_at <= now;
    let stamp = format_full(memory.reminder_at);
    let repeat = reminder::repeat_label(memory.reminder_repeat);
    let lead = reminder::lead_minutes_label(memory.reminder_lead_min);
    let cat = label_of(&memory.category);
    let color = color_of(&memory.category);
    let body = if memory.content.is_empty() {
        memory.title.clone()
    } else {
        memory.content.clone()
    };

    rsx! {
        article { class: "reminder-card",
            role: "button",
            onclick: move |_| on_open.call(()),
            div { class: "reminder-head",
                span { class: "cat-dot", style: "background:{color}" }
                span { class: "t-label cat-label", "{cat}" }
                span { class: "spacer" }
                span {
                    class: if overdue { "t-label reminder-when urgent" } else { "t-label reminder-when" },
                    if overdue { "已过期 · " } else { "" }
                    "{stamp} · {repeat} · {lead}"
                }
            }
            p { class: "t-body-lg reminder-body", "{body}" }
            div { class: "reminder-acts",
                button {
                    class: "reminder-act",
                    onclick: move |e| {
                        e.stop_propagation();
                        on_open.call(());
                    },
                    "打开"
                }
                button {
                    class: "reminder-act",
                    onclick: move |e| {
                        e.stop_propagation();
                        on_clear.call(());
                    },
                    "标记完成"
                }
            }
        }
    }
}
