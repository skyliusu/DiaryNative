//! 历史对话页（对齐 Kotlin `ConversationHistoryScreen.kt`）。
//!
//! 结构：`SgPageHeader` 顶栏 → 列表（会话卡）→ 点进去看消息 → 底部「继续此对话」。
//! 数据来自本地 `chat_history.json`（`Store::list_chats` / `get_chat` / `delete_chat`）。
//! P3 之前这里是一个底部弹层，本轮按 Kotlin 的信息架构改成独立路由 `Route::ChatHistory`。

use crate::icons;
use crate::store::{ChatMessage, ChatSession, Store};
use dioxus::prelude::*;
use pronto_core::timefmt::{format_month_day_time, now_ms};

#[component]
pub fn ChatHistoryPage(
    store: Store,
    on_back: EventHandler<()>,
    on_continue: EventHandler<ChatSession>,
) -> Element {
    let mut detail = use_signal(|| Option::<i64>::None);
    let mut confirm_del = use_signal(|| false);
    let mut rev = use_signal(|| 0u32);

    let chats = {
        let _ = rev.read();
        store.list_chats()
    };
    let selected = {
        let _ = rev.read();
        let id = *detail.read();
        id.and_then(|id| store.get_chat(id))
    };
    let title = selected
        .as_ref()
        .map(|c| display_title(c))
        .unwrap_or_else(|| "历史对话".to_string());

    rsx! {
        div { class: "app",
            header { class: "topbar",
                button {
                    class: "round-btn",
                    aria_label: "返回",
                    onclick: move |_| {
                        if detail.read().is_some() {
                            detail.set(None);
                        } else {
                            on_back.call(());
                        }
                    },
                    {icons::icon("back")}
                }
                h1 { class: "sm", "{title}" }
                div { class: "actions",
                    if selected.is_some() {
                        button {
                            class: "round-btn danger",
                            aria_label: "删除对话",
                            onclick: move |_| confirm_del.set(true),
                            {icons::icon("trash")}
                        }
                    }
                }
            }

            main { class: "hist-body",
                if let Some(session) = selected.clone() {
                    div { class: "hist-list",
                        for (idx, m) in session.messages.iter().cloned().enumerate() {
                            HistoryBubble { key: "{session.id}-{idx}", message: m }
                        }
                    }
                    div { class: "hist-foot",
                        button {
                            class: "btn primary block",
                            disabled: session.messages.is_empty(),
                            onclick: {
                                let s = session.clone();
                                move |_| on_continue.call(s.clone())
                            },
                            "继续此对话"
                        }
                    }
                } else if chats.is_empty() {
                    div { class: "empty-state",
                        div { class: "empty-icon", {icons::icon("doc")} }
                        h2 { "暂无历史对话" }
                        p { "在对话页点「保存对话」，会话就会出现在这里" }
                    }
                } else {
                    div { class: "hist-list",
                        for c in chats.clone() {
                            SessionCard {
                                key: "{c.id}",
                                title: display_title(&c),
                                preview: preview_of(&c),
                                meta: meta_of(&c),
                                on_open: {
                                    let id = c.id;
                                    move |_| detail.set(Some(id))
                                },
                            }
                        }
                    }
                }
            }

            if *confirm_del.read() {
                if let Some(session) = selected.clone() {
                    div { class: "guard-scrim", onclick: move |_| confirm_del.set(false) }
                    div { class: "confirm-dialog",
                        h2 { "删除对话" }
                        p { "将删除「{display_title(&session)}」及其全部消息，无法恢复。" }
                        div { class: "confirm-actions",
                            button {
                                class: "btn secondary",
                                onclick: move |_| confirm_del.set(false),
                                "取消"
                            }
                            button {
                                class: "btn danger",
                                onclick: move |_| {
                                    store.delete_chat(session.id);
                                    confirm_del.set(false);
                                    detail.set(None);
                                    let next = { let v = *rev.read(); v + 1 };
                                    rev.set(next);
                                },
                                "删除"
                            }
                        }
                    }
                }
            }
        }
    }
}

/// 会话标题（空标题回落到 `对话 #id`，与 Kotlin 一致）。
fn display_title(session: &ChatSession) -> String {
    let t = session.title.trim();
    if t.is_empty() {
        format!("对话 #{}", session.id)
    } else {
        t.to_string()
    }
}

/// 列表卡摘要：最后一条消息正文，压成一行、最多 40 字。
fn preview_of(session: &ChatSession) -> String {
    session
        .messages
        .last()
        .map(|m| {
            let flat = m.content.replace('\n', " ");
            let trimmed = flat.trim();
            let mut out: String = trimmed.chars().take(40).collect();
            if trimmed.chars().count() > 40 {
                out.push('…');
            }
            out
        })
        .unwrap_or_default()
}

/// 列表卡元信息：`M月d日 HH:mm · N 条消息`。
fn meta_of(session: &ChatSession) -> String {
    format!(
        "{} · {} 条消息",
        format_month_day_time(session.updated_at),
        session.messages.len()
    )
}

#[component]
fn SessionCard(title: String, preview: String, meta: String, on_open: EventHandler<()>) -> Element {
    rsx! {
        button { class: "hist-card", onclick: move |_| on_open.call(()),
            div { class: "hist-card-main",
                div { class: "hist-card-title", "{title}" }
                if !preview.is_empty() {
                    div { class: "hist-card-preview", "{preview}" }
                }
                div { class: "hist-card-meta", "{meta}" }
            }
            {icons::icon("chevron")}
        }
    }
}

/// 历史消息气泡：用户靠右浅灰底、助手靠左白卡（对齐 `HistoryBubble`）。
#[component]
fn HistoryBubble(message: ChatMessage) -> Element {
    let is_user = message.role == "user";
    let who = if is_user { "我" } else { "拾光" };
    let clock = clock_of(message.at.max(message.at));
    rsx! {
        div { class: if is_user { "hist-bubble-row user" } else { "hist-bubble-row" },
            div { class: if is_user { "hist-bubble user" } else { "hist-bubble" },
                if !message.content.trim().is_empty() {
                    div { class: "hist-text", "{message.content}" }
                }
                if !message.images.is_empty() {
                    div { class: "hist-imgs", "{message.images.len()} 张图片" }
                }
            }
            div { class: "hist-meta", "{who} · {clock}" }
        }
    }
}

/// `HH:mm`（历史气泡时间）。
fn clock_of(ts: i64) -> String {
    let now = if ts <= 0 { now_ms() } else { ts };
    let (h, m) = pronto_core::timefmt::local_hour_minute(now);
    format!("{h:02}:{m:02}")
}
