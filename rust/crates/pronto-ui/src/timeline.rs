//! 时间轴：年度回顾 + 那年今日 + 按月分组的全部记忆（对齐 Kotlin `TimelineScreen`）。
//!
//! 结构对照：
//! - 顶部「{year} 年度回顾」卡片：记忆条数 / 图片张数 / 记录天数 + 最常记录 / 最活跃月；
//! - 「那年今日」：横向滚动的 220dp 小卡（最多 3 条）；
//! - 「全部记忆」：`{yyyy} 年 {M} 月` 分组标题 + 左日期轨（44dp）+ 右侧记忆卡。

use std::collections::BTreeMap;

use dioxus::prelude::*;
use pronto_core::categories::label_of;
use pronto_core::model::Memory;
use pronto_core::timefmt::{local_date, local_hour_minute, local_weekday, local_year_month};

use crate::icons;
use crate::store::Store;

/// 时间轴分批渲染：首批与每次「加载更早」各 30 条，避免一次渲染全部记忆。
const TIMELINE_PAGE: usize = 30;

/// 记忆的展示日期：优先 `createdAt`（Kotlin `dateOf`），没有则退回 `updatedAt`。
fn date_of(m: &Memory) -> i64 {
    if m.created_at > 0 {
        m.created_at
    } else {
        m.updated_at
    }
}

/// 「那年今日」「全部记忆」这类小节标题：3×14 竖条 + TitleMedium。
#[component]
fn SectionTitle(text: String) -> Element {
    rsx! {
        div { class: "tl-section",
            span { class: "tl-bar" }
            span { class: "t-md", "{text}" }
        }
    }
}

/// 年度回顾卡片。
#[component]
fn YearReviewCard(year: i32, memories: Vec<Memory>) -> Element {
    let total = memories.len();
    // Kotlin 按「每条记忆内去重后求和」统计；同一张图出现在两条记忆里算两张。
    let mut image_count = 0usize;
    for m in &memories {
        let mut seen = std::collections::HashSet::new();
        for p in &m.images {
            if !p.trim().is_empty() && seen.insert(p.as_str()) {
                image_count += 1;
            }
        }
    }
    let mut days: Vec<(i32, u32, u32)> = Vec::new();
    for m in &memories {
        let d = local_date(date_of(m));
        if !days.contains(&d) {
            days.push(d);
        }
    }
    // 最常记录：按分类计数取前二
    let mut cats: BTreeMap<String, usize> = BTreeMap::new();
    for m in &memories {
        *cats.entry(label_of(&m.category)).or_insert(0) += 1;
    }
    let mut cats: Vec<(String, usize)> = cats.into_iter().collect();
    cats.sort_by(|a, b| b.1.cmp(&a.1).then(a.0.cmp(&b.0)));
    let top_cats: Vec<String> = cats.iter().take(2).map(|(name, _)| name.clone()).collect();
    // 最活跃月
    let mut months: BTreeMap<u32, usize> = BTreeMap::new();
    for m in &memories {
        *months.entry(local_year_month(date_of(m)).1).or_insert(0) += 1;
    }
    let busiest = months
        .into_iter()
        .max_by(|a, b| a.1.cmp(&b.1).then(b.0.cmp(&a.0)));

    rsx! {
        div { class: "year-card",
            div { class: "year-head",
                span { class: "t-md", "{year} 年度回顾" }
                span { class: "spacer" }
                {icons::icon("sparkle")}
            }
            div { class: "year-stats",
                div { class: "year-stat", span { class: "t-lg", "{total}" } span { class: "t-label", "记忆" } }
                div { class: "year-stat", span { class: "t-lg", "{image_count}" } span { class: "t-label", "图片" } }
                div { class: "year-stat", span { class: "t-lg", "{days.len()}" } span { class: "t-label", "记录天数" } }
            }
            if !top_cats.is_empty() {
                p { class: "year-note", "最常记录：{top_cats.join(\" · \")}" }
            }
            if let Some((month, _)) = busiest {
                p { class: "year-note", "最活跃：{month} 月" }
            }
        }
    }
}

/// 那年今日的横向小卡（220dp）。
#[component]
fn OnThisDayCard(
    memory: Memory,
    show_image: bool,
    on_open: EventHandler<Memory>,
    on_delete: EventHandler<()>,
) -> Element {
    let ts = date_of(&memory);
    let (y, mo, d) = local_date(ts);
    let text = if memory.content.trim().is_empty() {
        memory.title.clone()
    } else {
        memory.content.clone()
    };
    let thumb = if show_image {
        memory
            .images
            .iter()
            .find(|p| !p.trim().is_empty())
            .and_then(|p| pronto_core::image::data_url_cached(p, 240 * 1024).ok())
    } else {
        None
    };
    let for_open = memory.clone();
    rsx! {
        article { class: "otd-card", onclick: move |_| on_open.call(for_open.clone()),
            oncontextmenu: move |e| { e.prevent_default(); on_delete.call(()); },
            span { class: "t-label otd-date", "{y} 年 {mo} 月 {d} 日" }
            div { class: "otd-body",
                p { class: "t-body otd-text", "{text}" }
                if let Some(src) = thumb {
                    img { class: "otd-thumb", src: "{src}", alt: "缩略图" }
                }
            }
        }
    }
}

/// 月内单条记忆：左侧日期轨 + 右侧卡片。
#[component]
fn TimelineRow(
    memory: Memory,
    show_image: bool,
    on_open: EventHandler<Memory>,
    on_delete: EventHandler<()>,
) -> Element {
    let date = date_of(&memory);
    let (_, _, day) = local_date(date);
    let weekday = match local_weekday(date) {
        1 => "周一",
        2 => "周二",
        3 => "周三",
        4 => "周四",
        5 => "周五",
        6 => "周六",
        _ => "周日",
    };
    let (hour, minute) = local_hour_minute(date);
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
    let for_open = memory.clone();
    rsx! {
        div { class: "tl-row",
            div { class: "tl-date",
                span { class: "t-lg", "{day}" }
                span { class: "t-label", "{weekday}" }
                span { class: "tl-line" }
            }
            article { class: "tl-card", onclick: move |_| on_open.call(for_open.clone()),
                oncontextmenu: move |e| { e.prevent_default(); on_delete.call(()); },
                div { class: "tl-head",
                    span { class: "t-label", "{cat}" }
                    span { class: "spacer" }
                    span { class: "t-label tl-time", "{hour:02}:{minute:02}" }
                }
                div { class: "tl-body",
                    p { class: "t-body-lg tl-text", "{text}" }
                    if let Some(src) = thumb {
                        img { class: "tl-thumb", src: "{src}", alt: "缩略图" }
                    }
                }
            }
        }
    }
}

#[component]
pub fn TimelinePage(
    store: Store,
    rev: u32,
    on_back: EventHandler<()>,
    on_open: EventHandler<Memory>,
) -> Element {
    let _ = rev;
    let now = use_memo(pronto_core::timefmt::now_ms);
    let today = local_date(*now.read());
    let mut confirm_delete = use_signal(|| None::<Memory>);
    let mut visible_limit = use_signal(|| TIMELINE_PAGE);
    let prefs = crate::prefs::get();

    let mut display: Vec<Memory> = store.list().into_iter().filter(|m| !m.privacy).collect();
    display.sort_by(|a, b| date_of(b).cmp(&date_of(a)));

    // 年度回顾：当年有记录就用当年，否则用最新的一年
    let years: Vec<i32> = display.iter().map(|m| local_date(date_of(m)).0).collect();
    let review_year = if years.contains(&today.0) {
        today.0
    } else {
        years.iter().copied().max().unwrap_or(today.0)
    };
    let year_memories: Vec<Memory> = display
        .iter()
        .filter(|m| local_date(date_of(m)).0 == review_year)
        .cloned()
        .collect();

    // 那年今日：同月同日、年份更早，最多 3 条
    let mut on_this_day: Vec<Memory> = display
        .iter()
        .filter(|m| {
            let (y, mo, d) = local_date(date_of(m));
            y < today.0 && mo == today.1 && d == today.2
        })
        .cloned()
        .collect();
    on_this_day.truncate(3);

    // 按月倒序分组
    let mut by_month: BTreeMap<(i32, u32), Vec<Memory>> = BTreeMap::new();
    for m in &display {
        let (y, mo) = local_year_month(date_of(m));
        by_month.entry((y, mo)).or_default().push(m.clone());
    }
    let mut months: Vec<((i32, u32), Vec<Memory>)> = by_month.into_iter().collect();
    months.reverse();
    let total = display.len();
    let limit = *visible_limit.read();
    let mut shown_months: Vec<((i32, u32), Vec<Memory>)> = Vec::new();
    let mut taken = 0usize;
    for (key, mut list) in months {
        if taken >= limit {
            break;
        }
        let take = list.len().min(limit - taken);
        taken += take;
        list.truncate(take);
        shown_months.push((key, list));
    }
    let delete_title = confirm_delete
        .read()
        .as_ref()
        .map(|m| {
            if m.title.trim().is_empty() {
                m.content.chars().take(18).collect()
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
                    h1 { "时间轴" }
                    span { class: "sub", "按时间回看每一条记忆" }
                }
                div { class: "actions" }
            }
            main { class: "content tl-content",
                if display.is_empty() {
                    div { class: "empty-state",
                        div { class: "empty-icon", {icons::icon("clock")} }
                        h2 { class: "t-lg", "暂无时间轴" }
                        p { class: "t-body", "记录第一条记忆后，这里会按月份串起你的记录" }
                    }
                } else {
                    if prefs.timeline_year_review {
                        YearReviewCard { year: review_year, memories: year_memories }
                    }
                    if prefs.timeline_on_this_day && !on_this_day.is_empty() {
                        SectionTitle { text: "那年今日" }
                        div { class: "otd-row",
                            for m in on_this_day {
                                OnThisDayCard {
                                    key: "otd-{m.id}",
                                    memory: m.clone(),
                                    show_image: prefs.timeline_images,
                                    on_open,
                                    on_delete: {
                                        let mut confirm_delete = confirm_delete;
                                        let target = m.clone();
                                        move |_| confirm_delete.set(Some(target.clone()))
                                    },
                                }
                            }
                        }
                    }
                    SectionTitle { text: "全部记忆" }
                    for ((y, mo), list) in shown_months {
                        h2 { class: "tl-month t-md", key: "m-{y}-{mo}", "{y} 年 {mo} 月" }
                        for m in list {
                            TimelineRow {
                                key: "{m.id}",
                                memory: m.clone(),
                                show_image: prefs.timeline_images,
                                on_open,
                                on_delete: {
                                    let mut confirm_delete = confirm_delete;
                                    let target = m.clone();
                                    move |_| confirm_delete.set(Some(target.clone()))
                                },
                            }
                        }
                    }
                    if total > limit {
                        div { class: "tl-more",
                            button {
                                class: "btn secondary",
                                onclick: move |_| {
                                    let next = *visible_limit.peek() + TIMELINE_PAGE;
                                    visible_limit.set(next);
                                },
                                "加载更早的记忆（还有 {total - limit} 条）"
                            }
                        }
                    }
                }
            }
            if confirm_delete.read().is_some() {
                div { class: "guard-scrim", onclick: move |_| confirm_delete.set(None) }
                div { class: "confirm-dialog",
                    h3 { "删除记忆" }
                    p { "「{delete_title}」将移入回收站，30 天内可以恢复。" }
                    div { class: "confirm-actions",
                        button { class: "btn secondary", onclick: move |_| confirm_delete.set(None), "取消" }
                        button {
                            class: "btn danger",
                            onclick: move |_| {
                                if let Some(m) = confirm_delete.read().clone() {
                                    store.soft_delete(m.id);
                                }
                                confirm_delete.set(None);
                            },
                            "删除"
                        }
                    }
                }
            }
        }
    }
}
