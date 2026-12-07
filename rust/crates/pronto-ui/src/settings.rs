//! 设置二级页：个性化 / 备份 / 隐私 / AI（P3 可交互子集）。

use dioxus::prelude::*;

use crate::icons;
use crate::store::{Store, global};

#[derive(Clone, PartialEq)]
pub enum SettingsTarget {
    None,
    About,
    Data,
    Personalization,
    Ai,
    Backup,
    Privacy,
    Trash,
    Timeline,
    AppLock,
    Help,
    UpdateSettings,
    Changelog,
    UserAgreement,
    PrivacyPolicy,
    ThemeColor,
    AppIcon,
    TabOrder,
}

#[component]
pub fn SettingsPage(
    on_back: EventHandler<()>,
    on_navigate: EventHandler<SettingsTarget>,
) -> Element {
    let mut confirm_reset = use_signal(|| false);
    rsx! {
        div { class: "app settings",
            header { class: "topbar center",
                button { class: "round-btn", aria_label: "返回", onclick: move |_| on_back.call(()), {icons::icon("back")} }
                h1 { "设置" }
            }
            main { class: "set-list",
                div { class: "set-group",
                    div { class: "set-group-title", "偏好配置" }
                    div { class: "set-card",
                        SetLink { label: "AI 功能", on_click: move |_| on_navigate.call(SettingsTarget::Ai) }
                        div { class: "set-div" }
                        SetLink { label: "隐私记忆", on_click: move |_| on_navigate.call(SettingsTarget::Privacy) }
                        div { class: "set-div" }
                        SetLink { label: "应用锁", on_click: move |_| on_navigate.call(SettingsTarget::AppLock) }
                    }
                }
                div { class: "set-group",
                    div { class: "set-group-title", "个性化" }
                    div { class: "set-card",
                SetLink { label: "显示与主题", on_click: move |_| on_navigate.call(SettingsTarget::Personalization) }
                        div { class: "set-div" }
                SetLink { label: "主题色", on_click: move |_| on_navigate.call(SettingsTarget::ThemeColor) }
                        div { class: "set-div" }
                SetLink { label: "自定义图标", on_click: move |_| on_navigate.call(SettingsTarget::AppIcon) }
                        div { class: "set-div" }
                SetLink { label: "自定义底栏", on_click: move |_| on_navigate.call(SettingsTarget::TabOrder) }
                    }
                }
                div { class: "set-group",
                    div { class: "set-group-title", "记忆与数据" }
                    div { class: "set-card",
                SetLink { label: "时间轴", on_click: move |_| on_navigate.call(SettingsTarget::Timeline) }
                        div { class: "set-div" }
                SetLink { label: "回收站", on_click: move |_| on_navigate.call(SettingsTarget::Trash) }
                    }
                }
                div { class: "set-group",
                    div { class: "set-group-title", "数据管理" }
                    div { class: "set-card",
                SetLink { label: "备份与迁移", on_click: move |_| on_navigate.call(SettingsTarget::Backup) }
                        div { class: "set-div" }
                SetLink { label: "数据与存储", on_click: move |_| on_navigate.call(SettingsTarget::Data) }
                    }
                }
                div { class: "set-group",
                    div { class: "set-group-title", "其他" }
                    div { class: "set-card",
                SetLink { label: "帮助与反馈", on_click: move |_| on_navigate.call(SettingsTarget::Help) }
                        div { class: "set-div" }
                SetLink { label: "更新设置", on_click: move |_| on_navigate.call(SettingsTarget::UpdateSettings) }
                        div { class: "set-div" }
                SetLink { label: "更新日志", on_click: move |_| on_navigate.call(SettingsTarget::Changelog) }
                        div { class: "set-div" }
                SetLink { label: "用户协议", on_click: move |_| on_navigate.call(SettingsTarget::UserAgreement) }
                        div { class: "set-div" }
                SetLink { label: "隐私政策", on_click: move |_| on_navigate.call(SettingsTarget::PrivacyPolicy) }
                        div { class: "set-div" }
                SetLink { label: "关于拾光", on_click: move |_| on_navigate.call(SettingsTarget::About) }
                        div { class: "set-div" }
                        button {
                            class: "set-row action danger",
                            onclick: move |_| confirm_reset.set(true),
                            span { class: "set-title", "恢复默认设置" }
                        }
                    }
                }
                p { class: "set-version", "拾光 · Rust 4.0.0 (160)" }
            }
            if *confirm_reset.read() {
                div { class: "guard-scrim", onclick: move |_| confirm_reset.set(false) }
                div { class: "confirm-dialog",
                    h3 { "恢复默认设置" }
                    p { "会把主题色、主题模式、瀑布流、底栏与背景图恢复为初始值；已经记录的记忆、图片和分组不会被删除。" }
                    div { class: "confirm-actions",
                        button { class: "btn secondary", onclick: move |_| confirm_reset.set(false), "取消" }
                        button {
                            class: "btn danger",
                            onclick: move |_| {
                                crate::prefs::reset_appearance();
                                confirm_reset.set(false);
                            },
                            "确认恢复"
                        }
                    }
                }
            }
        }
    }
}

/// 设置链接行（SettingsLinkRow）：加粗单行 + 右箭头，行高 64。
#[component]
pub fn SetLink(
    label: &'static str,
    #[props(default)] note: Option<String>,
    on_click: EventHandler<()>,
) -> Element {
    rsx! {
        button {
            class: "set-row",
            onclick: move |_| on_click.call(()),
            span { class: "set-row-main",
                span { class: "set-title", "{label}" }
                if let Some(sub) = note {
                    span { class: "set-note", "{sub}" }
                }
            }
            span { class: "chev", {icons::icon("chevron")} }
        }
    }
}

/// 卡内说明卡（Kotlin `SettingsInfoCard`）：surfaceVariant 70% 底、Body 14 secondary。
#[component]
pub fn SetInfoCard(children: Element) -> Element {
    rsx! {
        div { class: "set-info-card", {children} }
    }
}

/// 卡内行动行（Kotlin `SettingsActionRow`）：居中文字，danger 时红。
#[component]
pub fn SetActionRow(
    label: &'static str,
    #[props(default)] note: Option<&'static str>,
    #[props(default)] danger: bool,
    on_click: EventHandler<()>,
) -> Element {
    rsx! {
        button {
            class: if danger { "set-row action danger" } else { "set-row action" },
            onclick: move |_| on_click.call(()),
            span { class: "set-row-main",
                span { class: "set-title", "{label}" }
                if let Some(sub) = note {
                    span { class: "set-note", "{sub}" }
                }
            }
        }
    }
}

/// 选择行（Kotlin `SgSettingsChoiceRow`）：选中时右侧显示强调色对勾。
#[component]
pub fn SetChoiceRow(
    label: &'static str,
    selected: bool,
    on_click: EventHandler<()>,
) -> Element {
    rsx! {
        button {
            class: "set-row choice",
            onclick: move |_| on_click.call(()),
            span { class: "set-title", "{label}" }
            if selected {
                span { class: "set-check", {icons::icon("check")} }
            }
        }
    }
}

/// 设置分组（Kotlin `SettingsGroup`）：灰标在**卡外**，白卡在下方；空标题只渲染卡片。
#[component]
pub fn SetGroup(
    #[props(into)] title: String,
    #[props(default)] note: Option<&'static str>,
    children: Element,
) -> Element {
    rsx! {
        div { class: "set-group",
            if !title.is_empty() {
                div { class: "set-group-title", "{title}" }
            }
            if let Some(hint) = note {
                div { class: "set-hint", style: "margin:0 0 8px 16px;padding:0", "{hint}" }
            }
            div { class: "set-card", {children} }
        }
    }
}

/// 开关行（Kotlin `SettingsSwitchRow`）：标题 + 可选副标题 + 右侧 Material3 开关。
#[component]
pub fn SetSwitch(
    label: &'static str,
    #[props(default)] note: Option<&'static str>,
    checked: bool,
    #[props(default)] disabled: bool,
    on_toggle: EventHandler<()>,
) -> Element {
    rsx! {
        div { class: if disabled { "set-row disabled" } else { "set-row" },
            span { class: "set-row-main",
                span { class: "set-title", "{label}" }
                if let Some(hint) = note {
                    span { class: "set-note", "{hint}" }
                }
            }
            button {
                class: "switch",
                r#type: "button",
                role: "switch",
                aria_label: "{label}",
                aria_checked: if checked { "true" } else { "false" },
                "data-on": if checked { "true" } else { "false" },
                disabled,
                onclick: move |_| {
                    if !disabled {
                        on_toggle.call(());
                    }
                },
            }
        }
    }
}

/// 主题色开关行：色点 + 颜色名 + 右侧 Material3 开关（同一时间只有一个强调色生效）。
#[component]
fn ColorSwitchRow(
    label: &'static str,
    hex: &'static str,
    checked: bool,
    on_toggle: EventHandler<()>,
) -> Element {
    rsx! {
        div { class: "set-row",
            span { class: "set-row-main",
                span { class: "set-title", style: "display:flex; align-items:center; gap:10px; min-width:0;",
                    span { class: "cat-dot", style: "background:{hex}" }
                    span { "{label}" }
                }
            }
            button {
                class: "switch",
                r#type: "button",
                role: "switch",
                aria_label: "{label}",
                aria_checked: if checked { "true" } else { "false" },
                "data-on": if checked { "true" } else { "false" },
                onclick: move |_| on_toggle.call(()),
            }
        }
    }
}

/// 设置 PIN 底部弹层（Kotlin `PinSetupSheet`）：标题 + 说明 + 两次输入 + 确认按钮。
#[component]
fn PinSheet(
    title: &'static str,
    description: &'static str,
    confirm_text: &'static str,
    error: Signal<Option<String>>,
    on_submit: EventHandler<String>,
    on_dismiss: EventHandler<()>,
) -> Element {
    let mut pin = use_signal(String::new);
    let mut confirm = use_signal(String::new);
    let mut error = error;
    let submit = move |_| {
        let a = pin.read().clone();
        let b = confirm.read().clone();
        let valid = (4..=12).contains(&a.len()) && a.chars().all(|c| c.is_ascii_digit());
        if !valid {
            error.set(Some("PIN 需 4–12 位数字".into()));
        } else if a != b {
            error.set(Some("两次输入不一致".into()));
        } else {
            error.set(None);
            on_submit.call(a);
        }
    };
    rsx! {
        div { class: "sheet-scrim", onclick: move |_| on_dismiss.call(()) }
        div { class: "bottom-sheet",
            div { class: "sheet-head",
                h2 { "{title}" }
                button {
                    class: "round-btn",
                    aria_label: "关闭",
                    onclick: move |_| on_dismiss.call(()),
                    {icons::icon("close")}
                }
            }
            div { class: "sheet-body",
                p { class: "set-sub", style: "margin:0 4px", "{description}" }
                input {
                    class: "dialog-input",
                    r#type: "password",
                    inputmode: "numeric",
                    placeholder: "输入 PIN",
                    value: "{pin}",
                    oninput: move |e| {
                        pin.set(e.value());
                        error.set(None);
                    },
                }
                input {
                    class: "dialog-input",
                    r#type: "password",
                    inputmode: "numeric",
                    placeholder: "确认 PIN",
                    value: "{confirm}",
                    oninput: move |e| {
                        confirm.set(e.value());
                        error.set(None);
                    },
                }
                if let Some(msg) = error.read().clone() {
                    p { class: "set-note", style: "color: var(--sg-danger)", "{msg}" }
                }
                button { class: "btn primary block", onclick: submit, "{confirm_text}" }
            }
        }
    }
}

fn bump_tick(mut tick: Signal<u32>) {
    let next = *tick.read() + 1;
    tick.set(next);
}

/// 设置子页骨架（Kotlin `SettingsScaffold`）：居中标题 + 40dp 玻璃圆返回钮 + 8/20/40 内边距列表。
#[component]
pub fn SettingsSubPage(
    title: &'static str,
    #[props(default)] subtitle: Option<&'static str>,
    on_back: EventHandler<()>,
    children: Element,
) -> Element {
    rsx! {
        div { class: "app settings",
            header { class: "topbar center",
                button { class: "round-btn", aria_label: "返回", onclick: move |_| on_back.call(()), {icons::icon("back")} }
                h1 { "{title}" }
            }
            main { class: "set-list",
                if let Some(hint) = subtitle {
                    p { class: "set-sub", "{hint}" }
                }
                {children}
            }
        }
    }
}

#[component]
pub fn AboutPage(on_back: EventHandler<()>) -> Element {
    let mut update_status = use_signal(String::new);
    let version = "4.0.0 (160)";
    let check_note = if update_status.read().is_empty() {
        "已是最新版本".to_string()
    } else {
        update_status.read().clone()
    };
    rsx! {
        SettingsSubPage {
            title: "关于",
            subtitle: Some("拾光 · 本地优先的记忆应用（Rust 原生版）"),
            on_back: on_back,
            SetGroup { title: "应用信息",
                SetLink { label: "版本", note: Some("versionCode 160 · 4.0.0".to_string()), on_click: move |_| {} }
                div { class: "set-div" }
                SetLink {
                    label: "检查更新",
                    note: Some(check_note),
                    on_click: move |_| update_status.set(format!("拾光是目前最新版本 · {version}")),
                }
            }
            SetGroup { title: "更新日志",
                SetInfoCard { "v4.0.0 · Rust 版正式接管：同签名覆盖安装即可沿用原有记忆、分组、聊天与截图；页面转场与弹层统一为弹簧动效；应用锁与隐私 PIN 改为加盐哈希存储。" }
                div { style: "height:8px" }
                SetInfoCard { "v3.22.32 · 应用锁与隐私空间 PIN 改为 PBKDF2-SHA256 加盐哈希保存，磁盘上不再有明文。" }
            }
            p { class: "set-hint", "完整历史见「设置 → 更新日志」。本地优先应用，更新不会删除已有记忆。" }
        }
    }
}

#[component]
pub fn DataPage(on_back: EventHandler<()>) -> Element {
    let store = global().clone();
    let n = store.list().len();
    let remote = store.is_remote();
    let trash = store.trash().len();
    rsx! {
        SettingsSubPage {
            title: "数据与存储",
            subtitle: Some("所有数据都保存在本机，不经过服务器"),
            on_back: on_back,
            SetGroup { title: "当前数据",
                div { class: "set-row", style: "cursor:default",
                    span { class: "set-row-main",
                        span { class: "set-title", "数据源" }
                        span { class: "set-note", if remote { "真实数据（Room 数据库）" } else { "内置样例数据" } }
                    }
                }
                div { class: "set-div" }
                div { class: "set-row", style: "cursor:default",
                    span { class: "set-row-main",
                        span { class: "set-title", "活跃记忆" }
                        span { class: "set-note", "{n} 条" }
                    }
                }
                div { class: "set-div" }
                div { class: "set-row", style: "cursor:default",
                    span { class: "set-row-main",
                        span { class: "set-title", "回收站" }
                        span { class: "set-note", "{trash} 条 · 软删除保留 30 天" }
                    }
                }
            }
            SetGroup { title: "存储与写权",
                SetInfoCard { "记忆、会话、识记均保存在应用私有目录的 Room 数据库（shiguang.db），不上传服务器；可通过「备份与恢复」导出加密文件。" }
                div { style: "height:8px" }
                SetInfoCard { "Rust 版上线后是数据库唯一写者：所有写入经单写者事务落库，不修改表结构，Room 版本号与身份哈希保持不变。" }
            }
        }
    }
}

/// 个性化：主题色 / 深浅色 / 瀑布流（写入 `ui_prefs.json`）。
#[component]
pub fn PersonalizationPage(on_back: EventHandler<()>) -> Element {
    let mut tick = use_signal(|| 0u32);
    // 相册回来后落一次偏好；`take_background_pick` 读过即清标记，不会自激。
    if let Some(path) = crate::images::take_background_pick() {
        let id = format!("file:{path}");
        if crate::prefs::get().background_id != id {
            crate::prefs::update(|x| {
                x.background_id = id.clone();
                x.background_image.clear();
            });
            let v = *tick.read() + 1;
            tick.set(v);
        }
    }
    let p = crate::prefs::get();
    let _ = *tick.read();

    let mut bump = {
        move || {
            let next = {
                let v = tick.read();
                *v + 1
            };
            tick.set(next);
        }
    };

    rsx! {
        SettingsSubPage {
            title: "显示与主题",
            on_back: on_back,
            SetGroup { title: "外观",
                SetChoiceRow {
                    label: "跟随系统",
                    selected: matches_theme(&p, "system"),
                    on_click: {
                        let mut bump = bump.clone();
                        move || {
                            crate::prefs::update(|x| {
                                x.theme_mode = "system".to_string();
                                x.dark_mode = false;
                            });
                            bump();
                        }
                    },
                }
                div { class: "set-div" }
                SetChoiceRow {
                    label: "浅色",
                    selected: matches_theme(&p, "light"),
                    on_click: {
                        let mut bump = bump.clone();
                        move || {
                            crate::prefs::update(|x| {
                                x.theme_mode = "light".to_string();
                                x.dark_mode = false;
                            });
                            bump();
                        }
                    },
                }
                div { class: "set-div" }
                SetChoiceRow {
                    label: "深色",
                    selected: matches_theme(&p, "dark"),
                    on_click: {
                        let mut bump = bump.clone();
                        move || {
                            crate::prefs::update(|x| {
                                x.theme_mode = "dark".to_string();
                                x.dark_mode = true;
                            });
                            bump();
                        }
                    },
                }
                p { class: "detail-content", "跟随系统时由 WebView 的 prefers-color-scheme 决定深浅。" }
            }
            SetGroup { title: "材质与动效",
                SetChoiceRow {
                    label: "玻璃",
                    selected: p.material() == "glass",
                    on_click: {
                        let mut bump = bump.clone();
                        move || {
                            crate::prefs::update(|x| x.material = "glass".to_string());
                            bump();
                        }
                    },
                }
                div { class: "set-div" }
                SetChoiceRow {
                    label: "磨砂",
                    selected: p.material() == "frost",
                    on_click: {
                        let mut bump = bump.clone();
                        move || {
                            crate::prefs::update(|x| x.material = "frost".to_string());
                            bump();
                        }
                    },
                }
                div { class: "set-div" }
                SetChoiceRow {
                    label: "纯色",
                    selected: p.material() == "solid",
                    on_click: {
                        let mut bump = bump.clone();
                        move || {
                            crate::prefs::update(|x| x.material = "solid".to_string());
                            bump();
                        }
                    },
                }
                SetSwitch {
                    label: "顶栏模糊",
                    checked: p.header_blur,
                    on_toggle: {
                        let mut bump = bump.clone();
                        move || {
                            let v = !crate::prefs::get().header_blur;
                            crate::prefs::update(|x| x.header_blur = v);
                            bump();
                        }
                    },
                }
                SetSwitch {
                    label: "背景模糊",
                    checked: p.background_blur,
                    on_toggle: {
                        let mut bump = bump.clone();
                        move || {
                            let v = !crate::prefs::get().background_blur;
                            crate::prefs::update(|x| x.background_blur = v);
                            bump();
                        }
                    },
                }
                SetSwitch {
                    label: "显示分割线",
                    checked: p.divider_visible,
                    on_toggle: {
                        let mut bump = bump.clone();
                        move || {
                            let v = !crate::prefs::get().divider_visible;
                            crate::prefs::update(|x| x.divider_visible = v);
                            bump();
                        }
                    },
                }
                SetSwitch {
                    label: "预测性返回手势",
                    checked: p.predictive_back,
                    on_toggle: {
                        let mut bump = bump.clone();
                        move || {
                            let v = !crate::prefs::get().predictive_back;
                            crate::prefs::update(|x| x.predictive_back = v);
                            bump();
                        }
                    },
                }
                SetSwitch {
                    label: "减少动态效果",
                    checked: p.reduced_motion,
                    on_toggle: {
                        let mut bump = bump.clone();
                        move || {
                            let v = !crate::prefs::get().reduced_motion;
                            crate::prefs::update(|x| x.reduced_motion = v);
                            bump();
                        }
                    },
                }
            }
            SetGroup { title: "记忆布局",
                SetSwitch {
                    label: "瀑布流",
                    checked: p.waterfall,
                    on_toggle: {
                        let mut bump = bump.clone();
                        move || {
                            let v = !crate::prefs::get().waterfall;
                            crate::prefs::update(|x| x.waterfall = v);
                            bump();
                        }
                    },
                }
                p { class: "detail-content", style: "margin-top:8px",
                    "默认单列；开启后主页立刻切换为双列瀑布流。"
                }
            }
            SetGroup { title: "记忆页背景",
                crate::scene::BackgroundPicker {
                    current: p.background_id.clone(),
                    on_pick: {
                        let mut bump = bump.clone();
                        move |id: String| {
                            crate::prefs::update(|x| {
                                x.background_id = id.clone();
                                x.background_image.clear();
                            });
                            bump();
                        }
                    }
                }
                div { class: "set-div" }
                SetActionRow {
                    label: "从相册选择照片",
                    note: "压到 1440px 后内联，上限 2 MB",
                    on_click: move |_| crate::images::request_background_pick(),
                }
                if p.background_id.starts_with("file:") {
                    div { class: "set-div" }
                    SetActionRow {
                        label: "清除自定义图片",
                        note: "恢复为默认渐变",
                        on_click: {
                            let mut bump = bump.clone();
                            move |_| {
                                crate::prefs::update(|x| x.background_id = "gradient".to_string());
                                bump();
                            }
                        },
                    }
                }
            }
            p { class: "set-hint", "当前：{crate::scene::name_of(&p.background_id)}。改完返回主页生效。" }
        }
    }
}

/// 当前主题模式是否等于按钮代表的模式。
fn matches_theme(p: &crate::prefs::Prefs, mode: &str) -> bool {
    use crate::prefs::ThemeMode;
    match mode {
        "system" => p.theme_mode() == ThemeMode::System,
        "light" => p.theme_mode() == ThemeMode::Light,
        "dark" => p.theme_mode() == ThemeMode::Dark,
        _ => false,
    }
}

#[component]
fn ToggleRow(label: &'static str, checked: bool, on_toggle: EventHandler<()>) -> Element {
    // Kotlin `SettingsSwitchRow`：右侧是 Material3 胶囊开关（52×32 轨道 / 24 滑块），不是 ●/○ 文本
    rsx! {
        div { class: "set-row",
            span { class: "set-title", "{label}" }
            button {
                class: "switch",
                r#type: "button",
                role: "switch",
                aria_label: "{label}",
                aria_checked: if checked { "true" } else { "false" },
                "data-on": if checked { "true" } else { "false" },
                onclick: move |_| on_toggle.call(()),
            }
        }
    }
}

fn queue_document_request(
    operation: crate::images::DocumentOperation,
    password: Option<&str>,
    request_id: &mut Signal<Option<String>>,
    document_busy: &mut Signal<bool>,
    status: &mut Signal<String>,
    err: &mut Signal<String>,
) {
    err.set(String::new());
    match crate::images::request_document(operation, password) {
        Ok(id) => {
            request_id.set(Some(id));
            document_busy.set(true);
            status.set(match operation {
                crate::images::DocumentOperation::ImportEncrypted
                | crate::images::DocumentOperation::ImportPlain => "等待系统文件选择…".into(),
                crate::images::DocumentOperation::SharePlain => "正在准备系统分享…".into(),
                _ => "等待系统保存位置…".into(),
            });
        }
        Err(e) => {
            status.set(String::new());
            err.set(e);
        }
    }
}

/// 备份：固定文件、WebDAV，以及系统文档导入/导出/分享。
#[component]
pub fn BackupPage(on_back: EventHandler<()>) -> Element {
    let store = global().clone();
    let mut status = use_signal(|| String::new());
    let mut err = use_signal(|| String::new());
    let mut busy = use_signal(|| false);
    let mut pass = use_signal(String::new);
    let mut pass2 = use_signal(String::new);
    let mut document_request_id = use_signal(|| None::<String>);
    let mut document_busy = use_signal(|| false);
    let pass_for_document_result = pass;

    // Kotlin commits document results atomically. Poll only while this page is mounted;
    // an unmounted page leaves the result file for the next visit instead of losing it.
    use_future(move || async move {
        loop {
            tokio::time::sleep(std::time::Duration::from_millis(300)).await;
            let result = match crate::images::take_document_result() {
                Ok(Some(result)) => result,
                Ok(None) => continue,
                Err(e) => {
                    document_request_id.set(None);
                    document_busy.set(false);
                    err.set(e);
                    continue;
                }
            };
            let expected = document_request_id.read().clone();
            if let Some(expected) = expected {
                if result.request_id != expected {
                    status.set("已忽略不属于当前操作的文档结果".into());
                    continue;
                }
            }
            document_request_id.set(None);
            document_busy.set(false);
            match result.status {
                crate::images::DocumentStatus::Succeeded if result.operation.is_import() => {
                    let operation = result.operation;
                    let pin = pass_for_document_result.read().clone();
                    busy.set(true);
                    status.set("正在恢复系统导入的备份…".into());
                    let restored = tokio::task::spawn_blocking(move || {
                        crate::images::restore_document_import(&result, &pin)
                    })
                    .await;
                    busy.set(false);
                    match restored {
                        Ok(Ok(message)) => {
                            status.set(message);
                            if operation == crate::images::DocumentOperation::ImportEncrypted {
                                pass.set(String::new());
                                pass2.set(String::new());
                            }
                        }
                        Ok(Err(e)) => {
                            status.set(String::new());
                            err.set(e);
                        }
                        Err(e) => {
                            status.set(String::new());
                            err.set(format!("恢复任务异常：{e}"));
                        }
                    }
                }
                crate::images::DocumentStatus::Succeeded => {
                    err.set(String::new());
                    status.set(if result.message.is_empty() {
                        "系统文档操作已完成".into()
                    } else {
                        result.message
                    });
                }
                crate::images::DocumentStatus::Cancelled => {
                    err.set(String::new());
                    status.set("已取消系统文档操作".into());
                }
                crate::images::DocumentStatus::Failed => {
                    status.set(String::new());
                    err.set(if result.message.is_empty() {
                        "系统文档操作失败".into()
                    } else {
                        result.message
                    });
                }
            }
        }
    });

    // ── WebDAV 云端备份 ──
    let dav = crate::backup_web::config();
    let mut dav_url = use_signal(|| dav.url.clone());
    let mut dav_user = use_signal(|| dav.username.clone());
    let mut dav_password = use_signal(|| dav.password.clone());
    let mut dav_dir = use_signal(|| dav.remote_dir.clone());
    let mut dav_backup_pin = use_signal(String::new);
    let mut auto_hours = use_signal(|| dav.interval_hours());
    let mut auto_only_charging = use_signal(|| dav.auto_only_charging);
    let mut auto_include_images = use_signal(|| dav.auto_include_images);
    let mut backup_scope = use_signal(|| dav.scope().to_string());
    let mut tick = use_signal(|| 0u32);
    let _ = *tick.read();

    let do_export = {
        let store = store.clone();
        let mut status = status;
        let mut err = err;
        move |_| {
            err.set(String::new());
            match store.write_backup_file() {
                Ok(path) => {
                    let n = store.list().len();
                    status.set(format!("已导出明文 {n} 条 → {path}"));
                }
                Err(e) => {
                    status.set(String::new());
                    err.set(e);
                }
            }
        }
    };

    let do_encrypt = {
        let store = store.clone();
        let mut status = status;
        let mut err = err;
        let mut pass = pass;
        let mut pass2 = pass2;
        move |_| {
            err.set(String::new());
            let a = pass.read().clone();
            let b = pass2.read().clone();
            if a.len() < 8 {
                err.set("密码至少 8 位".into());
                return;
            }
            if a != b {
                err.set("两次密码不一致".into());
                return;
            }
            match store.write_encrypted_backup(&a) {
                Ok(path) => {
                    status.set(format!("已加密导出 → {path}"));
                    pass.set(String::new());
                    pass2.set(String::new());
                }
                Err(e) => {
                    status.set(String::new());
                    err.set(e);
                }
            }
        }
    };

    let do_restore_local = {
        let mut status = status;
        let mut err = err;
        let mut pass = pass;
        let mut busy = busy;
        move |_| {
            err.set(String::new());
            let pin = pass.read().clone();
            busy.set(true);
            status.set("正在恢复本机备份…".into());
            dioxus::prelude::spawn(async move {
                let result = tokio::task::spawn_blocking(move || {
                    crate::backup_web::restore_local_backup(&pin)
                })
                .await;
                busy.set(false);
                match result {
                    Ok(Ok(msg)) => status.set(msg),
                    Ok(Err(e)) => {
                        status.set(String::new());
                        err.set(e);
                    }
                    Err(e) => {
                        status.set(String::new());
                        err.set(format!("恢复任务异常：{e}"));
                    }
                }
            });
        }
    };

    let do_document_export_plain = {
        let mut request_id = document_request_id;
        let mut document_busy = document_busy;
        let mut status = status;
        let mut err = err;
        move |_| {
            queue_document_request(
                crate::images::DocumentOperation::ExportPlain,
                None,
                &mut request_id,
                &mut document_busy,
                &mut status,
                &mut err,
            );
        }
    };

    let do_document_export_encrypted = {
        let mut request_id = document_request_id;
        let mut document_busy = document_busy;
        let mut status = status;
        let mut err = err;
        let mut pass = pass;
        let mut pass2 = pass2;
        move |_| {
            err.set(String::new());
            let a = pass.read().clone();
            let b = pass2.read().clone();
            if a.len() < 8 {
                err.set("密码至少 8 位".into());
                return;
            }
            if a != b {
                err.set("两次密码不一致".into());
                return;
            }
            queue_document_request(
                crate::images::DocumentOperation::ExportEncrypted,
                Some(&a),
                &mut request_id,
                &mut document_busy,
                &mut status,
                &mut err,
            );
            if *document_busy.read() {
                pass.set(String::new());
                pass2.set(String::new());
            }
        }
    };

    let do_document_share_plain = {
        let mut request_id = document_request_id;
        let mut document_busy = document_busy;
        let mut status = status;
        let mut err = err;
        move |_| {
            queue_document_request(
                crate::images::DocumentOperation::SharePlain,
                None,
                &mut request_id,
                &mut document_busy,
                &mut status,
                &mut err,
            );
        }
    };

    let do_document_import_plain = {
        let mut request_id = document_request_id;
        let mut document_busy = document_busy;
        let mut status = status;
        let mut err = err;
        move |_| {
            queue_document_request(
                crate::images::DocumentOperation::ImportPlain,
                None,
                &mut request_id,
                &mut document_busy,
                &mut status,
                &mut err,
            );
        }
    };

    let do_document_import_encrypted = {
        let mut request_id = document_request_id;
        let mut document_busy = document_busy;
        let mut status = status;
        let mut err = err;
        let mut pass = pass;
        move |_| {
            err.set(String::new());
            let pin = pass.read().clone();
            if pin.len() < 8 {
                err.set("导入加密备份需要先输入至少 8 位密码".into());
                return;
            }
            queue_document_request(
                crate::images::DocumentOperation::ImportEncrypted,
                None,
                &mut request_id,
                &mut document_busy,
                &mut status,
                &mut err,
            );
        }
    };

    let do_save_dav = {
        let mut status = status;
        let mut err = err;
        move |_| {
            err.set(String::new());
            let prev = crate::backup_web::config();
            let cfg = pronto_core::webdav::WebDavConfig {
                url: dav_url.read().clone(),
                username: dav_user.read().clone(),
                password: dav_password.read().clone(),
                remote_dir: dav_dir.read().clone(),
                auto_backup: prev.auto_backup,
                auto_interval_hours: prev.auto_interval_hours,
                auto_only_charging: prev.auto_only_charging,
                auto_include_images: prev.auto_include_images,
                backup_scope: prev.backup_scope.clone(),
            };
            match crate::backup_web::save_config(&cfg) {
                Ok(saved) => status.set(format!("WebDAV 已保存 → {}", saved.display_url())),
                Err(e) => {
                    status.set(String::new());
                    err.set(e);
                }
            }
        }
    };

    let do_dav_upload = {
        let mut status = status;
        let mut err = err;
        let mut dav_backup_pin = dav_backup_pin;
        let mut busy = busy;
        move |_| {
            err.set(String::new());
            let pin = dav_backup_pin.read().clone();
            busy.set(true);
            status.set("正在上传加密备份…".into());
            dioxus::prelude::spawn(async move {
                let result =
                    tokio::task::spawn_blocking(move || crate::backup_web::upload_backup(&pin))
                        .await;
                busy.set(false);
                match result {
                    Ok(Ok(msg)) => {
                        status.set(msg);
                        dav_backup_pin.set(String::new());
                    }
                    Ok(Err(e)) => {
                        status.set(String::new());
                        err.set(e);
                    }
                    Err(e) => {
                        status.set(String::new());
                        err.set(format!("上传任务异常：{e}"));
                    }
                }
            });
        }
    };

    let do_dav_download = {
        let mut status = status;
        let mut err = err;
        let mut dav_backup_pin = dav_backup_pin;
        let mut busy = busy;
        move |_| {
            err.set(String::new());
            let pin = dav_backup_pin.read().clone();
            busy.set(true);
            status.set("正在下载并恢复加密备份…".into());
            dioxus::prelude::spawn(async move {
                let result =
                    tokio::task::spawn_blocking(move || crate::backup_web::download_backup(&pin))
                        .await;
                busy.set(false);
                match result {
                    Ok(Ok(msg)) => {
                        status.set(msg);
                        dav_backup_pin.set(String::new());
                    }
                    Ok(Err(e)) => {
                        status.set(String::new());
                        err.set(e);
                    }
                    Err(e) => {
                        status.set(String::new());
                        err.set(format!("下载任务异常：{e}"));
                    }
                }
            });
        }
    };

    let do_toggle_auto = {
        let mut status = status;
        let mut err = err;
        let mut tick = tick;
        move |_| {
            err.set(String::new());
            let mut cfg = crate::backup_web::config();
            cfg.auto_backup = !cfg.auto_backup;
            match crate::backup_web::save_config(&cfg) {
                Ok(saved) => {
                    status.set(if saved.auto_backup {
                        "自动备份已开启".into()
                    } else {
                        "自动备份已关闭".to_string()
                    });
                    let next = {
                        let v = tick.read();
                        *v + 1
                    };
                    tick.set(next);
                }
                Err(e) => {
                    status.set(String::new());
                    err.set(e);
                }
            }
        }
    };

    let do_auto_now = {
        let mut status = status;
        let mut err = err;
        move |_| {
            err.set(String::new());
            match crate::backup_web::run_auto_backup(true) {
                Ok(msg) => status.set(msg),
                Err(e) => {
                    crate::backup_web::record_auto_failure(&e);
                    status.set(String::new());
                    err.set(e);
                }
            }
        }
    };

    let auto_summary = crate::backup_web::auto_backup_summary();
    let auto_on = dav.auto_backup;
    let current_hours = *auto_hours.read();

    rsx! {
        SettingsSubPage {
            title: "备份与恢复",
            subtitle: Some("加密备份到本机或 WebDAV，换机时也能恢复"),
            on_back: on_back,
            SetGroup { title: "自动备份",
                SetSwitch {
                    label: "自动备份",
                    note: Some("每次启动或回到前台检查一次；到点用本机密钥加密上传"),
                    checked: auto_on,
                    on_toggle: do_toggle_auto,
                }
                div { class: "set-div" }
                SetSwitch {
                    label: "仅充电时上传",
                    note: Some("未在充电则跳过，到点后再试"),
                    checked: *auto_only_charging.read(),
                    on_toggle: {
                        let mut status = status;
                        let mut err = err;
                        let mut auto_only_charging = auto_only_charging;
                        move |_| {
                            err.set(String::new());
                            let mut cfg = crate::backup_web::config();
                            cfg.auto_only_charging = !cfg.auto_only_charging;
                            match crate::backup_web::save_config(&cfg) {
                                Ok(_) => {
                                    auto_only_charging.set(cfg.auto_only_charging);
                                    status.set(if cfg.auto_only_charging {
                                        "已开启：仅充电时自动备份".into()
                                    } else {
                                        "已关闭：充电限制".into()
                                    });
                                }
                                Err(e) => {
                                    status.set(String::new());
                                    err.set(e);
                                }
                            }
                        }
                    },
                }
                div { class: "set-div" }
                SetSwitch {
                    label: "包含图片",
                    note: Some("单张 ≤3MB、合计 ≤30MB；文件会明显变大"),
                    checked: *auto_include_images.read(),
                    on_toggle: {
                        let mut status = status;
                        let mut err = err;
                        let mut auto_include_images = auto_include_images;
                        move |_| {
                            err.set(String::new());
                            let mut cfg = crate::backup_web::config();
                            cfg.auto_include_images = !cfg.auto_include_images;
                            match crate::backup_web::save_config(&cfg) {
                                Ok(_) => {
                                    auto_include_images.set(cfg.auto_include_images);
                                    status.set(if cfg.auto_include_images {
                                        "自动备份将包含图片".into()
                                    } else {
                                        "自动备份不含图片".into()
                                    });
                                }
                                Err(e) => {
                                    status.set(String::new());
                                    err.set(e);
                                }
                            }
                        }
                    },
                }
                div { class: "set-div" }
                SetLink {
                    label: "立即备份",
                    note: Some(format!("{auto_summary} · 按当前配置加密上传")),
                    on_click: do_auto_now,
                }
                div { class: "set-div" }
                div { class: "set-row set-field",
                    span { class: "field-label", "自动备份间隔" }
                    div { class: "cat-grid", style: "padding:0",
                        for hours in [12u32, 24, 72] {
                            button {
                                class: "cat-pill",
                                "data-selected": if current_hours == hours { "true" } else { "false" },
                                onclick: {
                                    let mut status = status;
                                    let mut err = err;
                                    let mut auto_hours = auto_hours;
                                    move |_| {
                                        err.set(String::new());
                                        let mut cfg = crate::backup_web::config();
                                        cfg.auto_interval_hours = hours;
                                        match crate::backup_web::save_config(&cfg) {
                                            Ok(_) => {
                                                auto_hours.set(hours);
                                                status.set(format!("自动备份间隔：{hours} 小时"));
                                            }
                                            Err(e) => {
                                                status.set(String::new());
                                                err.set(e);
                                            }
                                        }
                                    }
                                },
                                "{hours} 小时"
                            }
                        }
                    }
                }
                div { class: "set-div" }
                div { class: "set-row set-field",
                    span { class: "field-label", "备份范围" }
                    div { class: "cat-grid", style: "padding:0",
                        for (key, label) in [
                            ("ALL", "全部"),
                            ("WITHOUT_PRIVACY", "除隐私"),
                            ("PRIVACY_ONLY", "仅隐私"),
                        ] {
                            button {
                                class: "cat-pill",
                                "data-selected": if *backup_scope.read() == key { "true" } else { "false" },
                                onclick: {
                                    let mut status = status;
                                    let mut err = err;
                                    let mut backup_scope = backup_scope;
                                    let key = key.to_string();
                                    move |_| {
                                        err.set(String::new());
                                        let mut cfg = crate::backup_web::config();
                                        cfg.backup_scope = key.clone();
                                        match crate::backup_web::save_config(&cfg) {
                                            Ok(_) => {
                                                backup_scope.set(key.clone());
                                                status.set(format!("备份范围：{label}"));
                                            }
                                            Err(e) => {
                                                status.set(String::new());
                                                err.set(e);
                                            }
                                        }
                                    }
                                },
                                "{label}"
                            }
                        }
                    }
                }
            }
            SetGroup { title: "加密导出（推荐）",
                div { class: "set-row set-field",
                    span { class: "field-label", "密码（至少 8 位）" }
                    input {
                        class: "dialog-input",
                        r#type: "password",
                        placeholder: "用于加密备份文件",
                        value: "{pass}",
                        oninput: move |e| pass.set(e.value()),
                    }
                }
                div { class: "set-div" }
                div { class: "set-row set-field",
                    span { class: "field-label", "确认密码" }
                    input {
                        class: "dialog-input",
                        r#type: "password",
                        placeholder: "再输入一次",
                        value: "{pass2}",
                        oninput: move |e| pass2.set(e.value()),
                    }
                }
                div { class: "set-div" }
                SetActionRow { label: "加密导出 .sgbk", on_click: do_encrypt }
                div { class: "set-div" }
                SetActionRow { label: "从本机备份恢复（用上面的密码）", on_click: do_restore_local }
            }
            p { class: "set-hint", "PBKDF2 + AES-GCM，格式与 Kotlin SGB1 兼容。" }
            SetGroup { title: "明文导出",
                SetActionRow { label: "导出 JSON", on_click: do_export }
            }
            p { class: "set-hint", "JSON 明文，请勿当作加密备份保存。" }
            SetGroup { title: "系统文档",
                SetLink { label: "导出明文到系统位置", on_click: do_document_export_plain }
                div { class: "set-div" }
                SetLink { label: "加密导出到系统位置", on_click: do_document_export_encrypted }
                div { class: "set-div" }
                SetLink { label: "分享明文备份", on_click: do_document_share_plain }
                div { class: "set-div" }
                SetLink { label: "导入明文 JSON", on_click: do_document_import_plain }
                div { class: "set-div" }
                SetLink { label: "导入加密 .sgbk", on_click: do_document_import_encrypted }
            }
            p { class: "set-hint", "通过 Android 系统文件选择器保存或读取备份；加密导入使用上面的密码。分享为明文，请谨慎选择接收应用。" }
            if !status.read().is_empty() {
                p { class: "set-hint", style: "color:var(--sg-accent-text)", "{status}" }
            }
            if !err.read().is_empty() {
                p { class: "set-hint", style: "color:var(--sg-danger)", "{err}" }
            }
            SetGroup { title: "WebDAV 云端备份",
                div { class: "set-row set-field",
                    span { class: "field-label", "服务器地址" }
                    input {
                        class: "dialog-input",
                        placeholder: "https://dav.example.com/dav",
                        value: "{dav_url}",
                        oninput: move |e| dav_url.set(e.value()),
                    }
                }
                div { class: "set-div" }
                div { class: "set-row set-field",
                    span { class: "field-label", "用户名" }
                    input {
                        class: "dialog-input",
                        placeholder: "留空 = 匿名 / 令牌在 URL 里",
                        value: "{dav_user}",
                        oninput: move |e| dav_user.set(e.value()),
                    }
                }
                div { class: "set-div" }
                div { class: "set-row set-field",
                    span { class: "field-label", "密码" }
                    input {
                        class: "dialog-input",
                        r#type: "password",
                        placeholder: "WebDAV 账号密码",
                        value: "{dav_password}",
                        oninput: move |e| dav_password.set(e.value()),
                    }
                }
                div { class: "set-div" }
                div { class: "set-row set-field",
                    span { class: "field-label", "远程目录" }
                    input {
                        class: "dialog-input",
                        placeholder: "可空，如 shiguang/backup",
                        value: "{dav_dir}",
                        oninput: move |e| dav_dir.set(e.value()),
                    }
                }
                div { class: "set-div" }
                SetActionRow { label: "保存 WebDAV 配置", on_click: do_save_dav }
                div { class: "set-div" }
                div { class: "set-row set-field",
                    span { class: "field-label", "备份密码（≥8 位）" }
                    input {
                        class: "dialog-input",
                        r#type: "password",
                        placeholder: "只用于加密云端备份文件",
                        value: "{dav_backup_pin}",
                        oninput: move |e| dav_backup_pin.set(e.value()),
                    }
                }
                div { class: "set-div" }
                button {
                    class: "set-row action",
                    disabled: *busy.read(),
                    onclick: do_dav_upload,
                    span { class: "set-title", if *busy.read() { "处理中…" } else { "上传到云端" } }
                }
                div { class: "set-div" }
                button {
                    class: "set-row action",
                    disabled: *busy.read(),
                    onclick: do_dav_download,
                    span { class: "set-title", "从云端恢复" }
                }
            }
            p { class: "set-hint", "把加密备份（SGB1）传到 WebDAV；上传/下载在后台线程执行，处理期间界面仍可操作。" }
        }
    }
}

const SHEET_NONE: u8 = 0;
const SHEET_PRIVACY_PIN: u8 = 1;
const SHEET_DECOY_PIN: u8 = 2;
const SHEET_APP_LOCK_PIN: u8 = 3;

/// 隐私页 PIN 弹层的写入口：按弹层模式落到对应存储（与 Kotlin `PinSetupSheet` 对齐）。
fn submit_privacy_pin(mode: u8, value: &str) -> Result<(), String> {
    match mode {
        SHEET_PRIVACY_PIN => {
            crate::prefs::set_pin(value)?;
            crate::prefs::update(|x| x.privacy_on = true);
            Ok(())
        }
        SHEET_DECOY_PIN => crate::prefs::set_decoy_pin(value),
        SHEET_APP_LOCK_PIN => {
            if !crate::prefs::get().has_pin() {
                return Err("请先设置隐私 PIN".into());
            }
            if set_app_lock_pin(value) {
                crate::prefs::update(|x| x.app_lock_on = true);
                Ok(())
            } else {
                Err("保存失败（需 Android 运行时）".into())
            }
        }
        _ => Ok(()),
    }
}

/// 隐私记忆设置（对齐 Kotlin `PrivacySettingsScreen`）：行式开关 + 链接行 + 底部 PIN 弹层。
#[component]
pub fn PrivacyPage(on_back: EventHandler<()>) -> Element {
    let mut tick = use_signal(|| 0u32);
    let mut sheet = use_signal(|| SHEET_NONE);
    let mut sheet_error = use_signal(|| Option::<String>::None);
    let mut ask_clear = use_signal(|| false);
    let _ = *tick.read();
    let p = crate::prefs::get();
    let has_pin = p.has_pin();
    let has_decoy = p.has_decoy_pin();
    let app_lock_on = p.app_lock_on;

    let mode = *sheet.read();
    let (sheet_title, sheet_desc, sheet_cta) = match mode {
        SHEET_PRIVACY_PIN => (
            "设置 PIN 码",
            "设置 4–12 位 PIN，用于隐私记忆验证；磁盘上只保存加盐哈希。",
            "确认",
        ),
        SHEET_DECOY_PIN => (
            "设置诱饵 PIN",
            "输入这个 PIN 会进入外观相同、但没有真实数据的空白隐私页；至少 4 位。",
            "确认",
        ),
        SHEET_APP_LOCK_PIN => (
            "设置应用锁 PIN",
            "开启后每次冷启动需输入 PIN；与应用锁共用这一位 PIN。",
            "确认",
        ),
        _ => ("", "", ""),
    };

    rsx! {
        SettingsSubPage {
            title: "隐私记忆",
            on_back: on_back,
            SetGroup { title: "",
                SetSwitch {
                    label: "启用隐私记忆",
                    note: Some("标记为隐私的记忆默认隐藏，需验证后查看"),
                    checked: p.privacy_on,
                    on_toggle: move || {
                        let cur = crate::prefs::get();
                        if cur.privacy_on {
                            crate::prefs::update(|x| x.privacy_on = false);
                            crate::prefs::set_privacy_unlocked(false);
                            if !cur.app_lock_on {
                                crate::prefs::clear_pin();
                            }
                        } else if !cur.has_pin() {
                            sheet_error.set(None);
                            sheet.set(SHEET_PRIVACY_PIN);
                        } else {
                            crate::prefs::update(|x| x.privacy_on = true);
                        }
                        bump_tick(tick);
                    },
                }
                div { class: "set-div" }
                SetSwitch {
                    label: "生物识别验证",
                    note: if p.privacy_on { None } else { Some("需先启用隐私记忆") },
                    checked: p.privacy_biometric,
                    disabled: !p.privacy_on,
                    on_toggle: move || {
                        let next = !crate::prefs::get().privacy_biometric;
                        crate::prefs::update(|x| x.privacy_biometric = next);
                        bump_tick(tick);
                    },
                }
                div { class: "set-div" }
                SetLink {
                    label: (if has_pin { "修改 PIN 码" } else { "设置 PIN 码" }),
                    note: Some(if has_pin { "已设置".to_string() } else { "未设置".to_string() }),
                    on_click: move |_| {
                        sheet_error.set(None);
                        sheet.set(SHEET_PRIVACY_PIN);
                    },
                }
                if has_pin {
                    div { class: "set-div" }
                    SetLink {
                        label: "关闭隐私密码",
                        note: Some(
                            if app_lock_on {
                                "应用锁开启中，需先关闭应用锁".to_string()
                            } else {
                                "清除 PIN，不再要求验证".to_string()
                            },
                        ),
                        on_click: move |_| ask_clear.set(true),
                    }
                }
                div { class: "set-div" }
                SetSwitch {
                    label: "应用锁",
                    note: if has_pin { Some("启动拾光时验证 PIN") } else { Some("需先设置 PIN") },
                    checked: app_lock_on,
                    disabled: !has_pin,
                    on_toggle: move || {
                        let cur = crate::prefs::get();
                        if cur.app_lock_on {
                            if disable_app_lock() {
                                crate::prefs::update(|x| x.app_lock_on = false);
                            }
                        } else {
                            sheet_error.set(None);
                            sheet.set(SHEET_APP_LOCK_PIN);
                        }
                        bump_tick(tick);
                    },
                }
                div { class: "set-div" }
                SetLink {
                    label: "诱饵 PIN",
                    note: Some(
                        if has_decoy {
                            "已设置 · 输入后进入空白隐私页".to_string()
                        } else {
                            "未设置".to_string()
                        },
                    ),
                    on_click: move |_| {
                        sheet_error.set(None);
                        sheet.set(SHEET_DECOY_PIN);
                    },
                }
                if has_decoy {
                    div { class: "set-div" }
                    SetLink {
                        label: "清除诱饵 PIN",
                        note: Some("清除后输入真实隐私密码直接进入隐私空间".to_string()),
                        on_click: move |_| {
                            crate::prefs::clear_decoy_pin();
                            bump_tick(tick);
                        },
                    }
                }
            }
            div { class: "set-info-card", style: "margin-top:24px",
                "把单条记忆标记为「隐私」后，它会从普通记忆页隐藏。在记忆页顶部下拉并完成验证后，进入独立的隐私记忆页面；离开页面 / 切到后台会自动上锁，并禁止截屏与最近任务预览。诱饵 PIN 会进入外观相同但没有真实数据的空白页。关闭「启用隐私记忆」会同时清除隐私 PIN（应用锁仍开启时保留）。"
            }
        }
        if *ask_clear.read() {
            div { class: "guard-scrim", onclick: move |_| ask_clear.set(false) }
            div { class: "confirm-dialog",
                h3 { "关闭隐私密码" }
                p { "清除 PIN 后会同时关闭隐私记忆，隐私内容将重新隐藏且无法进入隐私空间。确定继续？" }
                div { class: "confirm-actions",
                    button { class: "btn secondary", onclick: move |_| ask_clear.set(false), "取消" }
                    button {
                        class: "btn danger",
                        onclick: move |_| {
                            crate::prefs::clear_pin();
                            ask_clear.set(false);
                            bump_tick(tick);
                        },
                        "关闭"
                    }
                }
            }
        }
        if mode != SHEET_NONE {
            PinSheet {
                title: sheet_title,
                description: sheet_desc,
                confirm_text: sheet_cta,
                error: sheet_error,
                on_submit: move |value: String| {
                    let mode_now = *sheet.read();
                    match submit_privacy_pin(mode_now, &value) {
                        Ok(()) => {
                            sheet_error.set(None);
                            sheet.set(SHEET_NONE);
                            bump_tick(tick);
                        }
                        Err(e) => sheet_error.set(Some(e)),
                    }
                },
                on_dismiss: move |_| {
                    sheet_error.set(None);
                    sheet.set(SHEET_NONE);
                },
            }
        }
    }
}

/// 独立隐私空间：诱饵 PIN 进入空视图，真实 PIN 解锁后才显示隐私条目。
#[component]
pub fn PrivacySpacePage(
    store: Store,
    on_back: EventHandler<()>,
    on_open: EventHandler<pronto_core::model::Memory>,
) -> Element {
    let mut pin = use_signal(String::new);
    let mut status = use_signal(|| String::new());
    let mut tick = use_signal(|| 0u32);
    let _ = *tick.read();
    let decoy = crate::prefs::privacy_decoy_mode();
    let unlocked = crate::prefs::privacy_unlocked();
    let items: Vec<pronto_core::model::Memory> = if unlocked {
        store.list().into_iter().filter(|m| m.privacy).collect()
    } else {
        Vec::new()
    };

    rsx! {
        SettingsSubPage {
            title: "隐私空间",
            subtitle: Some("独立密码保护，不会与普通记忆一起显示"),
            on_back: on_back,
            if decoy {
                div { class: "empty-state",
                    div { class: "empty-icon", {icons::icon("lock")} }
                    h2 { class: "t-lg", "暂无隐私记忆" }
                    p { class: "t-body", "这里还没有可显示的内容。" }
                }
            } else if !unlocked {
                SetGroup { title: "验证隐私 PIN",
                    p { class: "detail-content", "解锁只对当前进程有效；锁屏或切后台后按设置自动重新验证。" }
                    input {
                        class: "dialog-input",
                        r#type: "password",
                        inputmode: "numeric",
                        placeholder: "隐私 PIN",
                        value: "{pin}",
                        oninput: move |e| pin.set(e.value()),
                    }
                    button {
                        class: "btn primary",
                        style: "margin-top:10px",
                        onclick: move |_| {
                            let cur = crate::prefs::get();
                            let input = pin.read().clone();
                            if cur.verify_decoy_pin(&input) {
                                crate::prefs::set_privacy_decoy_mode(true);
                                status.set(String::new());
                            } else if cur.verify_pin(&input) {
                                crate::prefs::set_privacy_unlocked(true);
                                crate::secure::set_secure(true);
                                status.set(String::new());
                            } else {
                                status.set("PIN 不正确".into());
                            }
                            let v = *tick.read() + 1;
                            tick.set(v);
                        },
                        "解锁"
                    }
                    if !status.read().is_empty() {
                        p { class: "detail-content", style: "color:var(--sg-danger)", "{status}" }
                    }
                }
            } else {
                if items.is_empty() {
                    div { class: "empty-state",
                        div { class: "empty-icon", {icons::icon("lock")} }
                        h2 { class: "t-lg", "暂无隐私记忆" }
                        p { class: "t-body", "在记忆详情里标记为隐私后，会出现在这里。" }
                    }
                } else {
                    div { class: "set-card",
                        for memory in items {
                            button {
                                class: "set-row",
                                onclick: {
                                    let memory = memory.clone();
                                    move |_| on_open.call(memory.clone())
                                },
                                span {
                                    class: "set-title",
                                    {
                                        let title = if memory.title.trim().is_empty() {
                                            memory.content.chars().take(30).collect::<String>()
                                        } else {
                                            memory.title.clone()
                                        };
                                        title
                                    }
                                }
                                span { class: "chev", {icons::icon("chevron")} }
                            }
                        }
                    }
                }
            }
        }
    }
}

/// 应用锁设置（写入 app-rs SharedPreferences，经 JNI）。
#[component]
pub fn AppLockPage(on_back: EventHandler<()>) -> Element {
    let mut status = use_signal(|| String::new());
    let mut sheet = use_signal(|| false);
    let mut sheet_error = use_signal(|| Option::<String>::None);
    let mut tick = use_signal(|| 0u32);
    let p = crate::prefs::get();
    let _ = *tick.read();
    let app_lock_on = p.app_lock_on;
    let biometric = p.app_lock_biometric;
    let bump = {
        move || {
            let next = *tick.read() + 1;
            tick.set(next);
        }
    };

    rsx! {
        SettingsSubPage {
            title: "应用锁",
            subtitle: Some("启动拾光时验证 PIN，保护你的记忆"),
            on_back: on_back,
            SetGroup { title: "",
                SetLink {
                    label: "设置应用锁 PIN",
                    note: Some(
                        if app_lock_on {
                            "已开启 · 修改后立即生效".to_string()
                        } else {
                            "4–12 位数字".to_string()
                        },
                    ),
                    on_click: move |_| {
                        sheet_error.set(None);
                        sheet.set(true);
                    },
                }
                div { class: "set-div" }
                SetSwitch {
                    label: "使用指纹 / 面容",
                    note: if app_lock_on {
                        Some("PIN 验证失败时可用生物识别兜底")
                    } else {
                        Some("需先开启应用锁")
                    },
                    checked: biometric,
                    disabled: !app_lock_on,
                    on_toggle: {
                        let mut bump = bump.clone();
                        move || {
                            let next = !crate::prefs::get().app_lock_biometric;
                            crate::prefs::update(|x| x.app_lock_biometric = next);
                            let file = if next {
                                "app_lock_biometric_enable"
                            } else {
                                "app_lock_biometric_disable"
                            };
                            let _ = std::fs::write(pronto_core::paths::file(file), "1");
                            bump();
                        }
                    },
                }
                div { class: "set-div" }
                SetActionRow {
                    label: "立即验证生物识别",
                    on_click: {
                        let mut status = status;
                        move |_| {
                            let _ = std::fs::write(
                                pronto_core::paths::file("app_lock_prompt_biometric"),
                                "1",
                            );
                            status.set("已请求生物识别；回到前台后显示系统验证，失败可用 PIN 兜底".into());
                        }
                    },
                }
            }
            p { class: "set-hint", "PIN 在 app-rs 私有目录中以 PBKDF2 加盐哈希保存；生物识别命令在下一次窗口聚焦时由 Android 壳处理。" }
            if app_lock_on {
                SetGroup { title: "",
                    SetActionRow {
                        label: "关闭应用锁",
                        danger: true,
                        on_click: {
                            let mut status = status;
                            let mut bump = bump.clone();
                            move |_| {
                                if disable_app_lock() {
                                    crate::prefs::update(|x| x.app_lock_on = false);
                                    status.set("已关闭应用锁".into());
                                } else {
                                    status.set("关闭失败".into());
                                }
                                bump();
                            }
                        },
                    }
                }
            }
            if !status.read().is_empty() {
                p { class: "set-hint", "{status}" }
            }
            SetInfoCard {
                span { "应用锁仅作用于 Rust 版（app-rs）；已开启时每次冷启动都会要求验证。" }
            }
        }
    }
}

/// 经 JNI 写 app-rs AppLockRs（桌面返回 false）。
fn set_app_lock_pin(pin: &str) -> bool {
    #[cfg(target_os = "android")]
    {
        // 由 MainActivity 提供的静态回调不可用时：直接写文件约定，Kotlin 同步
        // 这里走 loadDeepLink 同类 JNI 反向——Kotlin 主动读不行。
        // 采用：写入 files/app_lock_pin，MainActivity 聚焦时导入。
        let path = pronto_core::paths::file("app_lock_pin");
        std::fs::write(path, pin).is_ok()
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = pin;
        false
    }
}

fn disable_app_lock() -> bool {
    #[cfg(target_os = "android")]
    {
        let path = pronto_core::paths::file("app_lock_disable");
        std::fs::write(path, "1").is_ok()
    }
    #[cfg(not(target_os = "android"))]
    {
        false
    }
}

/// 通过文件协议让 Android 壳启停 MCP 前台服务（下一次窗口聚焦消费）。
fn set_mcp_service_command(enabled: bool) {
    let file = if enabled { "mcp_service_enable" } else { "mcp_service_disable" };
    let _ = std::fs::write(pronto_core::paths::file(file), "1");
}

/// 按当前保存的偏好与令牌确保 MCP 服务及写入器已就绪（供设置页、冷启动与 Android 前台服务 sticky 重建共用）。
pub fn ensure_mcp_running_from_prefs(store: &Store, token_override: Option<&str>) -> Result<u16, String> {
    let cfg = crate::prefs::get();
    let bind = if cfg.mcp_allow_lan {
        "0.0.0.0"
    } else {
        "127.0.0.1"
    };
    let visible: Vec<pronto_core::model::Memory> = store
        .list()
        .into_iter()
        .filter(|m| !m.privacy && !m.archived && m.deleted_at.is_none())
        .collect();
    pronto_core::mcp::set_snapshot(visible);
    let writer_store = store.clone();
    pronto_core::mcp::set_memory_writer(move |memory| {
        let mut next = memory.clone();
        next.source = "agent".into();
        next.privacy = false;
        next.archived = false;
        next.deleted_at = None;
        let saved = writer_store.insert_checked(next)?;
        pronto_core::mcp::set_snapshot(
            writer_store
                .list()
                .into_iter()
                .filter(|m| !m.privacy && !m.archived && m.deleted_at.is_none())
                .collect(),
        );
        Ok(saved.id)
    });
    if pronto_core::mcp::is_running() {
        return Ok(cfg.mcp_port());
    }
    let token = match token_override {
        Some(t) if !t.trim().is_empty() => t.trim().to_string(),
        _ => pronto_core::mcp::load_or_create_token(),
    };
    pronto_core::mcp::start_on(bind, cfg.mcp_port(), &token).map_err(|e| format!("{e:?}"))
}

/// 启动 MCP，并安装「可见集快照 + 可靠写命令桥」。
fn start_mcp_service(
    store: &Store,
    token: &str,
    running: &mut Signal<bool>,
    running_port: &mut Signal<u16>,
    status: &mut Signal<String>,
) {
    let cfg = crate::prefs::get();
    let bind = if cfg.mcp_allow_lan {
        "0.0.0.0"
    } else {
        "127.0.0.1"
    };
    match ensure_mcp_running_from_prefs(store, Some(token)) {
        Ok(port) => {
            crate::prefs::update(|x| x.mcp_enabled = true);
            set_mcp_service_command(true);
            running_port.set(port);
            running.set(true);
            status.set(format!(
                "MCP 已启动 {bind}:{port}/mcp · 可见快照 {} 条 · memory_save 已接写命令桥",
                pronto_core::mcp::snapshot_count()
            ));
        }
        Err(e) => {
            crate::prefs::update(|x| x.mcp_enabled = false);
            status.set(format!("MCP 启动失败：{e}"));
        }
    }
}

/// AI 功能：状态条 + 分组开关 + MCP 展开行 + 「AI 模型管理」子视图（对齐 Kotlin AiSettingsScreen）。
#[component]
pub fn AiPage(on_back: EventHandler<()>) -> Element {
    let store = global().clone();
    let prefs_now = crate::prefs::get();
    let mut status = use_signal(|| String::new());
    let mut running = use_signal(|| pronto_core::mcp::is_running());
    let mut running_port = use_signal(|| prefs_now.mcp_port());
    let mut base = use_signal(|| pronto_core::llm::load_config().base_url);
    let mut key = use_signal(|| pronto_core::llm::load_config().api_key);
    let mut model = use_signal(|| pronto_core::llm::load_config().model);
    let mut token = use_signal(|| pronto_core::mcp::load_or_create_token());
    let mut port_text = use_signal(|| prefs_now.mcp_port().to_string());
    let mut tick = use_signal(|| 0u32);
    let mut sub = use_signal(|| false);
    let p = crate::prefs::get();
    let _ = *tick.read();

    let configured = !base.read().trim().is_empty() && !key.read().trim().is_empty();
    let model_name = {
        let m = model.read().trim().to_string();
        if m.is_empty() {
            "默认".to_string()
        } else {
            m
        }
    };
    let running_now = *running.read();
    let status_text = if running_now {
        format!("运行中 · 端口 {}", *running_port.read())
    } else {
        "未运行".to_string()
    };
    let status_dot = format!(
        "width:8px;height:8px;border-radius:999px;flex:0 0 auto;background:{}",
        if running_now { "var(--sg-on)" } else { "var(--sg-on-3)" }
    );
    let status_icon = format!(
        "width:20px;height:20px;flex:0 0 auto;display:grid;place-items:center;color:{}",
        if configured { "var(--sg-on)" } else { "var(--sg-on-3)" }
    );
    let lan_note: &'static str = if p.mcp_allow_lan {
        "监听 0.0.0.0，同一局域网可访问"
    } else {
        "默认只监听 127.0.0.1"
    };
    let host = if p.mcp_allow_lan {
        pronto_core::mcp::local_ipv4().unwrap_or_else(|| "127.0.0.1".into())
    } else {
        "127.0.0.1".to_string()
    };
    let addr_text = format!(
        "本机地址：http://{}:{}/mcp · 协议：Streamable HTTP · 2025-11-25 / 2025-06-18",
        host,
        *running_port.read()
    );

    let mut save_llm = {
        let mut status = status;
        move || {
            let cfg = pronto_core::llm::LlmConfig {
                base_url: base.read().trim().to_string(),
                api_key: key.read().trim().to_string(),
                model: model.read().trim().to_string(),
            };
            match pronto_core::llm::save_config(&cfg) {
                Ok(()) => status.set("LLM 配置已保存".into()),
                Err(e) => status.set(format!("保存失败：{e}")),
            }
        }
    };
    let mut bump = {
        move || {
            let next = *tick.read() + 1;
            tick.set(next);
        }
    };

    rsx! {
        if *sub.read() {
            SettingsSubPage {
                title: "AI 模型管理",
                on_back: move |_| sub.set(false),
                SetGroup { title: "接口配置",
                    div { class: "set-row set-field",
                        span { class: "field-label", "API 地址" }
                        input {
                            class: "dialog-input",
                            placeholder: "https://.../v1/chat/completions",
                            value: "{base}",
                            oninput: move |e| base.set(e.value()),
                            onchange: {
                                let mut save_llm = save_llm.clone();
                                move |_| save_llm()
                            },
                        }
                    }
                    div { class: "set-div" }
                    div { class: "set-row set-field",
                        span { class: "field-label", "API Key" }
                        input {
                            class: "dialog-input",
                            r#type: "password",
                            placeholder: "sk-...",
                            value: "{key}",
                            oninput: move |e| key.set(e.value()),
                            onchange: {
                                let mut save_llm = save_llm.clone();
                                move |_| save_llm()
                            },
                        }
                    }
                    div { class: "set-div" }
                    div { class: "set-row set-field",
                        span { class: "field-label", "模型名称" }
                        input {
                            class: "dialog-input",
                            placeholder: "gpt-4o-mini",
                            value: "{model}",
                            oninput: move |e| model.set(e.value()),
                            onchange: {
                                let mut save_llm = save_llm.clone();
                                move |_| save_llm()
                            },
                        }
                    }
                }
                p { class: "set-hint", "图片识别需要模型支持视觉输入（如 gpt-4o / qwen-vl-max）；纯文本模型只能看到文字。" }
                SetGroup { title: "对话模式",
                    SetSwitch {
                        label: "Agent 模式",
                        checked: p.agent_mode,
                        on_toggle: {
                            let mut bump = bump.clone();
                            move || {
                                let v = !crate::prefs::get().agent_mode;
                                crate::prefs::update(|x| x.agent_mode = v);
                                bump();
                            }
                        },
                    }
                }
                p { class: "set-hint", "开启后由 AI 规划并执行多步任务" }
                if !status.read().is_empty() {
                    p { class: "set-hint", "{status}" }
                }
            }
        } else {
            SettingsSubPage {
                title: "AI 功能",
                on_back: on_back,
                div { class: "set-card", style: "flex-direction:row;align-items:center;gap:10px;padding:12px 14px",
                    span { style: "{status_icon}", {if configured { icons::icon("checkcircle") } else { icons::icon("circle") }} }
                    span { class: "set-title", if configured { "AI 接口已就绪" } else { "尚未配置 AI 接口" } }
                }
                SetGroup { title: "AI 功能",
                    SetSwitch {
                        label: "启用 AI 功能",
                        checked: p.ai_enabled,
                        on_toggle: {
                            let mut bump = bump.clone();
                            move || {
                                let v = !crate::prefs::get().ai_enabled;
                                crate::prefs::update(|x| x.ai_enabled = v);
                                bump();
                            }
                        },
                    }
                    div { class: "set-div" }
                    SetLink {
                        label: "AI 模型管理",
                        note: Some(format!("当前模型方案：{model_name}")),
                        on_click: move |_| sub.set(true),
                    }
                }
                SetGroup { title: "体验配置",
                    SetSwitch {
                        label: "分析失败时自动重试",
                        checked: p.ai_retry,
                        on_toggle: {
                            let mut bump = bump.clone();
                            move || {
                                let v = !crate::prefs::get().ai_retry;
                                crate::prefs::update(|x| x.ai_retry = v);
                                bump();
                            }
                        },
                    }
                }
                p { class: "set-hint", "可能会消耗较多词元" }
                SetGroup { title: "",
                    SetSwitch {
                        label: "节省模式",
                        checked: p.ai_save_mode,
                        on_toggle: {
                            let mut bump = bump.clone();
                            move || {
                                let v = !crate::prefs::get().ai_save_mode;
                                crate::prefs::update(|x| x.ai_save_mode = v);
                                bump();
                            }
                        },
                    }
                }
                p { class: "set-hint", "降低识别的费用，识别精度可能会降低" }
                SetGroup { title: "实验性功能",
                    SetSwitch {
                        label: "MCP Server",
                        checked: p.mcp_enabled,
                        on_toggle: {
                            let store = store.clone();
                            let mut running = running;
                            let mut running_port = running_port;
                            let mut status = status;
                            let mut bump = bump.clone();
                            move || {
                                if crate::prefs::get().mcp_enabled {
                                    pronto_core::mcp::stop();
                                    set_mcp_service_command(false);
                                    pronto_core::mcp::clear_memory_writer();
                                    crate::prefs::update(|x| x.mcp_enabled = false);
                                    running.set(false);
                                    status.set("MCP 已停止".into());
                                } else {
                                    let token_str = pronto_core::mcp::load_or_create_token();
                                    start_mcp_service(
                                        &store,
                                        &token_str,
                                        &mut running,
                                        &mut running_port,
                                        &mut status,
                                    );
                                }
                                bump();
                            }
                        },
                    }
                }
                p { class: "set-hint", "允许其他应用通过 MCP 协议访问拾光" }
                if p.mcp_enabled {
                    SetGroup { title: "",
                        div { class: "set-row", style: "cursor:default",
                            span { style: "{status_dot}" }
                            span { class: "set-row-main",
                                span { class: "set-title", "服务状态" }
                                span { class: "set-note", "{status_text}" }
                            }
                        }
                        div { class: "set-div" }
                        div { class: "set-row set-field",
                            span { class: "field-label", "端口" }
                            input {
                                class: "dialog-input",
                                r#type: "number",
                                min: "1024",
                                max: "65535",
                                value: "{port_text}",
                                oninput: {
                                    let mut port_text = port_text;
                                    move |e| {
                                        let raw = e.value();
                                        port_text.set(raw.clone());
                                        if let Ok(port) = raw.trim().parse::<u16>() {
                                            if (1024..=65535).contains(&port) {
                                                crate::prefs::update(|x| x.mcp_port = port);
                                            }
                                        }
                                    }
                                },
                            }
                        }
                        div { class: "set-div" }
                        div { class: "set-row set-field",
                            span { class: "field-label", "访问 Token" }
                            code { class: "dialog-input", style: "display:block;word-break:break-all", "{token}" }
                        }
                        div { class: "set-div" }
                        SetSwitch {
                            label: "允许局域网访问",
                            note: lan_note,
                            checked: p.mcp_allow_lan,
                            on_toggle: {
                                let store = store.clone();
                                let mut running = running;
                                let mut running_port = running_port;
                                let mut status = status;
                                let mut bump = bump.clone();
                                move || {
                                    let v = !crate::prefs::get().mcp_allow_lan;
                                    crate::prefs::update(|x| x.mcp_allow_lan = v);
                                    if crate::prefs::get().mcp_enabled {
                                        pronto_core::mcp::stop();
                                        pronto_core::mcp::clear_memory_writer();
                                        running.set(false);
                                        let token_str = pronto_core::mcp::load_or_create_token();
                                        start_mcp_service(
                                            &store,
                                            &token_str,
                                            &mut running,
                                            &mut running_port,
                                            &mut status,
                                        );
                                    }
                                    bump();
                                }
                            },
                        }
                        div { class: "set-div" }
                        SetActionRow {
                            label: "复制接入信息",
                            on_click: {
                                let token = token.clone();
                                let host = host.clone();
                                move |_| {
                                    let port = crate::prefs::get().mcp_port();
                                    let text = format!(
                                        "拾光 MCP\n地址：http://{host}:{port}/mcp\nToken：{}\n协议：Streamable HTTP · 2025-11-25 / 2025-06-18",
                                        token.read()
                                    );
                                    copy_text(&text);
                                }
                            },
                        }
                        div { class: "set-div" }
                        SetActionRow {
                            label: "测试 MCP 服务",
                            on_click: {
                                let token = token.clone();
                                let mut status = status;
                                move |_| {
                                    let port = crate::prefs::get().mcp_port();
                                    let token_value = token.read().clone();
                                    status.set("正在自测…".into());
                                    dioxus::prelude::spawn(async move {
                                        let result = tokio::task::spawn_blocking(move || {
                                            pronto_core::mcp::self_test(port, &token_value)
                                        })
                                        .await;
                                        match result {
                                            Ok(Ok(())) => status.set(
                                                "MCP 自测通过：health / initialize / tools".into(),
                                            ),
                                            Ok(Err(e)) => status.set(format!("MCP 自测失败：{e}")),
                                            Err(e) => status.set(format!("MCP 自测任务异常：{e}")),
                                        }
                                    });
                                }
                            },
                        }
                        div { class: "set-div" }
                        SetActionRow {
                            label: "重启 MCP 服务",
                            on_click: {
                                let store = store.clone();
                                let token = token.clone();
                                let mut running = running;
                                let mut running_port = running_port;
                                let mut status = status;
                                move |_| {
                                    pronto_core::mcp::stop();
                                    set_mcp_service_command(false);
                                    pronto_core::mcp::clear_memory_writer();
                                    running.set(false);
                                    let token_str = token.read().clone();
                                    start_mcp_service(
                                        &store,
                                        &token_str,
                                        &mut running,
                                        &mut running_port,
                                        &mut status,
                                    );
                                }
                            },
                        }
                        div { class: "set-div" }
                        SetActionRow {
                            label: "重新生成 Token",
                            on_click: {
                                let mut token = token;
                                let mut running = running;
                                let mut status = status;
                                move |_| {
                                    let fresh = pronto_core::mcp::reset_token();
                                    token.set(fresh);
                                    pronto_core::mcp::stop();
                                    set_mcp_service_command(false);
                                    pronto_core::mcp::clear_memory_writer();
                                    crate::prefs::update(|x| x.mcp_enabled = false);
                                    running.set(false);
                                    status.set("Token 已重置；MCP 已停止，请重新开启".into());
                                }
                            },
                        }
                    }
                    SetInfoCard {
                        span { "{addr_text}" }
                    }
                    if !status.read().is_empty() {
                        p { class: "set-hint", "{status}" }
                    }
                }
                SetGroup { title: "",
                    SetActionRow {
                        label: "恢复默认",
                        danger: true,
                        on_click: {
                            let mut running = running;
                            let mut status = status;
                            let mut port_text = port_text;
                            move |_| {
                                pronto_core::mcp::stop();
                                set_mcp_service_command(false);
                                pronto_core::mcp::clear_memory_writer();
                                crate::prefs::reset_ai_mcp();
                                running.set(false);
                                port_text.set("8711".into());
                                status.set("AI/MCP 开关已恢复默认；LLM 地址与密钥未改动".into());
                            }
                        },
                    }
                }
            }
        }
    }
}

/// 通过 WebView 剪贴板 API 复制文本；失败时退回 execCommand。
fn copy_text(text: &str) {
    let js_text = serde_json::to_string(text).unwrap_or_else(|_| "\"\"".into());
    let script = format!(
        "async function __sgCopy(){{try{{await navigator.clipboard.writeText({js_text});return true;}}catch(e){{const t=document.createElement('textarea');t.value={js_text};document.body.appendChild(t);t.select();const ok=document.execCommand('copy');t.remove();return ok;}}}} return __sgCopy();"
    );
    dioxus::prelude::spawn(async move {
        let _ = dioxus::document::eval(&script).await;
    });
}


/// 主题色：强调色逐行开关（从「显示与主题」拆出，对齐 Kotlin ThemeColorScreen）。
#[component]
pub fn ThemeColorPage(on_back: EventHandler<()>) -> Element {
    let mut tick = use_signal(|| 0u32);
    let p = crate::prefs::get();
    let _ = *tick.read();
    let mut bump = {
        move || {
            let next = {
                let v = tick.read();
                *v + 1
            };
            tick.set(next);
        }
    };
    rsx! {
        SettingsSubPage {
            title: "主题色",
            subtitle: Some("强调色会同时用在按钮、开关和选中态上"),
            on_back: on_back,
            SetGroup { title: "强调色",
                for (index, (key, label, hex)) in crate::prefs::THEME_COLORS.iter().copied().enumerate() {
                    if index > 0 {
                        div { class: "set-div" }
                    }
                    ColorSwitchRow {
                        label,
                        hex,
                        checked: (p.theme_color.is_empty() && key == "default") || p.theme_color == key,
                        on_toggle: {
                            let key = key.to_string();
                            let mut bump = bump.clone();
                            move || {
                                let current = crate::prefs::get().theme_color;
                                let active = (current.is_empty() && key == "default") || current == key;
                                let next = if active && key != "default" {
                                    "default".to_string()
                                } else {
                                    key.clone()
                                };
                                crate::prefs::update(|x| x.theme_color = next);
                                bump();
                            }
                        },
                    }
                }
            }
            p { class: "set-info", "同一时间只有一个强调色生效；关闭当前颜色会恢复默认橙，改动立即生效。" }
        }
    }
}

/// 自定义图标（对齐 Kotlin AppIconScreen）。
#[component]
pub fn AppIconPage(on_back: EventHandler<()>) -> Element {
    let mut tick = use_signal(|| 0u32);
    let p = crate::prefs::get();
    let _ = *tick.read();
    let mut bump = {
        move || {
            let next = {
                let v = tick.read();
                *v + 1
            };
            tick.set(next);
        }
    };
    rsx! {
        SettingsSubPage {
            title: "自定义图标",
            on_back: on_back,
                        SetGroup { title: "应用图标",
                SetChoiceRow {
                    label: "默认",
                    selected: p.app_icon_style == "default",
                    on_click: {
                        let mut bump = bump.clone();
                        move || {
                            crate::prefs::update(|x| x.app_icon_style = "default".to_string());
                            let _ = std::fs::write(pronto_core::paths::file("app_icon_style"), "default");
                            bump();
                        }
                    },
                }
                div { class: "set-div" }
                SetChoiceRow {
                    label: "玻璃",
                    selected: p.app_icon_style == "glass",
                    on_click: {
                        let mut bump = bump.clone();
                        move || {
                            crate::prefs::update(|x| x.app_icon_style = "glass".to_string());
                            let _ = std::fs::write(pronto_core::paths::file("app_icon_style"), "glass");
                            bump();
                        }
                    },
                }
                div { class: "set-div" }
                SetChoiceRow {
                    label: "单色",
                    selected: p.app_icon_style == "mono",
                    on_click: {
                        let mut bump = bump.clone();
                        move || {
                            crate::prefs::update(|x| x.app_icon_style = "mono".to_string());
                            let _ = std::fs::write(pronto_core::paths::file("app_icon_style"), "mono");
                            bump();
                        }
                    },
                }
                p { class: "detail-content", "切换后回到前台生效；部分桌面需要重新拖动图标才能刷新。" }
            }
            p { class: "set-info", "图标样式只影响桌面入口，不影响应用内部。返回桌面后可能需要重新拖动图标才会刷新。" }
        }
    }
}

/// 自定义底栏（对齐 Kotlin TabOrderScreen）：功能开关 + 排序 + 快捷功能。
fn tab_name(key: &str) -> &'static str {
    match key {
        "groups" => "分组",
        "reminders" => "提醒事项",
        _ => "记忆",
    }
}

fn tab_icon(key: &str) -> &'static str {
    match key {
        "groups" => "folder",
        "reminders" => "event",
        _ => "doc",
    }
}

#[component]
pub fn TabOrderPage(on_back: EventHandler<()>) -> Element {
    let mut tick = use_signal(|| 0u32);
    let p = crate::prefs::get();
    let _ = *tick.read();
    let mut bump = {
        move || {
            let next = {
                let v = tick.read();
                *v + 1
            };
            tick.set(next);
        }
    };
    let tabs = p.bottom_tabs();
    let has_reminders = tabs.iter().any(|x| *x == "reminders");
    rsx! {
        SettingsSubPage {
            title: "自定义底栏",
            subtitle: Some("至少保留一个页签；顺序与显示项会保存"),
            on_back: on_back,
            SetGroup { title: "功能开关",
                SetSwitch {
                    label: "显示提醒事项",
                    note: Some("关闭后底栏隐藏提醒事项页签"),
                    checked: has_reminders,
                    on_toggle: {
                        let mut bump = bump.clone();
                        move || {
                            let mut list = crate::prefs::get().bottom_tabs();
                            if let Some(pos) = list.iter().position(|x| *x == "reminders") {
                                if list.len() > 1 {
                                    list.remove(pos);
                                }
                            } else {
                                list.push("reminders");
                            }
                            let stored: Vec<String> = list.into_iter().map(str::to_string).collect();
                            crate::prefs::update(|x| x.bottom_tabs = stored);
                            bump();
                        }
                    },
                }
            }
            p { class: "set-hint", "关闭后将隐藏底栏中的提醒事项标签页。" }
            SetGroup { title: "底栏排序",
                for (index, key) in tabs.iter().copied().enumerate() {
                    if index > 0 {
                        div { class: "set-div" }
                    }
                    div { class: "set-row order-item",
                        span { class: "order-icon", {icons::icon(tab_icon(key))} }
                        span { class: "set-row-main",
                            span { class: "set-title", "{tab_name(key)}" }
                            if index == 0 {
                                span { class: "set-note", "默认启动页" }
                            }
                        }
                        button {
                            class: "order-arrow",
                            disabled: index == 0,
                            aria_label: "上移",
                            onclick: {
                                let mut bump = bump.clone();
                                move |_| {
                                    let mut list = crate::prefs::get().bottom_tabs();
                                    if let Some(pos) = list.iter().position(|x| *x == key) {
                                        if pos > 0 {
                                            list.swap(pos, pos - 1);
                                        }
                                    }
                                    let stored: Vec<String> = list.into_iter().map(str::to_string).collect();
                                    crate::prefs::update(|x| x.bottom_tabs = stored);
                                    bump();
                                }
                            },
                            "↑"
                        }
                        button {
                            class: "order-arrow",
                            disabled: index + 1 >= tabs.len(),
                            aria_label: "下移",
                            onclick: {
                                let mut bump = bump.clone();
                                move |_| {
                                    let mut list = crate::prefs::get().bottom_tabs();
                                    if let Some(pos) = list.iter().position(|x| *x == key) {
                                        if pos + 1 < list.len() {
                                            list.swap(pos, pos + 1);
                                        }
                                    }
                                    let stored: Vec<String> = list.into_iter().map(str::to_string).collect();
                                    crate::prefs::update(|x| x.bottom_tabs = stored);
                                    bump();
                                }
                            },
                            "↓"
                        }
                    }
                }
            }
            p { class: "set-hint", "用上下箭头调整顺序；排在第一位的页签会作为启动页。" }
            SetGroup { title: "快捷功能",
                for (index, (key, label)) in [("new", "新建记忆"), ("timeline", "时间轴"), ("search", "全局搜索")].into_iter().enumerate() {
                    if index > 0 {
                        div { class: "set-div" }
                    }
                    SetSwitch {
                        label: label,
                        checked: p.quick_features().iter().any(|x| *x == key),
                        on_toggle: {
                            let mut bump = bump.clone();
                            move || {
                                let mut values = crate::prefs::get().quick_features();
                                if let Some(pos) = values.iter().position(|x| *x == key) {
                                    values.remove(pos);
                                } else {
                                    values.push(key);
                                }
                                let stored: Vec<String> = values.into_iter().map(str::to_string).collect();
                                crate::prefs::update(|x| {
                                    x.quick_features = stored;
                                    x.quick_features_configured = true;
                                });
                                bump();
                            }
                        },
                    }
                }
            }
            p { class: "set-hint", "选中的入口会出现在主页「更多」菜单里。" }
        }
    }
}

/// 时间轴设置：控制时间轴页展示哪些内容、卡片是否带图，并可从这里打开时间轴。
#[component]
pub fn TimelineSettingsPage(
    on_back: EventHandler<()>,
    on_open_timeline: EventHandler<()>,
) -> Element {
    let mut tick = use_signal(|| 0u32);
    let p = crate::prefs::get();
    let _ = *tick.read();
    let mut bump = {
        move || {
            let next = {
                let v = tick.read();
                *v + 1
            };
            tick.set(next);
        }
    };

    rsx! {
        SettingsSubPage {
            title: "时间轴",
            subtitle: "调整时间轴里展示的内容与卡片样式",
            on_back: on_back,
            SetGroup { title: "内容",
                SetSwitch {
                    label: "年度回顾",
                    note: Some("顶部展示当年记忆条数、图片数与记录天数"),
                    checked: p.timeline_year_review,
                    on_toggle: {
                        let mut bump = bump.clone();
                        move || {
                            crate::prefs::update(|x| x.timeline_year_review = !x.timeline_year_review);
                            bump();
                        }
                    },
                }
                div { class: "set-div" }
                SetSwitch {
                    label: "那年今日",
                    note: Some("展示往年同一天写下的记忆"),
                    checked: p.timeline_on_this_day,
                    on_toggle: {
                        let mut bump = bump.clone();
                        move || {
                            crate::prefs::update(|x| x.timeline_on_this_day = !x.timeline_on_this_day);
                            bump();
                        }
                    },
                }
            }
            SetGroup { title: "卡片",
                SetSwitch {
                    label: "显示图片",
                    note: Some("在卡片右侧展示第一张图片"),
                    checked: p.timeline_images,
                    on_toggle: {
                        let mut bump = bump.clone();
                        move || {
                            crate::prefs::update(|x| x.timeline_images = !x.timeline_images);
                            bump();
                        }
                    },
                }
            }
            SetGroup { title: "",
                SetLink {
                    label: "查看时间轴",
                    note: Some("按月份回看全部记忆".to_string()),
                    on_click: on_open_timeline,
                }
            }
        }
    }
}
