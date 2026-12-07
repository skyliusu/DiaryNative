//! 新建 / 编辑记忆——按 Kotlin `NewMemorySheet.kt` + `MemoryOptionsScreen.kt` 的版式复刻。
//!
//! 版式依据（行号见 `docs/rust/UI-PARITY.md`）：
//! - 顶栏：内边距 横 16 / 纵 12；左 44dp 圆形关闭（surfaceVariant + Close 20dp），
//!   中 `TitleMedium` 16/24 SemiBold 居中，右 44dp 圆形保存（Check 22dp，不可保存时 alpha .5）。
//! - 内容卡：surfaceVariant + 18dp 圆角 + 16 内边距；`BasicTextField` 无边框、无聚焦态，
//!   15/23 Medium、最小 260 最大 480（≈10–20 行）；光标色 accentText（#C24E00）。
//! - 卡底动作行：上接 1dp hairline，左「粘贴剪贴板」15/23 SemiBold，右「清空」14/22，
//!   末位「n 字」Label。
//! - 图片条：92dp 方形、圆角 20、间距 10、容器内边距 14；右上 22dp 删除角标；上限 6 张。
//! - 「更多选项」行：52dp，主文 BodyLarge、副文 Label、尾箭头 18dp；
//!   点开是独立选项页（页底 colors.bg、分组卡 24 圆角、行 52dp）。

use dioxus::prelude::*;
use pronto_core::categories::{DEFAULT_CATEGORY, SECTIONS, label_of};
use pronto_core::model::Memory;
use pronto_core::timefmt::now_ms;

use crate::icons;
use crate::store::Store;

/// 图片上限（Kotlin `take(6)`）。
const MAX_IMAGES: usize = 6;
/// 标题上限（Kotlin `n/40`）。
const TITLE_MAX: usize = 40;

/// 编辑器参数。`editing = None` 表示新建。
#[component]
pub fn EditorSheet(store: Store, editing: Option<Memory>, on_close: EventHandler<()>) -> Element {
    let is_edit = editing.is_some();
    let heading = if is_edit {
        "编辑记忆"
    } else {
        "新建记忆"
    };
    let initial = editing.clone().unwrap_or_default();
    let mut title = use_signal(|| initial.title.clone());
    let mut content = use_signal(|| initial.content.clone());
    let mut category = use_signal(|| {
        if initial.category.is_empty() {
            DEFAULT_CATEGORY.id.to_string()
        } else {
            initial.category.clone()
        }
    });
    let mut group_id = use_signal(|| initial.group_id);
    let mut images = use_signal(|| initial.images.clone());
    let mut options_open = use_signal(|| false);
    // 未保存改动：× 与系统返回都要先确认，避免误触丢内容。
    let mut confirm_close = use_signal(|| false);
    let baseline = use_hook(|| {
        (
            content.peek().clone(),
            title.peek().clone(),
            images.peek().clone(),
        )
    });
    let dirty = *content.read() != baseline.0
        || *title.read() != baseline.1
        || *images.read() != baseline.2;
    // 「更多选项」是页内二级页（没有独立 Route）：系统返回手势先关它，而不是退出
    // 整个新建/编辑页；关掉之后再次返回才走路由栈退到上一级。
    crate::nav::use_layer_back(options_open, move || options_open.set(false));
    let mut realtime = use_signal(|| initial.realtime);
    let mut archived = use_signal(|| initial.archived);
    let mut privacy = use_signal(|| initial.privacy);

    // 相册回写：轮询 picked_images.txt，把新选路径并入图片条（上限 6，去重）。
    use_future(move || async move {
        loop {
            tokio::time::sleep(std::time::Duration::from_millis(400)).await;
            let picked = crate::images::take_picked_images();
            if picked.is_empty() {
                continue;
            }
            let mut imgs = images.write();
            for p in picked {
                if !imgs.contains(&p) && imgs.len() < MAX_IMAGES {
                    imgs.push(p);
                }
            }
        }
    });
    let image_list = images.read().clone();
    let groups = store.list_groups();

    let content_len = content.read().chars().count();
    let title_len = title.read().chars().count();
    // 编辑态同样要求正文非空：空正文保存会把记忆内容清空（只留标题）。
    let can_save = !content.read().trim().is_empty() || !title.read().trim().is_empty();

    let cat_id = category.read().clone();
    let cat_label = label_of(&cat_id);
    let group_name = groups
        .iter()
        .find(|g| g.id == *group_id.read())
        .map(|g| g.name.clone())
        .unwrap_or_else(|| "未分组".into());

    let submit = {
        let store = store.clone();
        let on_close = on_close.clone();
        let editing = editing.clone();
        move |_| {
            let body = content.read().trim().to_string();
            let head = title.read().trim().to_string();
            if body.is_empty() && head.is_empty() {
                return;
            }
            let content_final = if body.is_empty() && !is_edit {
                head.clone()
            } else {
                body
            };
            let gid = *group_id.read();
            let imgs = images.read().clone();
            if let Some(mut base) = editing.clone() {
                base.title = head;
                base.content = content_final;
                base.category = category.read().clone();
                base.group_id = gid;
                base.images = imgs;
                base.realtime = *realtime.read();
                base.archived = *archived.read();
                base.privacy = *privacy.read();
                base.updated_at = now_ms();
                store.update(base);
            } else {
                store.insert(Memory {
                    title: head,
                    content: content_final,
                    category: category.read().clone(),
                    group_id: gid,
                    images: imgs,
                    source: "manual".into(),
                    realtime: *realtime.read(),
                    archived: *archived.read(),
                    privacy: *privacy.read(),
                    ..Default::default()
                });
            }
            on_close.call(());
        }
    };

    // 选项页（Kotlin MemoryOptionsScreen：页底 colors.bg、返回 + 标题、分组卡）
    if *options_open.read() {
        return rsx! {
            div { class: "options-page",
                header { class: "topbar plain",
                    div { class: "actions", style: "margin-left:0",
                        button {
                            class: "round-btn",
                            aria_label: "返回",
                            onclick: move |_| options_open.set(false),
                            {icons::icon("back")}
                        }
                    }
                    h1 { "更多选项" }
                }
                div { class: "options-list",
                    div { class: "group-title", "标题" }
                    div { class: "group-card",
                        input {
                            class: "text-field",
                            style: "margin:8px 0",
                            maxlength: "{TITLE_MAX}",
                            placeholder: "给这条记忆起个标题",
                            value: "{title}",
                            oninput: move |e| title.set(e.value()),
                        }
                        div { class: "t-label on3", style: "padding:0 2px 8px", "{title_len}/{TITLE_MAX}" }
                    }

                    div { class: "group-title", "分类" }
                    div { class: "group-card",
                        for (i, sec) in SECTIONS.iter().filter(|s| !s.id.is_empty()).enumerate() {
                            for c in sec.categories {
                                button {
                                    class: "opt-sub-row",
                                    onclick: move |_| category.set(c.id.to_string()),
                                    span { class: "dot", style: "background:{c.color}" }
                                    span { "{c.label}" }
                                    if *category.read() == c.id {
                                        span { class: "check", {icons::icon("check")} }
                                    }
                                }
                            }
                            if i + 1 < SECTIONS.iter().filter(|s| !s.id.is_empty()).count() {
                                div { class: "opt-divider" }
                            }
                        }
                    }

                    if !groups.is_empty() {
                        div { class: "group-title", "分组" }
                        div { class: "group-card",
                            button {
                                class: "opt-sub-row",
                                onclick: move |_| group_id.set(0),
                                span { "未分组" }
                                if *group_id.read() == 0 {
                                    span { class: "check", {icons::icon("check")} }
                                }
                            }
                            div { class: "opt-divider" }
                            for g in groups.clone() {
                                button {
                                    class: "opt-sub-row",
                                    onclick: {
                                        let id = g.id;
                                        move |_| group_id.set(id)
                                    },
                                    span { "{g.name}" }
                                    if *group_id.read() == g.id {
                                        span { class: "check", {icons::icon("check")} }
                                    }
                                }
                            }
                        }
                    }

                    div { class: "group-title", "状态" }
                    div { class: "group-card",
                        div { class: "opt-row",
                            div { class: "grow",
                                div { "实时动态" }
                                div { class: "opt-sub", "置顶并显示在实时区" }
                            }
                            button {
                                class: "switch",
                                "data-on": if *realtime.read() { "true" } else { "false" },
                                onclick: move |_| { let v = *realtime.read(); realtime.set(!v); },
                            }
                        }
                        div { class: "opt-divider" }
                        div { class: "opt-row",
                            div { class: "grow",
                                div { "归档" }
                                div { class: "opt-sub", "移出主列表，在「已归档」里查看" }
                            }
                            button {
                                class: "switch",
                                "data-on": if *archived.read() { "true" } else { "false" },
                                onclick: move |_| { let v = *archived.read(); archived.set(!v); },
                            }
                        }
                        if crate::prefs::get().privacy_on {
                            div { class: "opt-divider" }
                            div { class: "opt-row",
                                div { class: "grow",
                                    div { "隐私记忆" }
                                    div { class: "opt-sub", "解锁后才显示内容" }
                                }
                                button {
                                    class: "switch",
                                    "data-on": if *privacy.read() { "true" } else { "false" },
                                    onclick: move |_| { let v = *privacy.read(); privacy.set(!v); },
                                }
                            }
                        }
                    }
                    div { style: "height:40px" }
                }
            }
        };
    }

    rsx! {
        div { class: "editor-page",
            header { class: "editor-bar",
                button {
                    class: "circle-btn",
                    aria_label: "关闭",
                    onclick: move |_| {
                        if dirty {
                            confirm_close.set(true);
                        } else {
                            on_close.call(());
                        }
                    },
                    {icons::icon("close")}
                }
                h1 { "{heading}" }
                button {
                    class: "circle-btn",
                    aria_label: if is_edit { "更新" } else { "保存" },
                    "data-disabled": if can_save { "false" } else { "true" },
                    disabled: !can_save,
                    onclick: submit,
                    {icons::icon("check")}
                }
            }

            div { class: "editor-scroll",
                // 内容卡：surfaceVariant + 18 圆角 + 16 内边距，输入框无边框
                div { class: "sheet-card",
                    textarea {
                        class: "editor-content",
                        placeholder: "输入或粘贴记忆内容…",
                        value: "{content}",
                        oninput: move |e| content.set(e.value()),
                    }
                    div { class: "editor-foot",
                        button {
                            class: "paste",
                            onclick: move |_| {
                                let mut content = content;
                                spawn(async move {
                                    let script = r#"
(async function(){
  try {
    const t = await navigator.clipboard.readText();
    dioxus.send(t || "");
  } catch (e) {
    dioxus.send("");
  }
})();
"#;
                                    let mut eval = dioxus::document::eval(script);
                                    if let Ok(text) = eval.recv::<String>().await {
                                        if !text.trim().is_empty() {
                                            let mut cur = content.read().clone();
                                            if !cur.is_empty() && !cur.ends_with('\n') {
                                                cur.push('\n');
                                            }
                                            cur.push_str(&text);
                                            content.set(cur);
                                        }
                                    }
                                });
                            },
                            "粘贴剪贴板"
                        }
                        if content_len > 0 {
                            button {
                                class: "clear",
                                onclick: move |_| content.set(String::new()),
                                "清空"
                            }
                        }
                        span { class: "count", "{content_len} 字" }
                    }
                }

                // 图片段：Label + n/6 + 92dp 缩略图条
                div { class: "editor-label",
                    span { "图片" }
                    span { "{image_list.len()}/{MAX_IMAGES}" }
                }
                div { class: "sheet-card", style: "padding:0",
                    if image_list.is_empty() {
                        button {
                            class: "more-row",
                            onclick: move |_| crate::images::request_image_pick("editor"),
                            span { class: "plus", style: "width:36px;height:36px;border-radius:12px;display:grid;place-items:center;background:var(--sg-card)" }
                                {icons::icon("plus")}
                            span { class: "grow",
                                div { "添加图片" }
                                div { class: "sub", "最多 6 张，从相册选择" }
                            }
                            span { class: "chev", {icons::icon("chevron")} }
                        }
                    } else {
                        div { class: "img-strip",
                            for (i, p) in image_list.clone().into_iter().enumerate() {
                                div { class: "thumb",
                                    {
                                        let src = pronto_core::image::data_url_cached(&p, 480 * 1024).ok();
                                        match src {
                                            Some(url) => rsx! { img { src: "{url}", alt: "记忆图片" } },
                                            None => rsx! { div { style: "width:100%;height:100%;background:var(--sg-card)" } },
                                        }
                                    }
                                    button {
                                        class: "thumb-del",
                                        aria_label: "移除图片",
                                        onclick: {
                                            let mut images = images;
                                            let path = p.clone();
                                            move |_| {
                                                let mut list = images.write();
                                                list.retain(|x| x != &path);
                                            }
                                        },
                                        {icons::icon("close")}
                                    }
                                }
                            }
                            if image_list.len() < MAX_IMAGES {
                                button {
                                    class: "add-tile",
                                    onclick: move |_| crate::images::request_image_pick("editor"),
                                    span { class: "plus", {icons::icon("plus")} }
                                    span { "添加" }
                                }
                            }
                        }
                    }
                }

                // 更多选项行（52dp，副文 = 分类 · 分组 · 状态摘要）
                div { class: "sheet-card", style: "padding:0;margin-top:16px",
                    button {
                        class: "more-row",
                        onclick: move |_| options_open.set(true),
                        span { class: "grow",
                            div { "更多选项" }
                            div { class: "sub", "{cat_label} · {group_name}" }
                        }
                        span { class: "chev", {icons::icon("chevron")} }
                    }
                }
                div { style: "height:24px" }
            }
            if *confirm_close.read() {
                div { class: "menu-scrim", onclick: move |_| confirm_close.set(false) }
                div { class: "confirm-dialog",
                    h3 { "放弃这次修改？" }
                    p { "还有未保存的内容，关闭后本次修改会丢失。" }
                    div { class: "confirm-actions",
                        button { class: "btn secondary", onclick: move |_| confirm_close.set(false), "继续编辑" }
                        button {
                            class: "btn danger",
                            onclick: move |_| {
                                confirm_close.set(false);
                                on_close.call(());
                            },
                            "放弃"
                        }
                    }
                }
            }
        }
    }
}
