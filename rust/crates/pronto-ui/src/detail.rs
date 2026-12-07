//! 记忆详情页（阅读态）——按 Kotlin `MemoryDetailScreen.kt` 的版式复刻。
//!
//! 版式依据（行号见 `docs/rust/UI-PARITY.md`）：
//! - 整页是 `detailSurface` 纯白纸面（深色 #131315），**不挂背景图也不做玻璃**；
//!   顶栏固定不滚、无背景无分隔线（`SgPageHeader(title = "")`）。
//! - 内容列：图片画廊（4:5 折叠轮播，不是网格）→ Hero 标题 30/38 Bold（最多 3 行）
//!   → 元信息（`yyyy年M月d日 HH:mm` · 5dp 分类点 · 分类名 Label）→ 标签胶囊
//!   → 「原始输入」小节标题 TitleMedium + surfaceVariant 22dp 圆角正文卡（内边距 16）。
//! - 没有底部操作条：8 个操作全在右上「更多」菜单（宽 200、圆角 30、行高 48、图标 20）。
//! - 大图查看器是**全屏纯黑**，右上 40dp 白圆关闭、其左 40dp 白圆删除。

use dioxus::prelude::*;
use pronto_core::categories::{color_of, label_of};
use pronto_core::model::Memory;
use pronto_core::reminder;
use pronto_core::timefmt::{format_full, now_ms};

use crate::icons;
use crate::store::Store;

#[component]
pub fn DetailPage(
    memory: Memory,
    store: Store,
    rev: u32,
    on_back: EventHandler<()>,
    on_edit: EventHandler<Memory>,
) -> Element {
    let _ = rev;
    // 优先读 store 最新（编辑后返回）
    let memory = store.get(memory.id).unwrap_or(memory);
    let gone = memory.deleted_at.is_some();
    let memory_id = memory.id;

    let title = if !memory.title.is_empty() {
        memory.title.clone()
    } else {
        memory
            .content
            .lines()
            .find(|l| !l.trim().is_empty())
            .map(|l| l.to_string())
            .unwrap_or_else(|| "记忆".into())
    };
    let content = if memory.content.is_empty() {
        memory.title.clone()
    } else {
        memory.content.clone()
    };
    let mut images: Vec<String> = memory
        .images
        .iter()
        .filter(|p| !p.trim().is_empty())
        .cloned()
        .collect();
    // 去重但保持原顺序：`sort` 会把相册选图顺序打乱（与 Kotlin 的画廊顺序不一致）。
    {
        let mut seen = std::collections::HashSet::new();
        images.retain(|p| seen.insert(p.clone()));
    }
    // 内联上限：一屏最多 8 张（折叠轮播只露前后两张），单张 1.2 MB。
    const GALLERY_MAX_BYTES: usize = 1200 * 1024;
    const GALLERY_MAX_ITEMS: usize = 8;
    // 画廊数据放进信号：删除单张图后只刷新本地列表，不必整页重载。
    let mut gallery_images = use_signal(|| images.clone());
    // 编辑页增删图片后返回：rev 变化时把 store 里的最新列表灌回画廊。
    {
        let mut gallery_images = gallery_images;
        let store_for_sync = store.clone();
        use_effect(move || {
            let _ = rev;
            if let Some(m) = store_for_sync.get(memory_id) {
                let latest: Vec<String> = m
                    .images
                    .iter()
                    .filter(|p| !p.trim().is_empty())
                    .cloned()
                    .collect();
                let mut seen = std::collections::HashSet::new();
                let latest: Vec<String> = latest.into_iter().filter(|p| seen.insert(p.clone())).collect();
                if latest != *gallery_images.peek() {
                    gallery_images.set(latest);
                }
            }
        });
    }
    let mut gallery_page = use_signal(|| 0usize);
    let mut viewer_page = use_signal(|| 0usize);
    // 缩略图保留「画廊原始下标」：解码失败被过滤掉时，删除按钮仍删对图。
    let thumbs: Vec<(usize, String)> = gallery_images
        .read()
        .iter()
        .enumerate()
        .take(GALLERY_MAX_ITEMS)
        .filter_map(|(i, path)| {
            pronto_core::image::data_url_cached(path, GALLERY_MAX_BYTES)
                .ok()
                .map(|url| (i, url))
        })
        .collect();
    let has_images = !thumbs.is_empty();
    // 横滑页码：位置只有 JS 读得到（同首页下拉，见 gesture.rs），
    // 由局部 eval 把 `.carousel-scroll` / `.viewer-scroll` 的当前页送回来；页面卸载即断开。
    use_future(move || {
        let mut gallery_page = gallery_page;
        let mut viewer_page = viewer_page;
        async move {
            let mut eval = dioxus::document::eval(
                r#"
const hooked = new WeakSet();
const emit = (el, key) => {
  const w = el.clientWidth || 1;
  dioxus.send({ k: key, i: Math.round(el.scrollLeft / w) });
};
const bind = (el, key) => {
  if (!el || hooked.has(el)) return;
  hooked.add(el);
  if (key === 'viewer') {
    const init = parseInt(el.dataset.init || '0', 10) || 0;
    requestAnimationFrame(() => { el.scrollLeft = init * (el.clientWidth || 1); emit(el, key); });
  }
  el.addEventListener('scroll', () => emit(el, key), { passive: true });
  emit(el, key);
};
const scan = () => {
  document.querySelectorAll('.carousel-scroll').forEach((el) => bind(el, 'carousel'));
  document.querySelectorAll('.viewer-scroll').forEach((el) => bind(el, 'viewer'));
};
scan();
new MutationObserver(scan).observe(document.body, { childList: true, subtree: true });
await new Promise(() => {});
"#,
            );
            while let Ok(v) = eval.recv::<serde_json::Value>().await {
                let key = v.get("k").and_then(|x| x.as_str()).unwrap_or("");
                let i = v.get("i").and_then(|x| x.as_u64()).unwrap_or(0) as usize;
                if key == "carousel" {
                    gallery_page.set(i);
                } else if key == "viewer" {
                    viewer_page.set(i);
                }
            }
        }
    });
    let total_images = thumbs.len();
    // 两个删除入口各持一份仓库句柄（Store 不是 Copy，闭包各自 move）。
    let store_for_viewer = store.clone();
    let store_for_gallery = store.clone();
    let show_content =
        !content.trim().is_empty() && !(has_images && content.trim() == title.trim());
    let stamp = format_full(memory.created_at);
    let cat_label = label_of(&memory.category);
    let cat_color = color_of(&memory.category);
    // 两个删除入口各自持一份下标表（闭包要 move，thumbs 本身还要给轮播用）。
    let thumbs_for_viewer = thumbs.clone();
    let thumbs_for_gallery = thumbs.clone();
    let mut menu_open = use_signal(|| false);
    let menu_exiting = use_signal(|| false);
    let mut confirm_delete = use_signal(|| false);
    let mut viewer = use_signal(|| None::<usize>);
    // 全屏看图是本页内的「二级页」：返回手势先关查看器，再退到详情页的上一级。
    let mut viewer_open = use_signal(|| viewer.peek().is_some());
    use_effect(move || viewer_open.set(viewer.read().is_some()));
    crate::nav::use_layer_back(viewer_open, move || viewer.set(None));
    let mut reminder_open = use_signal(|| false);
    let mut summary_open = use_signal(|| false);
    let mut toast = use_signal(|| String::new());
    let edit_payload = memory.clone();
    let reminder_payload = memory.clone();
    let summary_payload = memory.clone();
    let toggle_payload = memory.clone();
    let archive_payload = memory.clone();
    let privacy_payload = memory.clone();

    let mut toggle_realtime = {
        let store = store.clone();
        let mut toast = toast;
        move || {
            let mut next = toggle_payload.clone();
            next.realtime = !next.realtime;
            next.updated_at = now_ms();
            store.update(next);
            toast.set(if toggle_payload.realtime {
                "已取消实时动态".into()
            } else {
                "已设为实时动态".into()
            });
        }
    };
    let mut toggle_archive = {
        let store = store.clone();
        let mut toast = toast;
        move || {
            let mut next = archive_payload.clone();
            next.archived = !next.archived;
            next.updated_at = now_ms();
            store.update(next);
            toast.set(if archive_payload.archived {
                "已取消归档".into()
            } else {
                "已归档".into()
            });
        }
    };
    let mut toggle_privacy = {
        let store = store.clone();
        let mut toast = toast;
        move || {
            if !crate::prefs::get().privacy_on {
                toast.set("先在「设置 → 隐私记忆」开启总开关".into());
                return;
            }
            let mut next = privacy_payload.clone();
            next.privacy = !next.privacy;
            next.updated_at = now_ms();
            store.update(next);
            toast.set(if privacy_payload.privacy {
                "已移出隐私记忆".into()
            } else {
                "已设为隐私记忆".into()
            });
        }
    };

    rsx! {
        div { class: "paper detail-page",
            if gone {
                div { class: "empty-state",
                    div { class: "empty-icon", {icons::icon("trash")} }
                    h2 { "记忆已移入回收站" }
                    button {
                        class: "btn primary",
                        onclick: move |_| on_back.call(()),
                        "返回"
                    }
                }
            } else {
                header { class: "topbar plain detail-topbar",
                    div { class: "actions", style: "margin-left:0",
                        button {
                            class: "round-btn",
                            aria_label: "返回",
                            onclick: move |_| on_back.call(()),
                            {icons::icon("back")}
                        }
                    }
                    // 标题在正文 Hero 区，顶栏标题传空串（仍占一个行高，保持 56dp 节奏）
                    h1 { "" }
                    div { class: "actions",
                        button {
                            class: "round-btn",
                            aria_label: "更多",
                            onclick: move |_| {
                                if *menu_open.read() {
                                    crate::popup::close(menu_open, menu_exiting);
                                } else {
                                    menu_open.set(true);
                                }
                            },
                            {icons::icon("more")}
                        }
                    }
                }

                if *menu_open.read() {
                    div { class: "menu-scrim", onclick: move |_| crate::popup::close(menu_open, menu_exiting) }
                    div {
                        class: if *menu_exiting.read() { "detail-menu closing" } else { "detail-menu" },
                        button {
                            class: "menu-row",
                            onclick: move |_| {
                                crate::popup::close(menu_open, menu_exiting);
                                on_edit.call(edit_payload.clone());
                            },
                            {icons::icon("edit")}
                            span { "编辑" }
                        }
                        button {
                            class: "menu-row",
                            onclick: move |_| { crate::popup::close(menu_open, menu_exiting); toast.set("分享为图片：P4 待接平台能力".into()); },
                            {icons::icon("share")}
                            span { "分享为图片" }
                        }
                        button {
                            class: "menu-row",
                            onclick: move |_| { crate::popup::close(menu_open, menu_exiting); summary_open.set(true); },
                            {icons::icon("sparkle")}
                            span { "智能总结" }
                        }
                        button {
                            class: "menu-row",
                            onclick: move |_| {
                                crate::popup::close(menu_open, menu_exiting);
                                toggle_realtime();
                            },
                            {icons::icon("bell")}
                            span { if memory.realtime { "取消实时动态" } else { "设为实时动态" } }
                        }
                        button {
                            class: "menu-row",
                            onclick: move |_| { crate::popup::close(menu_open, menu_exiting); reminder_open.set(true); },
                            {icons::icon("event")}
                            span { if memory.has_reminder() { "修改提醒" } else { "添加到提醒事项" } }
                        }
                        button {
                            class: "menu-row",
                            onclick: move |_| {
                                crate::popup::close(menu_open, menu_exiting);
                                toggle_archive();
                            },
                            {icons::icon("archive")}
                            span { if memory.archived { "恢复记忆" } else { "归档" } }
                        }
                        if crate::prefs::get().privacy_on {
                            button {
                                class: "menu-row",
                                onclick: move |_| {
                                    crate::popup::close(menu_open, menu_exiting);
                                    toggle_privacy();
                                },
                                {icons::icon("lock")}
                                span { if memory.privacy { "取消隐私记忆" } else { "设为隐私记忆" } }
                            }
                        }
                        div { class: "menu-sep" }
                        button {
                            class: "menu-row danger",
                            onclick: move |_| { crate::popup::close(menu_open, menu_exiting); confirm_delete.set(true); },
                            {icons::icon("trash")}
                            span { "删除" }
                        }
                    }
                }

                if *reminder_open.read() {
                    ReminderSheet {
                        store: store.clone(),
                        memory: reminder_payload.clone(),
                        on_close: move |_| reminder_open.set(false),
                    }
                }

                if *summary_open.read() {
                    SummarySheet {
                        memory: summary_payload.clone(),
                        on_close: move |_| summary_open.set(false),
                    }
                }

                if *confirm_delete.read() {
                    div { class: "guard-scrim", onclick: move |_| confirm_delete.set(false) }
                    div { class: "confirm-dialog",
                        h3 { "删除记忆" }
                        p { "删除后会移入回收站，30 天内可恢复。" }
                        div { class: "confirm-actions",
                            button {
                                class: "btn secondary",
                                onclick: move |_| confirm_delete.set(false),
                                "取消"
                            }
                            button {
                                class: "btn danger",
                                onclick: {
                                    let store = store.clone();
                                    let id = memory.id;
                                    move |_| {
                                        store.soft_delete(id);
                                        confirm_delete.set(false);
                                        on_back.call(());
                                    }
                                },
                                "删除"
                            }
                        }
                    }
                }

                if let Some(index) = *viewer.read() {
                    div { class: "image-viewer",
                        div { class: "viewer-scroll", "data-init": "{index.min(total_images.saturating_sub(1))}",
                            div { class: "viewer-track",
                                for (_i, src) in thumbs.iter() {
                                    div { class: "viewer-slide",
                                        img { src: "{src}", alt: "记忆图片" }
                                    }
                                }
                            }
                        }
                        span { class: "viewer-count",
                            "{(*viewer_page.read()).min(total_images.saturating_sub(1)) + 1}/{total_images}"
                        }
                        button {
                            class: "viewer-del",
                            aria_label: "删除图片",
                            onclick: move |_| {
                                let view_pos = (*viewer_page.read()).min(total_images.saturating_sub(1));
                                let Some((orig_idx, _)) = thumbs_for_viewer.get(view_pos) else { return };
                                let orig_idx = *orig_idx;
                                delete_gallery_image(gallery_images, gallery_page, viewer_page, viewer, toast, store_for_viewer.clone(), memory_id, orig_idx, view_pos);
                            },
                            {icons::icon("trash")}
                        }
                        button {
                            class: "viewer-close",
                            aria_label: "关闭图片",
                            onclick: move |_| viewer.set(None),
                            {icons::icon("close")}
                        }
                    }
                }

                main { class: "detail-body",
                    // 画廊：4:5 横滑轮播（MemoryImageGallery.kt）——左右滑动换页，右下 i/n 计数
                    if !thumbs.is_empty() {
                        div { class: "carousel",
                            div { class: "carousel-scroll",
                                div { class: "carousel-track",
                                    for (view_pos, (_orig_idx, src)) in thumbs.iter().enumerate() {
                                        div {
                                            class: "slide",
                                            onclick: move |_| {
                                                viewer_page.set(view_pos);
                                                viewer.set(Some(view_pos));
                                            },
                                            img { src: "{src}", alt: "记忆图片" }
                                        }
                                    }
                                }
                            }
                            span { class: "count-badge",
                                "{(*gallery_page.read()).min(total_images.saturating_sub(1)) + 1}/{total_images}"
                            }
                            button {
                                class: "del-badge",
                                aria_label: "删除图片",
                                onclick: move |_| {
                                    let view_pos = (*gallery_page.read()).min(total_images.saturating_sub(1));
                                    let Some((orig_idx, _)) = thumbs.get(view_pos) else { return };
                                let orig_idx = *orig_idx;
                                    delete_gallery_image(gallery_images, gallery_page, viewer_page, viewer, toast, store_for_gallery.clone(), memory_id, orig_idx, view_pos);
                                },
                                {icons::icon("trash")}
                            }
                        }
                    }

                    h1 { class: "hero", "{title}" }
                    div { class: "detail-meta",
                        span { class: "stamp", "{stamp}" }
                        span { class: "cat-dot", style: "background:{cat_color}" }
                        span { class: "cat-label", "{cat_label}" }
                    }

                    if !memory.tags.is_empty() {
                        div { class: "tags",
                            for tag in memory.tags.clone() {
                                span { class: "tag", "{tag}" }
                            }
                        }
                    }

                    if show_content {
                        h2 { class: "section-title", "原始输入" }
                        div { class: "body-card",
                            p { class: "body-text", "{content}" }
                        }
                    }

                    if !memory.birthday.trim().is_empty() {
                        h2 { class: "section-title", "生日" }
                        div { class: "info-card",
                            div { class: "info-row",
                                {icons::icon("cake")}
                                span { "{memory.birthday} 的生日" }
                            }
                        }
                    }

                    h2 { class: "section-title", "提醒" }
                    if memory.has_reminder() {
                        div { class: "info-card",
                            div { class: "info-row",
                                {icons::icon("event")}
                                span { "{format_full(memory.reminder_at)}" }
                            }
                            div { class: "info-row",
                                span { class: "t-body on2", "{lead_label(memory.reminder_lead_min)} · {repeat_label(memory.reminder_repeat)}" }
                            }
                        }
                    } else {
                        div { class: "info-card",
                            div { class: "info-row",
                                {icons::icon("event")}
                                span { class: "t-body on2", "尚未设置提醒" }
                            }
                            button {
                                class: "btn small primary",
                                style: "align-self:flex-start",
                                onclick: move |_| reminder_open.set(true),
                                "设置提醒"
                            }
                        }
                    }
                }

                if !toast.read().is_empty() {
                    div { class: "chat-toast", "{toast}" }
                }
            }
        }
    }
}

/// 提前量与重复规则文案统一由核心模块维护。
fn lead_label(minutes: i32) -> String {
    reminder::lead_minutes_label(minutes)
}

fn repeat_label(repeat: i32) -> String {
    reminder::repeat_label(repeat)
}

/// 提醒设置弹层：预设与自定义值最终都交给核心 reminder API 校验。
#[component]
fn ReminderSheet(store: Store, memory: Memory, on_close: EventHandler<()>) -> Element {
    let initial_lead = memory.reminder_lead_min;
    let initial_repeat = memory.reminder_repeat;
    let lead_is_preset = reminder::LEAD_PRESET_MINUTES.contains(&initial_lead);
    let repeat_is_preset = (0..=reminder::REPEAT_BIRTHDAY_YEARLY).contains(&initial_repeat);

    let mut dt = use_signal(|| default_dt(memory.reminder_at));
    let mut lead = use_signal(|| if lead_is_preset { initial_lead } else { 0 });
    let mut repeat = use_signal(|| if repeat_is_preset { initial_repeat } else { 0 });
    let mut custom_lead = use_signal(|| !lead_is_preset);
    let mut custom_repeat = use_signal(|| !repeat_is_preset);
    let mut lead_text = use_signal(|| {
        if lead_is_preset {
            "1".to_string()
        } else {
            initial_lead.to_string()
        }
    });
    let mut repeat_days_text = use_signal(|| {
        reminder::custom_repeat_days(initial_repeat)
            .unwrap_or(1)
            .to_string()
    });
    let mut err = use_signal(String::new);

    let lead_now = *lead.read();
    let repeat_now = *repeat.read();
    let custom_lead_now = *custom_lead.read();
    let custom_repeat_now = *custom_repeat.read();
    let lead_presets = [
        (0, "准时"),
        (5, "5 分"),
        (10, "10 分"),
        (15, "15 分"),
        (30, "30 分"),
        (60, "1 小时"),
        (1440, "1 天"),
    ];
    let repeat_presets = [
        (0, "不重复"),
        (1, "每天"),
        (2, "每周"),
        (3, "每月"),
        (4, "每年"),
        (5, "生日（每年）"),
    ];

    rsx! {
        div { class: "menu-scrim", onclick: move |_| on_close.call(()) }
        div { class: "bottom-sheet",
            div { class: "sheet-head",
                div { class: "chat-title",
                    h2 { "提醒" }
                    p { "目标时刻 + 提前量 + 重复" }
                }
                button {
                    class: "circle-btn",
                    aria_label: "关闭",
                    onclick: move |_| on_close.call(()),
                    {icons::icon("close")}
                }
                button {
                    class: "circle-btn",
                    aria_label: "保存提醒",
                    onclick: {
                        let store = store.clone();
                        let on_close = on_close.clone();
                        let id = memory.id;
                        move |_| {
                            let lead_min = if *custom_lead.read() {
                                match lead_text.read().trim().parse::<i32>() {
                                    Ok(value) if (1..=reminder::MAX_LEAD_MINUTES).contains(&value) => value,
                                    _ => {
                                        err.set("自定义提前量须为 1–9999 分钟".into());
                                        return;
                                    }
                                }
                            } else {
                                *lead.read()
                            };
                            let repeat_value = if *custom_repeat.read() {
                                let days = match repeat_days_text.read().trim().parse::<i32>() {
                                    Ok(value) => value,
                                    Err(_) => {
                                        err.set("自定义重复须为 1–365 天".into());
                                        return;
                                    }
                                };
                                match reminder::encode_custom_repeat(days) {
                                    Some(value) => value,
                                    None => {
                                        err.set("自定义重复须为 1–365 天".into());
                                        return;
                                    }
                                }
                            } else {
                                *repeat.read()
                            };
                            if let Err(error) = reminder::validate_reminder_rule(lead_min, repeat_value) {
                                err.set(error.to_string());
                                return;
                            }
                            let raw = dt.read().clone();
                            match pronto_core::timefmt::parse_datetime_local(&raw) {
                                Some(at) if at > now_ms() => {
                                    if store.set_reminder(id, at, lead_min, repeat_value) {
                                        crate::request_reminder_sync();
                                        on_close.call(());
                                    } else {
                                        err.set("保存失败：记忆不存在".into());
                                    }
                                }
                                Some(_) => err.set("提醒时间需晚于当前时间".into()),
                                None => err.set("时间格式无效".into()),
                            }
                        }
                    },
                    {icons::icon("check")}
                }
            }
            div { class: "sheet-body",
                div { class: "sheet-card",
                    h3 { class: "field-label", "时间" }
                    input {
                        class: "text-field",
                        r#type: "datetime-local",
                        value: "{dt}",
                        oninput: move |e| dt.set(e.value()),
                    }
                    if !err.read().is_empty() {
                        p { class: "t-sm", style: "color:var(--sg-danger);margin:8px 0 0", "{err}" }
                    }
                }
                div { class: "sheet-card",
                    h3 { class: "field-label", "提前提醒" }
                    div { class: "filters", style: "padding:0",
                        for (v, label) in lead_presets {
                            button {
                                class: "chip",
                                "data-selected": if !custom_lead_now && lead_now == v { "true" } else { "false" },
                                onclick: move |_| {
                                    lead.set(v);
                                    custom_lead.set(false);
                                },
                                "{label}"
                            }
                        }
                        button {
                            class: "chip",
                            "data-selected": if custom_lead_now { "true" } else { "false" },
                            onclick: move |_| custom_lead.set(true),
                            "自定义"
                        }
                    }
                    if custom_lead_now {
                        input {
                            class: "text-field",
                            r#type: "number",
                            min: "1",
                            max: "9999",
                            step: "1",
                            inputmode: "numeric",
                            placeholder: "提前分钟数（1–9999）",
                            value: "{lead_text}",
                            oninput: move |e| lead_text.set(e.value()),
                        }
                    }
                }
                div { class: "sheet-card",
                    h3 { class: "field-label", "重复" }
                    div { class: "filters", style: "padding:0",
                        for (v, label) in repeat_presets {
                            button {
                                class: "chip",
                                "data-selected": if !custom_repeat_now && repeat_now == v { "true" } else { "false" },
                                onclick: move |_| {
                                    repeat.set(v);
                                    custom_repeat.set(false);
                                },
                                "{label}"
                            }
                        }
                        button {
                            class: "chip",
                            "data-selected": if custom_repeat_now { "true" } else { "false" },
                            onclick: move |_| custom_repeat.set(true),
                            "自定义"
                        }
                    }
                    if custom_repeat_now {
                        input {
                            class: "text-field",
                            r#type: "number",
                            min: "1",
                            max: "365",
                            step: "1",
                            inputmode: "numeric",
                            placeholder: "每 N 天（1–365）",
                            value: "{repeat_days_text}",
                            oninput: move |e| repeat_days_text.set(e.value()),
                        }
                    }
                }
                if memory.has_reminder() {
                    button {
                        class: "btn danger",
                        style: "width:100%",
                        onclick: {
                            let store = store.clone();
                            let on_close = on_close.clone();
                            let id = memory.id;
                            move |_| {
                                if store.set_reminder(id, 0, 0, 0) {
                                    crate::request_reminder_sync();
                                    on_close.call(());
                                } else {
                                    err.set("清除失败：记忆不存在".into());
                                }
                            }
                        },
                        "清除提醒"
                    }
                }
            }
        }
    }
}

fn default_dt(reminder_at: i64) -> String {
    let ts = if reminder_at > 0 {
        reminder_at
    } else {
        now_ms() + 3_600_000
    };
    let full = format_full(ts);
    format_datetime_local(&full).unwrap_or_default()
}

/// `2026年11月28日 14:46` → `2026-11-28T14:46`
fn format_datetime_local(full: &str) -> Option<String> {
    let (date_part, time_part) = full.split_once(' ')?;
    let mut it = date_part.split('年');
    let y = it.next()?;
    let rest = it.next()?;
    let (m, d) = rest.split_once('月')?;
    let d = d.trim_end_matches('日');
    let m_pad = format!("{m:0>2}");
    let d_pad = format!("{d:0>2}");
    Some(format!("{y}-{m_pad}-{d_pad}T{time_part}"))
}

/// 智能总结底部弹层：先出本地提取，配置了 LLM 再异步换成 AI 结果。
#[component]
fn SummarySheet(memory: Memory, on_close: EventHandler<()>) -> Element {
    // (summary, is_offline, loading)
    let mut result = use_signal(|| None::<(pronto_core::summary::MemorySummary, bool, bool)>);
    let mem = memory.clone();
    use_effect(move || {
        let local = pronto_core::summary::local(&mem.title, &mem.content, &mem.tags);
        result.set(Some((local, true, true)));
        let cfg = pronto_core::llm::load_config();
        if !cfg.is_usable() {
            let local = pronto_core::summary::local(&mem.title, &mem.content, &mem.tags);
            result.set(Some((local, true, false)));
            return;
        }
        let title = mem.title.clone();
        let content = mem.content.clone();
        let tags = mem.tags.clone();
        let fb_title = title.clone();
        let fb_content = content.clone();
        let fb_tags = tags.clone();
        let mut out = result;
        match tokio::runtime::Handle::try_current() {
            Ok(handle) => {
                dioxus::prelude::spawn(async move {
                    let blocking = handle.spawn_blocking(move || {
                        let prompt = pronto_core::summary::user_prompt(&title, &content, &tags);
                        let msgs = vec![pronto_core::llm::ChatMsg {
                            role: "user".into(),
                            content: prompt,
                        }];
                        let raw = pronto_core::llm::chat_completion(&cfg, &msgs);
                        match raw {
                            Ok(text) => (
                                pronto_core::summary::parse(&text, &title, &content, &tags),
                                false,
                            ),
                            Err(_) => (
                                pronto_core::summary::local(&title, &content, &tags),
                                true,
                            ),
                        }
                    })
                    .await;
                    match blocking {
                        Ok((summary, offline)) => out.set(Some((summary, offline, false))),
                        Err(_) => {
                            let s = pronto_core::summary::local(&fb_title, &fb_content, &fb_tags);
                            out.set(Some((s, true, false)));
                        }
                    }
                });
            }
            Err(_) => {
                let s = pronto_core::summary::local(&mem.title, &mem.content, &mem.tags);
                out.set(Some((s, true, false)));
            }
        }
    });

    let snap = result.read().clone();
    rsx! {
        div { class: "sheet-scrim", onclick: move |_| on_close.call(()) }
        div { class: "bottom-sheet tall",
            div { class: "sheet-head",
                h2 { "智能总结" }
                button {
                    class: "round-btn",
                    aria_label: "关闭",
                    onclick: move |_| on_close.call(()),
                    {icons::icon("close")}
                }
            }
            div { class: "sheet-body", style: "padding:4px 20px 28px",
                match snap {
                    None => rsx! {
                        div { class: "set-info", "拾光正在总结这条记忆…" }
                    },
                    Some((s, offline, loading)) => rsx! {
                        if loading {
                            div { class: "set-info", "正在尝试 AI 总结，先看本地提取…" }
                        }
                        div {
                            class: "tag",
                            style: if offline {
                                "display:inline-block;margin-bottom:14px;background:var(--sg-surface-variant);color:var(--sg-on-2)"
                            } else {
                                "display:inline-block;margin-bottom:14px;background:var(--sg-accent-soft);color:var(--sg-accent-text)"
                            },
                            if offline { "本地提取 · 无需联网" } else { "AI 智能总结" }
                        }
                        div { class: "form-card",
                            div { class: "form-block",
                                div { class: "form-title", "一句话概括" }
                                p { class: "body-text", style: "font-weight:600", "{s.one_liner}" }
                            }
                            div { class: "form-sep" }
                            div { class: "form-block",
                                div { class: "form-title", "关键要点" }
                                for (i, point) in s.key_points.iter().enumerate() {
                                    p {
                                        key: "{i}",
                                        class: "body-text",
                                        style: "margin-top:6px",
                                        "{i + 1}. {point}"
                                    }
                                }
                            }
                            div { class: "form-sep" }
                            div { class: "form-block",
                                div { class: "form-title", "主题 / 情绪" }
                                span {
                                    class: "tag",
                                    style: "display:inline-block;background:var(--sg-accent-soft);color:var(--sg-accent-text)",
                                    "{s.mood}"
                                }
                            }
                            div { class: "form-sep" }
                            div { class: "form-block",
                                div { class: "form-title", "下一步" }
                                for step in s.next_steps.iter() {
                                    p {
                                        class: "body-text",
                                        style: "margin-top:6px",
                                        "· {step}"
                                    }
                                }
                            }
                        }
                    },
                }
            }
        }
    }
}

/// 删除画廊里原始下标 `orig_idx` 的图片（`view_pos` 是它在可见缩略图里的位置）：
/// 本地列表立即更新，同时写回仓库；最后一张删完就关掉查看器。
fn delete_gallery_image(
    mut gallery_images: Signal<Vec<String>>,
    mut gallery_page: Signal<usize>,
    mut viewer_page: Signal<usize>,
    mut viewer: Signal<Option<usize>>,
    mut toast: Signal<String>,
    store: Store,
    memory_id: i64,
    orig_idx: usize,
    view_pos: usize,
) {
    let removed = {
        let mut list = gallery_images.write();
        if orig_idx >= list.len() {
            return;
        }
        list.remove(orig_idx)
    };
    if let Some(mut current) = store.get(memory_id) {
        current.images.retain(|path| path != &removed);
        current.updated_at = now_ms();
        store.update(current);
    }
    let total = gallery_images.read().len();
    if total == 0 {
        viewer.set(None);
    }
    let cur = view_pos.min(total.saturating_sub(1));
    gallery_page.set(cur);
    let vp = *viewer_page.read();
    viewer_page.set(vp.min(total.saturating_sub(1)));
    toast.set("已删除这张图片".into());
}
