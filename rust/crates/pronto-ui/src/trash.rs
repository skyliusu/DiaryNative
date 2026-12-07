//! 回收站：软删 30 天，可恢复或彻底删除（对齐 Kotlin `TrashScreen`）。

use dioxus::prelude::*;
use pronto_core::categories::label_of;
use pronto_core::model::Memory;
use pronto_core::timefmt::{format_full, now_ms};

use crate::icons;
use crate::store::Store;

const TRASH_KEEP_DAYS: i64 = 30;
const DAY_MS: i64 = 86_400_000;

#[component]
pub fn TrashPage(store: Store, rev: u32, on_back: EventHandler<()>) -> Element {
    let _ = rev;
    let now = use_memo(now_ms);
    let mut tick = use_signal(|| 0u32);
    let _ = *tick.read();
    let items = store.trash();
    let total = items.len();
    let mut confirm_purge = use_signal(|| None::<i64>);
    let mut unlock_open = use_signal(|| false);
    let mut unlock_pin = use_signal(String::new);
    let mut unlock_status = use_signal(|| String::new());

    let store_d = store.clone();
    let purge_id = *confirm_purge.read();
    let hidden_privacy = store.hidden_trash_count();

    let purge_name = purge_id
        .and_then(|id| store.get(id))
        .map(|m| {
            if m.title.trim().is_empty() {
                m.content.chars().take(18).collect::<String>()
            } else {
                m.title.clone()
            }
        })
        .unwrap_or_default();

    rsx! {
        div { class: "app",
            header { class: "topbar",
                button { class: "round-btn", aria_label: "返回", onclick: move |_| on_back.call(()), {icons::icon("back")} }
                div { class: "heading",
                    h1 { "回收站" }
                    span { class: "sub", "保留 30 天，到期自动清除" }
                }
                div { class: "actions",
                    span { class: "badge muted", "{total} 条" }
                }
            }
            main { class: "content trash-content",
                if hidden_privacy > 0 {
                    div { class: "privacy-locked",
                        div { class: "row",
                            {icons::icon("lock")}
                            span { class: "t-body-lg", "{hidden_privacy} 条隐私记忆已隐藏" }
                        }
                        p { class: "note", "验证 PIN 后才能查看和恢复；生物识别由 Android 壳提供。" }
                        button {
                            class: "btn secondary",
                            style: "margin-top:10px",
                            onclick: move |_| {
                                unlock_status.set(String::new());
                                unlock_pin.set(String::new());
                                unlock_open.set(true);
                            },
                            "验证查看"
                        }
                    }
                }
                if total == 0 && hidden_privacy == 0 {
                    div { class: "empty-state",
                        div { class: "empty-icon", {icons::icon("trash")} }
                        h2 { class: "t-lg", "回收站为空" }
                        p { class: "t-body", "删除的记忆会在这里保留 30 天，期间可以随时恢复" }
                    }
                } else {
                    for memory in items {
                        TrashCard {
                            key: "{memory.id}",
                            memory: memory.clone(),
                            now: *now.read(),
                            on_restore: {
                                let s = store.clone();
                                let id = memory.id;
                                move |_| { s.restore(id); }
                            },
                            on_purge: {
                                let mut ask = confirm_purge;
                                let id = memory.id;
                                move |_| { ask.set(Some(id)); }
                            },
                        }
                    }
                }
            }
            if *unlock_open.read() {
                div { class: "guard-scrim", onclick: move |_| unlock_open.set(false) }
                div { class: "confirm-dialog",
                    h3 { "验证隐私记忆" }
                    p { "输入隐私 PIN 后，本会话可在回收站查看和恢复隐私条目。" }
                    input {
                        class: "dialog-input",
                        r#type: "password",
                        inputmode: "numeric",
                        placeholder: "隐私 PIN",
                        value: "{unlock_pin}",
                        oninput: move |e| unlock_pin.set(e.value()),
                    }
                    if !unlock_status.read().is_empty() {
                        p { class: "detail-content", "{unlock_status}" }
                    }
                    div { class: "confirm-actions",
                        button { class: "btn secondary", onclick: move |_| unlock_open.set(false), "取消" }
                        button {
                            class: "btn primary",
                            onclick: move |_| {
                                let cur = crate::prefs::get();
                                let input = unlock_pin.read().clone();
                                if cur.verify_decoy_pin(&input) {
                                    crate::prefs::set_privacy_decoy_mode(true);
                                    unlock_open.set(false);
                                    unlock_status.set("诱饵 PIN：没有可显示的隐私记忆".into());
                                    let v = *tick.read() + 1;
                                    tick.set(v);
                                } else if cur.verify_pin(&input) {
                                    crate::prefs::set_privacy_unlocked(true);
                                    crate::secure::set_secure(true);
                                    unlock_open.set(false);
                                    let v = *tick.read() + 1;
                                    tick.set(v);
                                } else {
                                    crate::prefs::set_privacy_unlocked(false);
                                    crate::prefs::set_privacy_decoy_mode(false);
                                    crate::secure::set_secure(false);
                                    unlock_status.set("PIN 不正确".into());
                                }
                            },
                            "解锁"
                        }
                    }
                }
            }
            if purge_id.is_some() {
                div { class: "menu-scrim", onclick: move |_| confirm_purge.set(None) }
                div { class: "confirm-dialog",
                    h3 { "彻底删除" }
                    p { "「{purge_name}」将被永久删除，图片也会一并清除，无法恢复。" }
                    div { class: "confirm-actions",
                        button { class: "btn secondary", onclick: move |_| confirm_purge.set(None), "取消" }
                        button {
                            class: "btn danger",
                            onclick: move |_| {
                                if let Some(id) = *confirm_purge.read() {
                                    store_d.purge(id);
                                }
                                confirm_purge.set(None);
                            },
                            "彻底删除"
                        }
                    }
                }
            }
        }
    }
}

#[component]
fn TrashCard(
    memory: Memory,
    now: i64,
    on_restore: EventHandler<()>,
    on_purge: EventHandler<()>,
) -> Element {
    let deleted = memory.deleted_at.unwrap_or(now);
    let left = (TRASH_KEEP_DAYS - (now - deleted).div_euclid(DAY_MS)).max(0);
    let stamp = format_full(deleted);
    let cat = label_of(&memory.category);
    let text = if memory.content.trim().is_empty() {
        memory.title.clone()
    } else {
        memory.content.clone()
    };
    let thumb = memory
        .images
        .iter()
        .find(|p| !p.trim().is_empty())
        .and_then(|p| pronto_core::image::data_url_cached(p, 240 * 1024).ok());
    let urgent = if left <= 3 { " urgent" } else { "" };

    rsx! {
        article { class: "trash-card",
            div { class: "trash-head",
                span { class: "t-label", "{cat}" }
                if memory.privacy {
                    {icons::icon("lock")}
                }
                span { class: "spacer" }
                span { class: "trash-left{urgent}", "剩 {left} 天" }
            }
            div { class: "trash-body",
                p { class: "t-body-lg trash-text", "{text}" }
                if let Some(src) = thumb {
                    img { class: "trash-thumb", src: "{src}", alt: "缩略图" }
                }
            }
            p { class: "trash-since", "删除于 {stamp}" }
            div { class: "trash-acts",
                button { class: "trash-act restore", onclick: move |_| on_restore.call(()), "恢复" }
                button { class: "trash-act purge", onclick: move |_| on_purge.call(()), "彻底删除" }
            }
        }
    }
}
