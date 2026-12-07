//! 主页（记忆列表）——按 Kotlin `MemoryHomeScreen` 的版式复刻。
//!
//! 版式依据（`app/src/main/java/com/mt/pronto/ui/memory/MemoryHomeScreen.kt`，行号见
//! `docs/rust/UI-PARITY.md`）：
//! - 顶栏：`SgPageHeader(title="记忆")` + 三枚 40dp 圆钮（搜索 / 列表⇄瀑布流 / 更多），
//!   标题 `TitleXLarge` 23/30 Bold，动作间距 8dp（`SgSpacing.headerActionGap`）。
//! - 筛选：`SectionChips` —— 等宽胶囊、行内边距 20/4、间距 10、高 42、文字 `Body` 14/22。
//! - 卡片：`MemoryCard` —— 圆角 24（CSS 20px）+ 1dp hairline、内边距 16（瀑布流 12）；
//!   首行是分类圆点 8dp + 分类名 `Label` 12/16 +「实时」胶囊 + 右侧时间 `M月d日 HH:mm`；
//!   正文 `BodyLarge` 15/23、最多 6 行（瀑布流 8 行）；图片最多 3 张、比例 1.4、圆角 10。
//! - 底栏：`MemoryBottomBar` —— 中间是一条 24dp 圆角的玻璃胶囊（只放「记忆 / 分组 /
//!   提醒」三个标签），「问拾光」✦ 与「+」独立成两侧 52dp 圆形玻璃钮；
//!   三页之间支持左右滑动切换（见 `swipe` 模块），点标签仍然可用。
//!
//! Kotlin 版没有独立 FAB：新建入口就是底栏最右侧那颗 NavIconButton(Add)。

use dioxus::prelude::*;
use pronto_core::categories::{SECTIONS, color_of, label_of, matches_section};
use pronto_core::model::Memory;
use pronto_core::timefmt::{format_month_day, format_month_day_time};

use crate::dock::{BottomDock, Tab};
use crate::icons;
use crate::store::Store;

/// 卡片缩略图上限：Kotlin `rememberThumbnail(maxSize = 480)` 的内联等价（再压一点控制样式体积）。
const THUMB_BYTES: usize = 360 * 1024;
/// 卡片最多展示几张图（Kotlin `images.take(3)`）。
const THUMB_MAX: usize = 3;

/// 主包「拾光」停用（stopped）时，跨应用 ContentProvider 调用会直接返回 null 而不是拉起进程。
/// 这时主页给一条提示，否则用户只会看到样例数据、不知道为什么没同步。
///
/// 不缓存：注入已改到后台线程，首帧可能读不到最新 `inject_status.txt`，
/// 每次渲染读一次小文件，等 `data_rev` 因注入完成而自增时自然刷新。
fn sync_warning() -> Option<&'static str> {
    let path = pronto_core::paths::file("inject_status.txt");
    let text = std::fs::read_to_string(path).ok()?;
    if text.contains("query=null") || text.contains("query /export attempt=7 -> null") {
        Some("正式版「拾光」当前处于停用状态，数据没有同步过来。请先打开一次「拾光」主程序，再回到这里。")
    } else {
        None
    }
}

/// 主页。`on_open` 点卡进详情；`on_new` 点 +；底栏跳转由 `on_tab` 回调。
#[component]
pub fn HomePage(
    store: Store,
    rev: u32,
    on_open: EventHandler<Memory>,
    on_new: EventHandler<()>,
    on_tab: EventHandler<Tab>,
    on_privacy: EventHandler<()>,
) -> Element {
    let mut section = use_signal(|| String::new());
    let mut search_mode = use_signal(|| false);
    let mut keyword = use_signal(String::new);
    let mut menu_open = use_signal(|| false);
    let menu_exiting = use_signal(|| false);
    let mut delete_target = use_signal(|| None::<Memory>);
    // 正在播「删除收起」的卡片 id：Kotlin 先收起 240ms 再真删，
    // 收起期间卡片仍在列表里（数据未删），避免列表先闪一帧空位。
    let collapsing = use_signal(|| None::<i64>);
    // 下拉手势：JS 监听写收件箱，这里每 120ms 消费一次（同深链/返回键的轮询模式）。
    let mut pull_gen = use_signal(crate::gesture::generation);
    use_future(move || async move {
        loop {
            tokio::time::sleep(std::time::Duration::from_millis(120)).await;
            let now = crate::gesture::generation();
            if now != *pull_gen.peek() {
                pull_gen.set(now);
                if crate::gesture::take() {
                    on_privacy.call(());
                }
            }
        }
    });
    let _ = rev;
    // 布局切换是本地状态：点顶栏按钮后立刻重绘（prefs 落盘仍由 prefs::set 负责，
    // 其它页面看得到；根部的 prefs 世代轮询会让离开再回来时保持一致）。
    let mut layout_tick = use_signal(|| 0u32);
    let _ = *layout_tick.read();
    let waterfall = crate::prefs::get().waterfall && !*search_mode.read();
    let bottom_tabs = crate::prefs::get().bottom_tabs();
    let quick_features = crate::prefs::get().quick_features();
    let deleting = delete_target.read().is_some();
    let delete_label = delete_target
        .read()
        .clone()
        .map(|t| {
            if t.title.trim().is_empty() {
                t.content
                    .lines()
                    .map(str::trim)
                    .find(|l| !l.is_empty())
                    .unwrap_or("这条记忆")
                    .to_string()
            } else {
                t.title
            }
        })
        .unwrap_or_default();
    let delete_id = delete_target
        .read()
        .as_ref()
        .map(|t| t.id)
        .unwrap_or(0);

    // 每帧直接读全局 Store，避免 use_memo 缓存到错误快照。
    let list = store.list();

    let selected = section.read().clone();
    let query = keyword.read().trim().to_string();
    let in_search = *search_mode.read();
    let collapsing_id = *collapsing.read();

    let visible: Vec<Memory> = if in_search && !query.is_empty() {
        store.search(&query)
    } else {
        list.iter()
            .filter(|m| matches_section(&m.category, &selected) && m.deleted_at.is_none())
            .cloned()
            .collect()
    };

    rsx! {
        div { class: "app memory-bg",
            header { class: "topbar",
                h1 { "记忆" }
                div { class: "actions",
                    button {
                        class: "round-btn",
                        aria_label: "搜索",
                        onclick: move |_| {
                            let next = !*search_mode.read();
                            search_mode.set(next);
                            if !next { keyword.set(String::new()); }
                        },
                        {icons::icon("search")}
                    }
                    button {
                        class: "round-btn",
                        aria_label: "切换列表与瀑布流",
                        onclick: move |_| {
                            let mut p = crate::prefs::get();
                            p.waterfall = !p.waterfall;
                            crate::prefs::set(p);
                            let next = *layout_tick.peek() + 1;
                            layout_tick.set(next);
                        },
                        // 图标表示「切到哪种布局」：当前瀑布流时给列表图标，反之给宫格。
                        {icons::icon(if waterfall { "viewagenda" } else { "gridview" })}
                    }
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

            if let Some(msg) = sync_warning() {
                div { class: "sync-warn",
                    {icons::icon("info")}
                    span { "{msg}" }
                }
            }

            // 搜索框 / 筛选 chip 行是列表首项，随列表一起滚走（Kotlin filterHeader）。
            if in_search {
                div { class: "search-wrap",
                    div { class: "search-field",
                        {icons::icon("search")}
                        input {
                            placeholder: "搜索记忆…",
                            value: "{keyword}",
                            oninput: move |e| keyword.set(e.value()),
                        }
                    }
                }
            } else {
                div { class: "filters",
                    for s in SECTIONS {
                        button {
                            class: "chip",
                            "data-selected": if s.id == selected { "true" } else { "false" },
                            onclick: move |_| section.set(s.id.to_string()),
                            span { "{s.label}" }
                        }
                    }
                }
            }

            if visible.is_empty() {
                div { class: "empty-state",
                    div { class: "empty-icon", {icons::icon("doc")} }
                    h2 {
                        if in_search && !query.is_empty() { "没有找到记忆" } else { "暂无记忆" }
                    }
                    p {
                        if in_search && !query.is_empty() {
                            "换个关键词试试"
                        } else {
                            "点击右下角按钮添加记忆"
                        }
                    }
                }
            } else {
                div { class: if waterfall { "list waterfall" } else { "list" },
                    for memory in visible {
                        MemoryCard {
                            key: "{memory.id}",
                            memory: memory.clone(),
                            compact: waterfall,
                            collapsing: collapsing_id == Some(memory.id),
                            on_open: on_open.clone(),
                            on_long_press: move |m: Memory| delete_target.set(Some(m)),
                        }
                    }
                }
            }

            // 更多菜单：上沿贴住顶栏动作钮（topbar 底部）、右侧与圆钮右缘对齐（Kotlin SgOverflowMenu：end 20、宽 200、圆角 30）
            if *menu_open.read() {
                div { class: "menu-scrim", onclick: move |_| crate::popup::close(menu_open, menu_exiting) }
                div {
                    class: if *menu_exiting.read() { "detail-menu closing" } else { "detail-menu" },
                    if quick_features.iter().any(|x| *x == "new") {
                        button {
                            class: "menu-row",
                            onclick: move |_| { crate::popup::close(menu_open, menu_exiting); on_new.call(()); },
                            {icons::icon("plus")}
                            span { "新建记忆" }
                        }
                    }
                    if quick_features.iter().any(|x| *x == "search") {
                        button {
                            class: "menu-row",
                            onclick: move |_| { crate::popup::close(menu_open, menu_exiting); search_mode.set(true); },
                            {icons::icon("search")}
                            span { "搜索记忆" }
                        }
                    }
                    if !quick_features.is_empty() {
                        div { class: "menu-sep" }
                    }
                    if quick_features.iter().any(|x| *x == "timeline") {
                        button {
                            class: "menu-row",
                            onclick: move |_| { crate::popup::close(menu_open, menu_exiting); on_tab.call(Tab::Timeline); },
                            {icons::icon("clock")}
                            span { "时间线" }
                        }
                    }
                    button {
                        class: "menu-row",
                        onclick: move |_| { crate::popup::close(menu_open, menu_exiting); on_tab.call(Tab::Trash); },
                        {icons::icon("trash")}
                        span { "回收站" }
                    }
                    button {
                        class: "menu-row",
                        onclick: move |_| { crate::popup::close(menu_open, menu_exiting); on_tab.call(Tab::Settings); },
                        {icons::icon("settings")}
                        span { "设置" }
                    }
                }
            }

            // 长按删除条占住底栏位置（Kotlin DeleteActionBar）；删除时隐藏真正底栏。
            if deleting {
                div { class: "delete-bar",
                    div { class: "delete-bar-main",
                        span { class: "delete-bar-title", "删除这条记忆" }
                        span { class: "delete-bar-label", "{delete_label}" }
                    }
                    button {
                        class: "delete-bar-cancel",
                        onclick: move |_| delete_target.set(None),
                        "取消"
                    }
                    button {
                        class: "delete-bar-confirm",
                        onclick: move |_| {
                            // 与 Kotlin MemoryHomeScreen 一致：先收起卡面，
                            // 240ms + 16ms 后才真正删除数据并让列表重排。
                            if delete_id == 0 { return; }
                            let deleting_store = store.clone();
                            let mut collapsing = collapsing;
                            delete_target.set(None);
                            collapsing.set(Some(delete_id));
                            dioxus::prelude::spawn(async move {
                                tokio::time::sleep(std::time::Duration::from_millis(
                                    pronto_motion::DELETE_COLLAPSE_MS as u64 + 16,
                                ))
                                .await;
                                deleting_store.soft_delete(delete_id);
                                collapsing.set(None);
                            });
                        },
                        "删除"
                    }
                }
            } else {
                BottomDock { active: Tab::Memory, on_tab: on_tab, on_new: on_new }
            }
        }
    }
}

/// 单张记忆卡：与 `MemoryHomeScreen.kt::MemoryCard`（:995-1170）的层级与数值一一对应。
#[component]
fn MemoryCard(
    memory: Memory,
    compact: bool,
    collapsing: bool,
    on_open: EventHandler<Memory>,
    on_long_press: EventHandler<Memory>,
) -> Element {
    // 列表模式 `M月d日 HH:mm`，瀑布流窄卡只显示 `M/d`。
    let stamp = if compact {
        format_month_day(memory.updated_at)
    } else {
        format_month_day_time(memory.updated_at)
    };
    let cat_label = label_of(&memory.category);
    let cat_color = color_of(&memory.category);
    let card_open = memory.clone();
    let card_long = memory.clone();
    // 正文优先，空则回落标题（Kotlin: `memory.content.ifBlank { memory.title }`）
    let body = if memory.content.trim().is_empty() {
        memory.title.clone()
    } else {
        memory.content.clone()
    };
    let all_images: Vec<String> = memory
        .images
        .iter()
        .filter(|p| !p.trim().is_empty())
        .cloned()
        .collect();
    // 瀑布流只放封面一张（多出来的用 +N 角标兜住），列表模式最多三张。
    let limit = if compact { 1 } else { THUMB_MAX };
    let extra = all_images.len().saturating_sub(limit);
    let images: Vec<String> = all_images.iter().take(limit).cloned().collect();
    let thumbs: Vec<String> = images
        .iter()
        .filter_map(|path| pronto_core::image::data_url_cached(path, THUMB_BYTES).ok())
        .collect();
    let has_reminder = memory.reminder_at > 0;

    rsx! {
        article {
            class: if collapsing {
                if compact { "card cover collapsing" } else { "card collapsing" }
            } else if compact {
                "card cover"
            } else {
                "card"
            },
            "data-id": "{memory.id}",
            role: "button",
            tabindex: "0",
            onclick: move |_| on_open.call(card_open.clone()),
            // Android WebView 长按走 contextmenu（与 timeline.rs 删除一致）
            oncontextmenu: move |e| {
                e.prevent_default();
                on_long_press.call(card_long.clone());
            },
            div { class: "card-head",
                span { class: "cat-dot", style: "background:{cat_color}" }
                span { class: "cat-label", "{cat_label}" }
                // 瀑布流：实时只用 5dp 圆点；列表模式用 surfaceVariant 胶囊
                if compact && memory.realtime {
                    span { class: "cat-dot", title: "实时", style: "background:var(--sg-on)" }
                }
                if !compact && memory.realtime {
                    span { class: "rt-pill", "实时" }
                }
                if memory.archived {
                    span { class: "arch", "已归档" }
                }
                span { class: "card-time", "{stamp}" }
                if has_reminder {
                    span { class: "bell", {icons::icon("bell")} }
                }
            }
            p { "{body}" }
            if !thumbs.is_empty() {
                div { class: "card-imgs",
                    for (i, src) in thumbs.into_iter().enumerate() {
                        img { key: "{i}", src: "{src}", alt: "记忆图片", loading: "lazy" }
                    }
                    if extra > 0 {
                        span { class: "card-more", "+{extra}" }
                    }
                }
            }
        }
    }
}

/// 样例数据。
pub fn sample_memories() -> Vec<Memory> {
    let now = pronto_core::timefmt::now_ms();
    let hour = 3_600_000i64;
    let day = 24 * hour;
    vec![
        Memory {
            id: 1,
            title: "咖啡店的下午".into(),
            content: "靠窗的位置，光从玻璃上斜下来。\n隔壁桌在讨论一个我不懂的协议，我只听懂了「再想想」。".into(),
            created_at: now - 2 * hour,
            updated_at: now - 2 * hour,
            images: vec!["/sdcard/DCIM/Camera/a.jpg".into()],
            source: "manual".into(),
            category: "note".into(),
            tags: vec!["人物:阿雅".into()],
            ..Default::default()
        },
        Memory {
            id: 2,
            title: "夜里的海".into(),
            content: "风比想象中大，浪的声音一层一层盖过来。什么都没想，就站着。".into(),
            created_at: now - day,
            updated_at: now - day,
            source: "chat".into(),
            category: "meal".into(),
            ..Default::default()
        },
        Memory {
            id: 3,
            title: "111".into(),
            content: "周一 14:46".into(),
            created_at: now - 6 * day,
            updated_at: now - 6 * day,
            source: "manual".into(),
            category: "todo".into(),
            ..Default::default()
        },
    ]
}
