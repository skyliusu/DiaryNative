//! P3 通知记忆设置页。
//!
//! 配置独立保存在 `filesDir/notification_memory.json`，与 Kotlin
//! `NotificationMemoryService` 共用 camelCase JSON 契约。通知读取、授权与命令入队
//! 由 Android 壳完成；本页只编辑规则，不直接读取通知或写入 Room。

use dioxus::prelude::*;
use serde::{Deserialize, Serialize};

use crate::settings::SettingsSubPage;

pub const NOTIFICATION_MEMORY_FILE: &str = "notification_memory.json";
pub const DEFAULT_KEYWORDS: &str = "提醒,待办,截止,会议,预约,日程,快递,订单,账单,付款,通知";

/// 通知记忆独立空间标记（store 中过滤主页混排用）。
pub const SEPARATE_SPACE_TAG: &str = "space:notification";

/// 与 Kotlin `NotificationMemoryService.NotificationMemoryConfig` 一一对应。
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default, rename_all = "camelCase")]
pub struct NotificationMemoryConfig {
    pub enabled: bool,
    pub separate_space: bool,
    /// 逗号（或换行）分隔的应用包名；空 = 全部应用。
    pub apps: String,
    /// 逗号（或换行）分隔的关键词；空 = 使用 [`DEFAULT_KEYWORDS`]。
    pub keywords: String,
}

/// 从应用私有文件读取规则。文件不存在或损坏时使用安全的默认值（功能关闭）。
pub fn load_config() -> NotificationMemoryConfig {
    std::fs::read_to_string(pronto_core::paths::file(NOTIFICATION_MEMORY_FILE))
        .ok()
        .and_then(|raw| serde_json::from_str(&raw).ok())
        .unwrap_or_default()
}

/// 保存规则；错误由设置页展示，不把部分配置静默当成已保存。
pub fn save_config(config: &NotificationMemoryConfig) -> Result<(), String> {
    let json = serde_json::to_vec_pretty(config)
        .map_err(|error| format!("通知记忆配置序列化失败：{error}"))?;
    std::fs::write(pronto_core::paths::file(NOTIFICATION_MEMORY_FILE), json)
        .map_err(|error| format!("通知记忆配置保存失败：{error}"))
}

fn persist(
    next: NotificationMemoryConfig,
    mut prefs: Signal<NotificationMemoryConfig>,
    mut error: Signal<String>,
) {
    // 即使落盘失败也保留本次输入，避免受控输入框把用户刚输入的内容弹回去。
    prefs.set(next.clone());
    match save_config(&next) {
        Ok(()) => error.set(String::new()),
        Err(message) => error.set(message),
    }
}

/// 通知记忆：总开关、独立空间标记、应用白名单与关键词规则。
#[component]
pub fn NotificationMemoryPage(on_back: EventHandler<()>) -> Element {
    let prefs = use_signal(load_config);
    let error = use_signal(String::new);
    let current = prefs.read().clone();

    rsx! {
        SettingsSubPage {
            title: "通知记忆",
            subtitle: Some("从通知里自动捕捉值得记住的内容"),
            on_back: on_back,
            div { class: "set-card",
                h3 { class: "section-title", "开关" }
                NotificationToggleRow {
                    label: "启用通知记忆",
                    note: "需要授予通知使用权，否则无法读取通知内容",
                    checked: current.enabled,
                    on_toggle: move || {
                        let mut next = prefs.read().clone();
                        next.enabled = !next.enabled;
                        persist(next, prefs, error);
                    },
                }
                div { class: "set-div" }
                NotificationToggleRow {
                    label: "独立空间存放",
                    note: "为捕获的通知添加独立空间标记，便于与手动记录分开",
                    checked: current.separate_space,
                    enabled: current.enabled,
                    on_toggle: move || {
                        let mut next = prefs.read().clone();
                        next.separate_space = !next.separate_space;
                        persist(next, prefs, error);
                    },
                }
                p { class: "detail-content", style: "margin-top:8px",
                    if current.enabled { "状态：已启用" } else { "状态：已关闭" }
                }
            }
            div { class: "set-card",
                h3 { class: "section-title", "授予通知使用权" }
                p { class: "detail-content",
                    "1. 打开 Android 系统「设置 → 通知 → 通知使用权」（部分设备在「应用设置」或「通知管理」中）。"
                }
                p { class: "detail-content", style: "margin-top:8px",
                    "2. 找到「拾光 / Pronto」并开启；返回应用后重新进入此页。是否已授权由 Android 系统管理。"
                }
            }
            div { class: "set-card",
                h3 { class: "section-title", "应用过滤" }
                p { class: "detail-content", "只记录白名单应用的通知；留空表示全部应用。" }
                input {
                    class: "dialog-input",
                    r#type: "text",
                    aria_label: "通知应用白名单",
                    placeholder: "用逗号分隔包名，例如：com.tencent.mm,com.alibaba.android.rimet",
                    value: "{current.apps}",
                    oninput: move |event| {
                        let mut next = prefs.read().clone();
                        next.apps = event.value();
                        persist(next, prefs, error);
                    },
                    style: "margin-top:10px",
                }
            }
            div { class: "set-card",
                h3 { class: "section-title", "关键词" }
                p { class: "detail-content", "通知标题或正文命中任意一个词即记录。" }
                input {
                    class: "dialog-input",
                    r#type: "text",
                    aria_label: "通知关键词",
                    placeholder: "用逗号分隔，例如：快递,航班,会议",
                    value: "{current.keywords}",
                    oninput: move |event| {
                        let mut next = prefs.read().clone();
                        next.keywords = event.value();
                        persist(next, prefs, error);
                    },
                    style: "margin-top:10px",
                }
                p { class: "detail-content", style: "margin-top:8px",
                    "留空使用默认关键词：{DEFAULT_KEYWORDS}"
                }
            }
            p { class: "set-info",
                "通知记忆完全在本机处理，不会上传任何通知内容。只保存标题与正文，不保存图片、按钮或其他通知 extras。"
            }
            if !error.read().is_empty() {
                p { class: "set-info", style: "color:var(--sg-danger)", "{error}" }
            }
        }
    }
}

#[component]
fn NotificationToggleRow(
    label: &'static str,
    note: &'static str,
    checked: bool,
    #[props(default)] enabled: bool,
    on_toggle: EventHandler<()>,
) -> Element {
    rsx! {
        div { class: "set-row",
            span { class: "set-row-main",
                span { class: "set-title", "{label}" }
                span { class: "set-note", "{note}" }
            }
            button {
                class: "switch",
                r#type: "button",
                role: "switch",
                aria_label: "{label}",
                aria_checked: if checked { "true" } else { "false" },
                aria_disabled: if enabled { "false" } else { "true" },
                disabled: !enabled,
                onclick: move |_| on_toggle.call(()),
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn defaults_are_disabled_and_allow_all_apps() {
        let config = NotificationMemoryConfig::default();
        assert!(!config.enabled);
        assert!(!config.separate_space);
        assert!(config.apps.is_empty());
        assert!(config.keywords.is_empty());
    }

    #[test]
    fn json_contract_uses_camel_case() {
        let config = NotificationMemoryConfig {
            enabled: true,
            separate_space: true,
            apps: "com.example.app".into(),
            keywords: "会议,快递".into(),
        };
        let value = serde_json::to_value(config).expect("serialize");
        assert_eq!(value["enabled"], true);
        assert_eq!(value["separateSpace"], true);
        assert_eq!(value["apps"], "com.example.app");
        assert_eq!(value["keywords"], "会议,快递");
        assert!(value.get("separate_space").is_none());
    }

    #[test]
    fn partial_or_empty_json_uses_safe_defaults() {
        let config: NotificationMemoryConfig = serde_json::from_str("{}").expect("deserialize");
        assert_eq!(config, NotificationMemoryConfig::default());

        let config: NotificationMemoryConfig =
            serde_json::from_str(r#"{"enabled":true}"#).expect("deserialize");
        assert!(config.enabled);
        assert!(!config.separate_space);
    }
}
