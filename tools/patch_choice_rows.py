# -*- coding: utf-8 -*-
"""设置页：单选组（外观/材质/图标）改为 Kotlin 风格的选择行（右侧对勾）。"""
import io

SETTINGS = "rust/crates/pronto-ui/src/settings.rs"
THEME = "rust/crates/pronto-ui/src/theme.rs"

s = io.open(SETTINGS, encoding="utf-8").read()
t = io.open(THEME, encoding="utf-8").read()

# 1) 选择行组件
anchor = '''/// 设置分组（Kotlin `SettingsGroup`）：灰标在**卡外**，白卡在下方；空标题只渲染卡片。'''
assert anchor in s
choice = '''/// 选择行（Kotlin `SgSettingsChoiceRow`）：选中时右侧显示强调色对勾。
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

'''
s = s.replace(anchor, choice + anchor, 1)

# 2) 外观组：按钮 → 选择行
start = s.index('            SetGroup { title: "外观",')
end = s.index('            SetGroup { title: "材质与动效",')
appearance = '''            SetGroup { title: "外观",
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
'''
s = s[:start] + appearance + s[end:]

# 3) 材质组：三按钮 → 三选择行（保留后面的开关）
m_start = s.index('            SetGroup { title: "材质与动效",')
m_body = s[m_start:]
old_buttons_end = m_body.index('                SetSwitch {\n                    label: "顶栏模糊",')
tail = m_body[old_buttons_end:]
material = '''            SetGroup { title: "材质与动效",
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
'''
s = s[:m_start] + material + tail

# 4) 图标页：cat-pill → 选择行
i_start = s.index('            SetGroup { title: "应用图标",')
i_end = s.index('            p { class: "set-info", "图标样式只影响桌面入口')
icon_new = '''            SetGroup { title: "应用图标",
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
'''
s = s[:i_start] + icon_new + s[i_end:]

# 5) CSS：选择行对勾
css_anchor = '  .set-row:active { background: color-mix(in srgb, var(--sg-on) 4%, transparent); }'
assert css_anchor in t
t = t.replace(css_anchor, css_anchor + '''
  .set-row .set-check { margin-left: auto; display: grid; place-items: center; color: var(--sg-accent-text); }
  .set-row .set-check .ic { width: 20px; height: 20px; }''', 1)

io.open(SETTINGS, "w", encoding="utf-8", newline="").write(s)
io.open(THEME, "w", encoding="utf-8", newline="").write(t)
print("patched choice rows")
