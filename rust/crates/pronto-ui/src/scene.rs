//! 记忆页背景：与 Kotlin 版 `MemoryBackgrounds` 同一套 id 与素材。
//!
//! id 形态（与 Kotlin 完全一致）：
//! - `gradient`：默认，沿用主题渐变，不输出任何覆盖
//! - `graphite` / `console` / `night` / `dawn`：Kotlin 的内置暗色渐变场景（本版暂缺，回落到主题渐变）
//! - `solid:<key>`：纯色（cream / sky / sage / blush）
//! - `scene:<key>`：实拍壁纸（cloudsea / ocean / dune），素材直接从 Kotlin APK 的
//!   `assets/backgrounds/*.jpg` 拷来，编进二进制后按需转 data URL
//! - `file:<path>`：用户自选图片（走 `pronto_core::image` 的 data URL 通道）
//!
//! 只输出 `.app{...}` 覆盖，不碰其它样式。

use std::sync::OnceLock;

use dioxus::prelude::*;

/// 实拍壁纸（与 `app/src/main/assets/backgrounds/` 同源，1080×1920）。
static CLOUDSEA: &[u8] = include_bytes!("../assets/backgrounds/bg_cloudsea_v3.jpg");
static OCEAN: &[u8] = include_bytes!("../assets/backgrounds/bg_ocean_v3.jpg");
static DUNE: &[u8] = include_bytes!("../assets/backgrounds/bg_dune_v3.jpg");

/// 背景 id 的展示名（选择器用）。
pub const OPTIONS: &[(&str, &str)] = &[
    ("gradient", "默认"),
    ("scene:cloudsea", "云海"),
    ("scene:ocean", "海面"),
    ("scene:dune", "沙丘"),
    ("solid:cream", "奶油"),
    ("solid:sky", "天蓝"),
    ("solid:sage", "豆沙绿"),
    ("solid:blush", "绯粉"),
];

fn scene_bytes(key: &str) -> Option<&'static [u8]> {
    match key {
        "cloudsea" => Some(CLOUDSEA),
        "ocean" => Some(OCEAN),
        "dune" => Some(DUNE),
        _ => None,
    }
}

fn scene_data_url(key: &str) -> Option<&'static str> {
    static CLOUDSEA_URL: OnceLock<String> = OnceLock::new();
    static OCEAN_URL: OnceLock<String> = OnceLock::new();
    static DUNE_URL: OnceLock<String> = OnceLock::new();
    let slot = match key {
        "cloudsea" => &CLOUDSEA_URL,
        "ocean" => &OCEAN_URL,
        "dune" => &DUNE_URL,
        _ => return None,
    };
    Some(slot.get_or_init(|| {
        let bytes = scene_bytes(key).unwrap_or(&[]);
        format!(
            "data:image/jpeg;base64,{}",
            pronto_core::webdav::base64_encode(bytes)
        )
    }))
}

/// 纯色 id → (浅色, 深色)。
fn solid_colors(key: &str) -> Option<(&'static str, &'static str)> {
    match key {
        "cream" => Some(("#F8F2E7", "#1C1913")),
        "sky" => Some(("#E3EEF9", "#0E1622")),
        "sage" => Some(("#E8F0E6", "#121812")),
        "blush" => Some(("#F9E9E6", "#1D1311")),
        _ => None,
    }
}

/// 依据背景 id 生成 `.app{...}` 覆盖样式；`gradient` 或未知 id 返回空串。
pub fn css_for(id: &str, dark: bool) -> String {
    css_for_with_blur(id, dark, true)
}

/// 与 [`css_for`] 相同，但可关闭照片背景模糊（P3 个性化）。
pub fn css_for_with_blur(id: &str, dark: bool, blur: bool) -> String {
    let id = id.trim();
    if id.is_empty() || id == "gradient" {
        return String::new();
    }
    if let Some(key) = id.strip_prefix("scene:") {
        if let Some(url) = scene_data_url(key) {
            if blur {
                return format!(
                    ".app.memory-bg{{isolation:isolate;overflow-x:clip;background-image:linear-gradient(180deg,rgba(0,0,0,.10),rgba(0,0,0,.24));background-size:cover;}}\n\
                     .app.memory-bg::before{{content:\"\";position:absolute;inset:-14px;z-index:-1;pointer-events:none;background-image:url(\"{url}\");background-size:cover;background-position:center;filter:blur(12px);transform:scale(1.05);}}\n\
"
                );
            }
            return format!(
                ".app.memory-bg{{background-image:url(\"{url}\");background-size:100% 100%;\
                 background-position:center;background-repeat:no-repeat;}}\n"
            );
        }
        return String::new();
    }
    if let Some(key) = id.strip_prefix("solid:") {
        if let Some((light, night)) = solid_colors(key) {
            let hex = if dark { night } else { light };
            return format!(
                ".app.memory-bg{{background-image:none;background-color:{hex};background-size:auto;}}\n"
            );
        }
        return String::new();
    }
    String::new()
}

/// 选择器里的当前项展示名。
pub fn name_of(id: &str) -> &'static str {
    let id = id.trim();
    if id.is_empty() {
        return "默认";
    }
    if id.starts_with("file:") {
        return "自定义图片";
    }
    OPTIONS
        .iter()
        .find(|(key, _)| *key == id)
        .map(|(_, name)| *name)
        .unwrap_or("默认")
}

/// 选择器缩略图的 CSS 背景：渐变用主题近似色，纯色用色值，实拍/自定义图用 data URL。
pub fn preview_css(id: &str, dark: bool) -> String {
    let id = id.trim();
    if id.is_empty() || id == "gradient" {
        return if dark {
            "background:linear-gradient(168deg,#17181b,#101114 46%,#0a0b0d);".to_string()
        } else {
            "background:linear-gradient(168deg,#f7f7f4,#eeece6 46%,#e5e2da);".to_string()
        };
    }
    if let Some(key) = id.strip_prefix("scene:") {
        if let Some(url) = scene_data_url(key) {
            return format!(
                "background-image:url(\"{url}\");background-size:cover;background-position:center;"
            );
        }
    }
    if let Some(key) = id.strip_prefix("solid:") {
        if let Some((light, night)) = solid_colors(key) {
            let hex = if dark { night } else { light };
            return format!("background-color:{hex};");
        }
    }
    if let Some(path) = id.strip_prefix("file:") {
        let path = path.trim();
        if !path.is_empty() {
            if let Ok(url) =
                pronto_core::image::data_url_cached(path, pronto_core::image::MAX_IMAGE_BYTES)
            {
                return format!(
                    "background-image:url(\"{url}\");background-size:cover;background-position:center;"
                );
            }
        }
    }
    preview_css("gradient", dark)
}

/// 渲染背景选择器：缩略图网格，选中项加描边与对勾。
#[component]
pub fn BackgroundPicker(current: String, on_pick: EventHandler<String>) -> Element {
    let dark = matches!(
        crate::prefs::get().theme_mode(),
        crate::prefs::ThemeMode::Dark
    );
    rsx! {
        div { class: "bg-grid",
            if current.starts_with("file:") {
                div { class: "bg-tile", "data-selected": "true",
                    div { class: "bg-thumb", style: preview_css(&current, dark) }
                    span { class: "bg-name", "自定义" }
                    span { class: "bg-check", {crate::icons::icon("check")} }
                }
            }
            for (id, name) in OPTIONS.iter().copied() {
                button {
                    class: "bg-tile",
                    "data-selected": if current == id { "true" } else { "false" },
                    onclick: move |_| on_pick.call(id.to_string()),
                    div { class: "bg-thumb", style: preview_css(id, dark) }
                    span { class: "bg-name", "{name}" }
                    if current == id {
                        span { class: "bg-check", {crate::icons::icon("check")} }
                    }
                }
            }
        }
    }
}
