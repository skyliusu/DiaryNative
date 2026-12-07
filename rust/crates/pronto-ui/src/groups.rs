//! 分组页：分组卡片列表 + 新建/重命名/删除（对齐 Kotlin `GroupsScreen`）。

use dioxus::prelude::*;
use pronto_core::model::Group;

use crate::dock::{BottomDock, Tab};
use crate::icons;
use crate::store::Store;

#[component]
pub fn GroupsPage(
    store: Store,
    rev: u32,
    on_tab: EventHandler<Tab>,
    on_new: EventHandler<()>,
    on_open_group: EventHandler<i64>,
) -> Element {
    let _ = rev;
    let store_m = store.clone();
    let mut order_rev = use_signal(|| 0u32);
    let groups = use_memo(move || {
        let _ = rev;
        let _ = *order_rev.read();
        store_m.list_groups()
    });
    let mut editor_open = use_signal(|| false);
    let mut editing = use_signal(|| None::<Group>);
    let mut name = use_signal(String::new);
    let mut menu_open = use_signal(|| false);
    let menu_exiting = use_signal(|| false);
    let mut sorting = use_signal(|| false);
    let mut confirm_delete = use_signal(|| None::<Group>);

    let save = {
        let store = store.clone();
        move |_| {
            let n = name.read().trim().to_string();
            if n.is_empty() {
                return;
            }
            let patch = editing.read().clone();
            if let Some(g) = patch {
                store.rename_group(g.id, &n);
            } else {
                store.insert_group(&n);
            }
            editor_open.set(false);
            editing.set(None);
            name.set(String::new());
        }
    };

    let group_list = groups.read().clone();
    let sorting_now = *sorting.read();

    rsx! {
        div { class: "app memory-bg",
            header { class: "topbar",
                h1 { "分组" }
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
                        "⋯"
                    }
                }
            }
            BottomDock { active: Tab::Groups, on_tab: on_tab, on_new: on_new }
            if *menu_open.read() {
                div { class: "menu-scrim", onclick: move |_| crate::popup::close(menu_open, menu_exiting) }
                div {
                    class: if *menu_exiting.read() { "detail-menu closing" } else { "detail-menu" },
                    div {
                        class: "menu-row",
                        onclick: move |_| {
                            crate::popup::close(menu_open, menu_exiting);
                            editing.set(None);
                            name.set(String::new());
                            editor_open.set(true);
                        },
                        "新建分组"
                    }
                    div {
                        class: "menu-row",
                        onclick: move |_| {
                            let next = !*sorting.read();
                            sorting.set(next);
                            crate::popup::close(menu_open, menu_exiting);
                        },
                        if *sorting.read() { "完成排序" } else { "分组排序" }
                    }
                }
            }
            main { class: "content",
                if groups.read().is_empty() && !*editor_open.read() {
                    div { class: "empty-state",
                        div { class: "empty-icon", "✓" }
                        h2 { "暂无分组" }
                        p { "新增的记忆将按照描述被添加到合适的分组" }
                        button {
                            class: "btn primary",
                            onclick: move |_| {
                                editing.set(None);
                                name.set(String::new());
                                editor_open.set(true);
                            },
                            "添加第一个分组"
                        }
                    }
                }
                for (index, g) in group_list.iter().enumerate() {
                    GroupCard {
                        key: "{g.id}",
                        group: g.clone(),
                        count: store.count_in_group(g.id),
                        sorting: sorting_now,
                        can_up: index > 0,
                        can_down: index + 1 < group_list.len(),
                        on_open: {
                            let on_open_group = on_open_group.clone();
                            let id = g.id;
                            move |_| on_open_group.call(id)
                        },
                        on_edit: {
                            let g2 = g.clone();
                            move |_| {
                                editing.set(Some(g2.clone()));
                                name.set(g2.name.clone());
                                editor_open.set(true);
                            }
                        },
                        on_move: {
                            let id = g.id;
                            let store = store.clone();
                            let mut order_rev = order_rev;
                            move |delta| {
                                let mut ids: Vec<i64> = store.list_groups().iter().map(|x| x.id).collect();
                                let Some(pos) = ids.iter().position(|x| *x == id) else {
                                    return;
                                };
                                let next = pos as i32 + delta;
                                if next < 0 || next as usize >= ids.len() {
                                    return;
                                }
                                ids.swap(pos, next as usize);
                                crate::prefs::update(|p| p.group_order = ids);
                                let v = *order_rev.read() + 1;
                                order_rev.set(v);
                            }
                        },
                        on_delete: {
                            let g3 = g.clone();
                            move |_| confirm_delete.set(Some(g3.clone()))
                        },
                    }
                }
                div { class: "detail-spacer" }
            }

            if *editor_open.read() {
                div { class: "guard-scrim", onclick: move |_| editor_open.set(false) }
                div { class: "confirm-dialog",
                    h3 { if editing.read().is_some() { "重命名分组" } else { "新建分组" } }
                    input {
                        class: "dialog-input",
                        placeholder: "分组名称",
                        value: "{name}",
                        oninput: move |e| name.set(e.value()),
                    }
                    if let Some(target) = editing.read().clone() {
                        button {
                            class: "dialog-danger-row",
                            onclick: move |_| {
                                editor_open.set(false);
                                confirm_delete.set(Some(target.clone()));
                            },
                            {crate::icons::icon("trash")}
                            span { "删除该分组" }
                        }
                    }
                    div { class: "confirm-actions",
                        button {
                            class: "btn secondary",
                            onclick: move |_| {
                                editor_open.set(false);
                                editing.set(None);
                            },
                            "取消"
                        }
                        button { class: "btn primary", onclick: save, "保存" }
                    }
                }
            }

            if let Some(g) = confirm_delete.read().clone() {
                div { class: "menu-scrim", onclick: move |_| confirm_delete.set(None) }
                div { class: "confirm-dialog",
                    h3 { "删除分组" }
                    p { "「{g.name}」将被删除，组内记忆回到未分组。" }
                    div { class: "confirm-actions",
                        button {
                            class: "btn secondary",
                            onclick: move |_| confirm_delete.set(None),
                            "取消"
                        }
                        button {
                            class: "btn danger",
                            onclick: move |_| {
                                store.delete_group(g.id);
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

#[component]
fn GroupCard(
    group: Group,
    count: usize,
    sorting: bool,
    can_up: bool,
    can_down: bool,
    on_open: EventHandler<()>,
    on_edit: EventHandler<()>,
    on_move: EventHandler<i32>,
    on_delete: EventHandler<()>,
) -> Element {
    rsx! {
        article {
            class: "card group-card",
            role: "button",
            onclick: move |_| on_open.call(()),
            div { class: "group-row",
                span { class: "group-icon", {crate::icons::icon("folder")} }
                div { class: "group-main",
                    h2 { class: "group-name t-body-lg", "{group.name}" }
                    p { class: "group-count t-label", "{count} 条记忆" }
                }
                if sorting {
                    button {
                        class: "group-sort",
                        aria_label: "上移分组",
                        disabled: !can_up,
                        onclick: move |e| {
                            e.stop_propagation();
                            on_move.call(-1);
                        },
                        "↑"
                    }
                    button {
                        class: "group-sort",
                        aria_label: "下移分组",
                        disabled: !can_down,
                        onclick: move |e| {
                            e.stop_propagation();
                            on_move.call(1);
                        },
                        "↓"
                    }
                } else {
                    button {
                        class: "group-edit",
                        aria_label: "重命名分组",
                        onclick: move |e| {
                            e.stop_propagation();
                            on_edit.call(());
                        },
                        {crate::icons::icon("edit")}
                    }
                }
                span { class: "group-chev", {crate::icons::icon("chevron")} }
            }
        }
    }
}
