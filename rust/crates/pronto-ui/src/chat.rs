//! 记忆助手聊天页（对齐 Kotlin MemoryChatScreen + 检索范围 + 历史会话）。
//!
//! - 空态建议 / 消息列表 / 快捷胶囊 / 输入条（Enter 发送）
//! - 检索范围弹层：全部 / 分组 / 指定记忆
//! - 历史会话：本地 chat_history.json 列表、继续对话、删除
//! - mock 回复：按 Scope 过滤后的本地检索（真 LLM 后续接入）

use crate::icons;
use dioxus::prelude::*;
use pronto_core::timefmt::now_ms;

use crate::store::{ChatMessage, ChatSession, MemoryScope, ScopeMode, Store};

const SUGGESTIONS: &[&str] = &[
    "我记过哪些重要的账号信息？",
    "你能帮我做哪些事？",
    "长期没处理的事项有哪些？",
    "帮我整理最近的快递和取餐信息",
    "我最近记了哪些日程和待办？",
    "总结一下我上周记下的灵感",
    "哪些卡证和票券快到期了？",
    "帮我把最近的预约按时间排个序",
];

#[derive(Clone, PartialEq)]
struct Msg {
    role: String,
    content: String,
    at: i64,
    images: Vec<String>,
}

/// 把助手回复落到消息列表并收尾（异步/同步两条路径共用）。
fn deliver_reply(
    messages: &mut Signal<Vec<Msg>>,
    loading: &mut Signal<bool>,
    persist: &mut impl FnMut(),
    reply: String,
) {
    messages.write().push(Msg {
        role: "assistant".into(),
        content: reply,
        at: now_ms(),
        images: Vec::new(),
    });
    loading.set(false);
    persist();
}

#[derive(Clone, PartialEq)]
enum ChatOverlay {
    None,
    Scope,
}

#[component]
pub fn ChatPage(
    store: Store,
    on_back: EventHandler<()>,
    on_new_memory: EventHandler<()>,
    on_open_history: EventHandler<()>,
    /// 从历史对话页「继续此对话」进来时带入的会话 id。
    #[props(default)]
    initial_session: Option<i64>,
) -> Element {
    let mut messages = use_signal(|| {
        initial_session
            .and_then(|id| store.get_chat(id))
            .map(|c| {
                c.messages
                    .into_iter()
                    .map(|m| Msg {
                        role: m.role,
                        content: m.content,
                        at: m.at,
                        images: m.images,
                    })
                    .collect::<Vec<Msg>>()
            })
            .unwrap_or_default()
    });
    let mut input = use_signal(String::new);
    let mut loading = use_signal(|| false);
    let mut seed = use_signal(|| 0u32);
    let mut overlay = use_signal(|| ChatOverlay::None);
    let mut scope = use_signal(|| MemoryScope::default());
    let resumed = initial_session.and_then(|id| store.get_chat(id));
    let mut session_id = use_signal(|| resumed.as_ref().map(|c| c.id).unwrap_or(0));
    let mut session_title = use_signal(|| {
        resumed
            .as_ref()
            .map(|c| c.title.clone())
            .unwrap_or_default()
    });
    let mut toast = use_signal(|| String::new());
    let mut draft_images = use_signal(|| Vec::<String>::new());
    // 重新生成：复用同一条用户消息，不再重复 push。
    let mut regen_once = use_signal(|| false);
    // 会话世代：new_chat 时自增；在途回复回来发现世代已变就丢弃（避免幽灵会话）。
    let mut chat_gen = use_signal(|| 0u32);
    // 相册回写：轮询 picked_images.txt（只在聊天页存活期间跑）。
    use_future(move || async move {
        loop {
            tokio::time::sleep(std::time::Duration::from_millis(400)).await;
            let picked = crate::images::take_picked_images();
            if picked.is_empty() {
                continue;
            }
            {
                let mut d = draft_images.write();
                for p in picked {
                    if !d.contains(&p) {
                        d.push(p);
                    }
                }
            }
            let count = draft_images.read().len();
            toast.set(format!("草稿图片 {} 张", count));
        }
    });
    let draft_count = draft_images.read().len();
    let memory_count = store.list().len();
    let scope_label = {
        let s = scope.read().clone();
        let name = if s.mode == ScopeMode::Group {
            store.group_name(s.group_id)
        } else {
            None
        };
        s.label(name.as_deref())
    };
    let list = messages.read().clone();
    let busy = *loading.read();
    let ai_enabled = crate::prefs::get().ai_enabled;
    let can_send = ai_enabled && !busy && (!input.read().trim().is_empty() || draft_count > 0);
    // 宿主/桌面端没有网络实现，恒走 mock；顶栏要如实显示「mock」。
    let llm_ready = ai_enabled
        && cfg!(target_os = "android")
        && pronto_core::llm::load_config().is_usable();
    let title_display = if session_title.read().is_empty() {
        "记忆助手".to_string()
    } else {
        session_title.read().clone()
    };

    let persist = {
        let store = store.clone();
        let mut messages = messages;
        let mut session_id = session_id;
        let mut session_title = session_title;
        move || {
            let msgs: Vec<ChatMessage> = messages
                .read()
                .iter()
                .map(|m| ChatMessage {
                    role: m.role.clone(),
                    content: m.content.clone(),
                    at: m.at,
                    images: m.images.clone(),
                })
                .collect();
            if msgs.is_empty() {
                return;
            }
            let title = if session_title.read().is_empty() {
                msgs[0].content.chars().take(24).collect::<String>()
            } else {
                session_title.read().clone()
            };
            let id = store.save_chat(ChatSession {
                id: *session_id.read(),
                title,
                updated_at: now_ms(),
                messages: msgs,
            });
            session_id.set(id);
            if session_title.read().is_empty() {
                if let Some(first) = messages.read().first() {
                    session_title.set(first.content.chars().take(24).collect());
                }
            }
        }
    };

    let mut reply_with = {
        let store = store.clone();
        let mut messages = messages;
        let mut loading = loading;
        let mut scope = scope;
        let mut session_title = session_title;
        let mut input = input;
        let mut draft_images = draft_images;
        let mut persist = persist.clone();
        let mut regen_once = regen_once;
        let mut chat_gen = chat_gen;
        let mut toast = toast;
        move |text: String| {
            if *loading.read() {
                return;
            }
            let push_user = {
                let mut r = regen_once.write();
                let v = !*r;
                *r = false;
                v
            };
            let imgs: Vec<String> = if push_user {
                let mut d = draft_images.write();
                std::mem::take(&mut *d)
            } else {
                Vec::new()
            };
            if text.trim().is_empty() && imgs.is_empty() {
                return;
            }
            let gen_at_start = *chat_gen.peek();
            if !crate::prefs::get().ai_enabled {
                deliver_reply(
                    &mut messages,
                    &mut loading,
                    &mut persist,
                    "AI 已关闭。可在「设置 → AI 功能」重新启用。".into(),
                );
                return;
            }
            let now = now_ms();
            if messages.read().is_empty() && session_title.read().is_empty() {
                let t = if text.trim().is_empty() {
                    "图片".to_string()
                } else {
                    text.chars().take(24).collect()
                };
                session_title.set(t);
            }
            if push_user {
                messages.write().push(Msg {
                    role: "user".into(),
                    content: text.clone(),
                    at: now,
                    images: imgs.clone(),
                });
                input.set(String::new());
                if !imgs.is_empty() {
                    toast.set("图片已留在消息里，但当前模型只支持文字，不会发给 AI".into());
                }
            }
            loading.set(true);

            let sc = scope.read().clone();
            let reply = {
                let cfg = pronto_core::llm::load_config();
                let mut wire: Vec<pronto_core::llm::ChatMsg> = messages
                    .read()
                    .iter()
                    .map(|m| pronto_core::llm::ChatMsg {
                        role: m.role.clone(),
                        content: m.content.clone(),
                    })
                    .collect();
                if wire.iter().all(|m| m.role != "system") {
                    let prefs = crate::prefs::get();
                    let context_limit = if prefs.ai_save_mode { 4 } else { 12 };
                    let ctx: Vec<String> = sc
                        .filter(&store.list())
                        .iter()
                        .take(context_limit)
                        .map(|m| {
                            format!(
                                "- {}: {}",
                                m.id,
                                if m.title.is_empty() {
                                    m.content.chars().take(40).collect()
                                } else {
                                    m.title.clone()
                                }
                            )
                        })
                        .collect();
                    let mode = if prefs.agent_mode {
                        "你是拾光 Agent 记忆助手。主动利用给定记忆上下文规划回答；不要编造未提供的记忆。"
                    } else {
                        "你是拾光记忆助手。"
                    };
                    wire.insert(
                        0,
                        pronto_core::llm::ChatMsg {
                            role: "system".into(),
                            content: format!(
                                "{mode}用户记忆摘要：\n{}\n请用简体中文简洁回答。",
                                ctx.join("\n")
                            ),
                        },
                    );
                }
                let fallback = mock_reply(&text, &store, &sc);
                let retry = crate::prefs::get().ai_retry;
                // P3-2：网络调用挪到 tokio 的 blocking 线程池，UI 线程不再被 ureq 阻塞。
                // dioxus-desktop 的 `tokio_runtime` 默认开着，所以正常路径一定能拿到 Handle；
                // 拿不到时（宿主/无 runtime 环境）退回同步调用，行为与改造前一致。
                match tokio::runtime::Handle::try_current() {
                    Ok(handle) => {
                        let mut messages = messages;
                        let mut loading = loading;
                        let mut persist = persist.clone();
                        dioxus::prelude::spawn(async move {
                            let result = match handle
                                .spawn_blocking(move || {
                                    let first = pronto_core::llm::chat_completion(&cfg, &wire);
                                    if retry && first.is_err() {
                                        std::thread::sleep(std::time::Duration::from_millis(250));
                                        pronto_core::llm::chat_completion(&cfg, &wire)
                                    } else {
                                        first
                                    }
                                })
                                .await
                            {
                                Ok(inner) => inner,
                                Err(e) => Err(format!("后台任务异常：{e}")),
                            };
                            if *chat_gen.peek() != gen_at_start {
                                // 会话已切走/新建：丢弃这条迟到的回复，避免污染新会话。
                                loading.set(false);
                                return;
                            }
                            let reply = pronto_core::llm::choose_reply(result, fallback);
                            deliver_reply(&mut messages, &mut loading, &mut persist, reply);
                        });
                        return;
                    }
                    Err(_) => {
                        let first = pronto_core::llm::chat_completion(&cfg, &wire);
                        let result = if retry && first.is_err() {
                            std::thread::sleep(std::time::Duration::from_millis(250));
                            pronto_core::llm::chat_completion(&cfg, &wire)
                        } else {
                            first
                        };
                        pronto_core::llm::choose_reply(result, fallback)
                    }
                }
            };
            if *chat_gen.peek() != gen_at_start {
                loading.set(false);
                return;
            }
            deliver_reply(&mut messages, &mut loading, &mut persist, reply);
        }
    };

    let mut send = {
        let mut input = input;
        let mut reply_with = reply_with.clone();
        move |_| {
            let text = input.read().trim().to_string();
            reply_with(text);
        }
    };

    let mut new_chat = {
        let mut messages = messages;
        let mut input = input;
        let mut session_id = session_id;
        let mut session_title = session_title;
        let mut overlay = overlay;
        let mut loading = loading;
        let mut chat_gen = chat_gen;
        move |_| {
            let next = {
                let v = chat_gen.peek();
                *v + 1
            };
            chat_gen.set(next);
            // 在途回复按世代作废；立刻解除“正在思考”，否则新会话一直转圈。
            loading.set(false);
            messages.write().clear();
            input.set(String::new());
            session_id.set(0);
            session_title.set(String::new());
            overlay.set(ChatOverlay::None);
        }
    };

    let suggestions: Vec<&'static str> = {
        let start = (*seed.read() as usize).wrapping_mul(3) % SUGGESTIONS.len().max(1);
        (0..3)
            .map(|i| SUGGESTIONS[(start + i) % SUGGESTIONS.len()])
            .collect()
    };

    rsx! {
        div { class: "app chat-app",
            header { class: "topbar chat-topbar",
                button {
                    class: "round-btn",
                    aria_label: "返回",
                    onclick: move |_| on_back.call(()),
                    {icons::icon("back")}
                }
                div { class: "chat-title",
                    h1 { "{title_display}" }
                    p {
                        if memory_count > 0 {
                            "已接入 {memory_count} 条记忆 · {scope_label}"
                        } else {
                            "还没有记忆，先去记一条"
                        }
                    }
                }
                div { class: "actions",
                    button {
                        class: "round-btn",
                        aria_label: "新对话",
                        onclick: new_chat,
                        {icons::icon("plus")}
                    }
                    button {
                        class: "round-btn",
                        aria_label: "历史对话",
                        onclick: move |_| on_open_history.call(()),
                        {icons::icon("clock")}
                    }
                    button {
                        class: "round-btn",
                        aria_label: "新建记忆",
                        onclick: move |_| on_new_memory.call(()),
                        {icons::icon("edit")}
                    }
                }
            }

            main { class: "chat-body",
                if list.is_empty() {
                    div { class: "chat-welcome",
                        h2 { "Hi，我是你的记忆助手" }
                        p { "问问我关于你记忆的任何事" }
                        div { class: "form-card",
                            div { class: "form-block",
                                div { class: "form-title", "你可以这样问" }
                                for (i, s) in suggestions.clone().into_iter().enumerate() {
                                    if i > 0 {
                                        div { class: "form-div" }
                                    }
                                    SuggestionButton {
                                        text: s.to_string(),
                                        on_send: reply_with.clone(),
                                    }
                                }
                            }
                            div { class: "form-div" }
                            button {
                                class: "form-refresh",
                                onclick: move |_| {
                                    let v = seed.read().wrapping_add(1);
                                    seed.set(v);
                                },
                                {icons::icon("refresh")}
                                span { "换一换" }
                            }
                        }
                    }
                } else {
                    div { class: "chat-list",
                        for m in list.clone() {
                            if m.role == "user" {
                                div { class: "msg-user-row",
                                    div { class: "msg-user-col",
                                        if !m.images.is_empty() {
                                            div { class: "chat-imgs",
                                                for p in m.images.clone() {
                                                    if let Ok(src) = pronto_core::image::data_url_cached(&p, 240 * 1024) {
                                                        img { class: "chat-img", src: "{src}", alt: "消息图片" }
                                                    }
                                                }
                                            }
                                        }
                                        if !m.content.is_empty() {
                                            div { class: "msg-user", "{m.content}" }
                                        }
                                    }
                                }
                            } else {
                                div { class: "msg-assistant",
                                    MarkdownLite { content: m.content.clone() }
                                    div { class: "msg-actions",
                                        button {
                                            class: "msg-action",
                                            onclick: {
                                                let text = m.content.clone();
                                                let mut toast = toast;
                                                move |_| {
                                                    toast.set(format!(
                                                        "已复制 {} 字",
                                                        text.chars().count()
                                                    ));
                                                    copy_via_dom(&text);
                                                }
                                            },
                                            {icons::icon("copy")}
                                            span { "复制" }
                                        }
                                        button {
                                            class: "msg-action",
                                            onclick: {
                                                let mut messages = messages;
                                                let mut reply_with = reply_with.clone();
                                                let mut regen_once = regen_once;
                                                move |_| {
                                                    let mut ms = messages.write();
                                                    while let Some(last) = ms.last() {
                                                        if last.role == "assistant" {
                                                            ms.pop();
                                                        } else {
                                                            break;
                                                        }
                                                    }
                                                    let prompt = ms
                                                        .iter()
                                                        .rev()
                                                        .find(|m| m.role == "user")
                                                        .map(|m| m.content.clone());
                                                    drop(ms);
                                                    if let Some(p) = prompt {
                                                        regen_once.set(true);
                                                        reply_with(p);
                                                    }
                                                }
                                            },
                                            {icons::icon("refresh")}
                                            span { "重新生成" }
                                        }
                                        span { class: "msg-time", "{format_clock(m.at)}" }
                                    }
                                }
                            }
                        }
                        if busy {
                            div { class: "msg-typing",
                                span { class: "dots", "···" }
                                span { "正在思考" }
                            }
                        }
                    }
                }
            }

            if !toast.read().is_empty() {
                div {
                    class: "chat-toast",
                    onclick: move |_| toast.set(String::new()),
                    "{toast}"
                }
            }

            div { class: "quick-row",
                button {
                    class: "quick-chip",
                    onclick: move |_| overlay.set(ChatOverlay::Scope),
                    {icons::icon("settings")}
                    span { "检索范围 · {scope_label}" }
                    span { class: "chev", {icons::icon("chevron")} }
                }
                button {
                    class: "quick-chip",
                    if !ai_enabled { "AI 已关闭" } else if llm_ready { "模型 · LLM" } else { "模型 · mock" }
                }
                button {
                    class: "quick-chip",
                    onclick: {
                        let mut reply_with = reply_with.clone();
                        move |_| reply_with("帮我做一次记忆洞察：总结我最近记忆里的要点".into())
                    },
                    {icons::icon("sparkle")}
                    span { "记忆洞察" }
                }
                button {
                    class: "quick-chip",
                    onclick: {
                        let mut reply_with = reply_with.clone();
                        move |_| reply_with("快速列出我所有设置了提醒的事项".into())
                    },
                    {icons::icon("bell")}
                    span { "提醒速览" }
                }
                button {
                    class: "quick-chip",
                    onclick: {
                        let mut reply_with = reply_with.clone();
                        move |_| reply_with("帮我回顾一下今天记过的内容".into())
                    },
                    {icons::icon("clock")}
                    span { "今日回顾" }
                }
            }

            div { class: "chat-input-bar",
                button {
                    class: "cam-btn",
                    aria_label: "添加图片",
                    disabled: busy,
                    onclick: move |_| crate::images::request_image_pick("chat"),
                    {icons::icon("camera")}
                }
                if draft_count > 0 {
                    span { class: "badge", "图 {draft_count}" }
                }
                textarea {
                    class: "chat-input",
                    placeholder: "输入消息…",
                    rows: "1",
                    value: "{input}",
                    disabled: busy,
                    oninput: move |e| input.set(e.value()),
                    onkeydown: move |e| {
                        if e.key() == Key::Enter && !e.modifiers().shift() {
                            e.stop_propagation();
                            let text = input.read().trim().to_string();
                            reply_with(text);
                        }
                    },
                }
                button {
                    class: if can_send { "send-btn" } else { "send-btn disabled" },
                    aria_label: "发送",
                    disabled: !can_send,
                    onclick: send,
                    {icons::icon("send")}
                }
            }

            if *overlay.read() == ChatOverlay::Scope {
                ScopeSheet {
                    store: store.clone(),
                    current: scope.read().clone(),
                    on_close: move |_| overlay.set(ChatOverlay::None),
                    on_apply: move |s| {
                        scope.set(s);
                        overlay.set(ChatOverlay::None);
                    },
                }
            }

        }
    }
}

#[component]
fn SuggestionButton(text: String, on_send: EventHandler<String>) -> Element {
    rsx! {
        button {
            class: "form-row",
            onclick: move |_| on_send.call(text.clone()),
            span { class: "form-row-icon", {icons::icon("sparkle")} }
            span { class: "txt", "{text}" }
            {icons::icon("chevron")}
        }
    }
}

#[component]
fn MemoryPickRow(id: i64, label: String, selected: bool, on_toggle: EventHandler<()>) -> Element {
    let _ = id;
    rsx! {
        button {
            class: if selected { "scope-row on" } else { "scope-row" },
            onclick: move |_| on_toggle.call(()),
            span { class: "radio", i {} }
            span { class: "col",
                span { class: "t", "{label}" }
            }
        }
    }
}

/// 分组内记忆数（弹层里显示用）。
fn count_in(group: &pronto_core::model::Group, all: &[pronto_core::model::Memory]) -> usize {
    all.iter()
        .filter(|m| m.group_id == group.id && m.deleted_at.is_none())
        .count()
}

/// 检索范围底部弹层。
#[component]
fn ScopeSheet(
    store: Store,
    current: MemoryScope,
    on_close: EventHandler<()>,
    on_apply: EventHandler<MemoryScope>,
) -> Element {
    let mut mode = use_signal(|| current.mode);
    let mut group_id = use_signal(|| current.group_id);
    let selected = use_signal(|| current.memory_ids.clone());
    let groups = store.list_groups();
    let all = store.list();

    let mode_v = *mode.read();
    let gid = *group_id.read();
    let sel = selected.read().clone();
    let can_apply = match mode_v {
        ScopeMode::All => true,
        ScopeMode::Group => groups.iter().any(|g| g.id == gid),
        ScopeMode::Specific => !sel.is_empty(),
    };
    let summary = match mode_v {
        ScopeMode::All => format!("全部 {} 条记忆 + 历史对话", all.len()),
        ScopeMode::Group => {
            let name = store.group_name(gid);
            match name {
                Some(n) => {
                    let c = all.iter().filter(|m| m.group_id == gid).count();
                    format!("{n} · {c} 条记忆")
                }
                None => "尚未选择分组".into(),
            }
        }
        ScopeMode::Specific => format!("已选 {} 条记忆", sel.len()),
    };

    rsx! {
        div { class: "sheet-scrim", onclick: move |_| on_close.call(()) }
        div { class: "bottom-sheet",
            div { class: "sheet-head",
                div { class: "chat-title",
                    h2 { "检索范围" }
                    p { "决定助手这次能看到哪些记忆" }
                }
                button {
                    class: "round-btn",
                    aria_label: "关闭",
                    onclick: move |_| on_close.call(()),
                    {icons::icon("close")}
                }
                button {
                    class: if can_apply { "save-btn" } else { "save-btn disabled" },
                    aria_label: "应用这个范围",
                    disabled: !can_apply,
                    onclick: move |_| {
                        let s = MemoryScope {
                            mode: *mode.read(),
                            group_id: *group_id.read(),
                            memory_ids: selected.read().clone(),
                        };
                        on_apply.call(s);
                    },
                    {icons::icon("check")}
                }
            }
            div { class: "sheet-body",
                div { class: "form-card",
                    div { class: "form-block",
                        div { class: "form-title", "检索模式" }
                    div { class: "seg",
                        button {
                            class: if mode_v == ScopeMode::All { "seg-btn on" } else { "seg-btn" },
                            onclick: move |_| mode.set(ScopeMode::All),
                            "全部"
                        }
                        button {
                            class: if mode_v == ScopeMode::Group { "seg-btn on" } else { "seg-btn" },
                            onclick: move |_| mode.set(ScopeMode::Group),
                            "分组"
                        }
                        button {
                            class: if mode_v == ScopeMode::Specific { "seg-btn on" } else { "seg-btn" },
                            onclick: move |_| mode.set(ScopeMode::Specific),
                            "指定记忆"
                        }
                    }
                    }
                    div { class: "form-sep" }
                    div { class: "form-block",
                        div { class: "form-title", "说明" }
                        p { class: "detail-content",
                            match mode_v {
                                ScopeMode::All => "使用全部记忆，并把历史对话片段作为回忆线索；适合开放提问。",
                                ScopeMode::Group => "只在所选分组的记忆里检索，不包含历史对话；适合按主题聚焦。",
                                ScopeMode::Specific => "只使用你勾选的记忆，不包含历史对话；适合精确控制上下文。",
                            }
                        }
                    }
                }

                if mode_v == ScopeMode::Group {
                    div { class: "form-card",
                        div { class: "form-block",
                            div { class: "form-title", "选择分组" }
                            if groups.is_empty() {
                                p { class: "detail-content", "还没有分组。先到「分组」页创建一个，再回来选择。" }
                            }
                            for g in groups.clone() {
                                button {
                                    class: if gid == g.id { "scope-row on" } else { "scope-row" },
                                    onclick: move |_| group_id.set(g.id),
                                    span { class: "radio", i {} }
                                    span { class: "col",
                                        span { class: "t", "{g.name}" }
                                        span { class: "s", "{count_in(&g, &all)} 条记忆" }
                                    }
                                }
                            }
                        }
                    }
                }

                if mode_v == ScopeMode::Specific {
                    div { class: "form-card",
                        div { class: "form-block",
                        div { class: "form-title", "选择记忆" }
                        if all.len() > 60 {
                            p { class: "detail-content", "超过 60 条，建议改用分组或全部。" }
                        }
                        for m in all.iter().take(60) {
                            MemoryPickRow {
                                key: "{m.id}",
                                id: m.id,
                                label: if m.title.is_empty() {
                                    format!("#{}", m.id)
                                } else {
                                    m.title.clone()
                                },
                                selected: sel.contains(&m.id),
                                on_toggle: {
                                    let mut selected = selected;
                                    let id = m.id;
                                    move |_| {
                                        let mut s = selected.write();
                                        if s.contains(&id) {
                                            s.retain(|x| *x != id);
                                        } else {
                                            s.push(id);
                                        }
                                    }
                                },
                            }
                        }
                        }
                    }
                }

                div { class: "form-card",
                    div { class: "form-block",
                        div { class: "form-title", "将检索什么" }
                        p { class: "detail-content", "{summary}" }
                    }
                }
            }
        }
    }
}

/// 极简 markdown。
#[component]
fn MarkdownLite(content: String) -> Element {
    let blocks = parse_md(&content);
    rsx! {
        div { class: "md-body",
            for b in blocks {
                match b {
                    Md::Para(t) => rsx! { p { class: "md-para", "{t}" } },
                    Md::Bullet(marker, t) => rsx! {
                        div { class: "md-bullet",
                            span { class: "md-marker", "{marker}" }
                            span { "{t}" }
                        }
                    },
                    Md::Code(t) => rsx! { pre { class: "md-code", "{t}" } },
                }
            }
        }
    }
}

enum Md {
    Para(String),
    Bullet(String, String),
    Code(String),
}

fn parse_md(raw: &str) -> Vec<Md> {
    let mut out = Vec::new();
    let mut para = String::new();
    let mut code = String::new();
    let mut in_code = false;

    let flush = |para: &mut String, out: &mut Vec<Md>| {
        let t = para.trim().to_string();
        para.clear();
        if !t.is_empty() {
            out.push(Md::Para(t));
        }
    };

    for line in raw.lines() {
        let t = line.trim_end();
        if t.trim_start().starts_with("```") {
            if in_code {
                out.push(Md::Code(code.trim_end().to_string()));
                code.clear();
                in_code = false;
            } else {
                flush(&mut para, &mut out);
                in_code = true;
            }
            continue;
        }
        if in_code {
            code.push_str(t);
            code.push('\n');
            continue;
        }
        if t.trim().is_empty() {
            flush(&mut para, &mut out);
            continue;
        }
        let s = t.trim_start();
        if let Some(rest) = s
            .strip_prefix("- ")
            .or_else(|| s.strip_prefix("* "))
            .or_else(|| s.strip_prefix("• "))
        {
            flush(&mut para, &mut out);
            out.push(Md::Bullet("-".into(), rest.to_string()));
            continue;
        }
        if let Some(num) = parse_numbered(s) {
            flush(&mut para, &mut out);
            out.push(Md::Bullet(num.0, num.1));
            continue;
        }
        if s.starts_with('#') {
            flush(&mut para, &mut out);
            para.push_str(s.trim_start_matches('#').trim());
            flush(&mut para, &mut out);
            continue;
        }
        if !para.is_empty() {
            para.push(' ');
        }
        para.push_str(s);
    }
    if in_code && !code.is_empty() {
        out.push(Md::Code(code.trim_end().to_string()));
    }
    flush(&mut para, &mut out);
    out
}

fn parse_numbered(s: &str) -> Option<(String, String)> {
    let bytes = s.as_bytes();
    let mut i = 0;
    let mut n = 0u32;
    let mut digits = 0;
    while i < bytes.len() && bytes[i].is_ascii_digit() && digits < 2 {
        n = n * 10 + (bytes[i] - b'0') as u32;
        i += 1;
        digits += 1;
    }
    if digits == 0 || i >= bytes.len() || (bytes[i] != b'.' && bytes[i] != b')') {
        return None;
    }
    i += 1;
    if i >= bytes.len() || bytes[i] != b' ' {
        return None;
    }
    Some((format!("{n}."), s[i + 1..].to_string()))
}

fn format_clock(ts: i64) -> String {
    let secs = ts.div_euclid(1000) + 8 * 3600;
    let rem = secs.rem_euclid(86_400);
    format!("{:02}:{:02}", rem / 3600, (rem % 3600) / 60)
}

fn copy_via_dom(text: &str) {
    #[cfg(target_os = "android")]
    log::info!("copy_via_dom len={}", text.len());
    #[cfg(not(target_os = "android"))]
    let _ = text;
}

fn mock_reply(query: &str, store: &Store, scope: &MemoryScope) -> String {
    let q = query.to_lowercase();
    let all = store.list();
    let candidates: Vec<_> = scope.filter(&all).into_iter().cloned().collect();

    if q.contains("你能") || q.contains("做什么") || q.contains("做哪些") {
        return format!(
            "我可以：\n- 按关键词检索你的记忆\n- 列出快递 / 取餐 / 待办 / 提醒\n- 帮你总结最近记录\n\n当前范围 **{}** 条（{}）。\n\n本地 mock；真 LLM 后续接入。",
            candidates.len(),
            scope.label(store.group_name(scope.group_id).as_deref())
        );
    }

    if q.contains("提醒") {
        let hits: Vec<_> = candidates.iter().filter(|m| m.has_reminder()).collect();
        if hits.is_empty() {
            return "目前没有设置提醒的记忆。\n\n可以在详情页或编辑器里为记忆添加提醒时间。".into();
        }
        let mut s = format!("找到 **{}** 条带提醒的记忆：\n", hits.len());
        for m in hits.iter().take(8) {
            s.push_str(&format!("- {}\n", title_of(m)));
        }
        return s;
    }

    if q.contains("回顾") || q.contains("今天") || q.contains("总结") || q.contains("灵感")
    {
        let today: Vec<_> = candidates
            .iter()
            .filter(|m| (now_ms() - m.updated_at).abs() < 24 * 3600_000)
            .collect();
        if today.is_empty() {
            return format!(
                "今天没有新记录。当前范围 **{}** 条记忆，可去「记忆」页浏览或点 + 新建。",
                candidates.len()
            );
        }
        let mut s = format!("今天更新了 **{}** 条：\n", today.len());
        for m in today.iter().take(6) {
            s.push_str(&format!("- {}\n", title_of(m)));
        }
        return s;
    }

    let hits: Vec<_> = candidates
        .iter()
        .filter(|m| {
            let hay = format!("{} {} {}", m.title, m.content, m.tags.join(" ")).to_lowercase();
            query
                .split_whitespace()
                .filter(|w| w.chars().count() >= 2)
                .any(|w| hay.contains(&w.to_lowercase()))
        })
        .collect();

    if hits.is_empty() {
        return format!(
            "没有在 {} 条记忆里搜到「{query}」。\n\n可以换个关键词、调整检索范围，或先记一条再问我。",
            candidates.len()
        );
    }

    let mut s = format!("在范围内找到 **{}** 条相关：\n\n", hits.len());
    for m in hits.iter().take(8) {
        s.push_str(&format!("- {}\n", title_of(m)));
    }
    s.push_str("\n---\n*本地检索 mock；接入 LLM 后可生成完整总结。*");
    s
}

fn title_of(m: &pronto_core::model::Memory) -> String {
    if !m.title.is_empty() {
        m.title.clone()
    } else {
        let c: String = m.content.chars().take(30).collect();
        if c.is_empty() {
            format!("#{}", m.id)
        } else {
            c
        }
    }
}
