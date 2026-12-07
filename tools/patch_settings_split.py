#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 PersonalizationPage 拆成 显示与主题 / 主题色 / 自定义图标 / 自定义底栏 四个二级页。"""
import io

SETTINGS = "rust/crates/pronto-ui/src/settings.rs"
LIB = "rust/crates/pronto-ui/src/lib.rs"

def read(p):
    with io.open(p, "r", encoding="utf-8") as f:
        return f.read()

def write(p, s):
    with io.open(p, "w", encoding="utf-8", newline="") as f:
        f.write(s)

src = read(SETTINGS)
lines = src.split("\n")

def idx(needle, start=0):
    for i in range(start, len(lines)):
        if needle in lines[i]:
            return i
    raise SystemExit("not found: " + needle)

color_start = idx('SetGroup { title: "强调色",')
icon_start = idx('SetGroup { title: "应用图标",')
appearance_start = idx('SetGroup { title: "外观",')
color_end = icon_start - 1
icon_end = appearance_start - 1
tabs_start = idx('SetGroup { title: "底栏与快捷功能",')
bg_start = idx('SetGroup { title: "记忆页背景",')
tabs_end = bg_start - 1

color_block = "\n".join(lines[color_start:color_end + 1])
icon_block = "\n".join(lines[icon_start:icon_end + 1])
tabs_block = "\n".join(lines[tabs_start:tabs_end + 1])

assert "强调色" in color_block and color_block.rstrip().endswith("}")
assert "应用图标" in icon_block and icon_block.rstrip().endswith("}")
assert "底栏与快捷功能" in tabs_block and tabs_block.rstrip().endswith("}")

icon_block_new = '''            SetGroup { title: "应用图标",
                p { class: "detail-content", "切换后回到前台生效；部分桌面需要重新拖动图标才能刷新。" }
                div { class: "cat-grid",
                    for (key, label) in [("default", "默认"), ("glass", "玻璃"), ("mono", "单色")] {
                        button {
                            class: "cat-pill",
                            "data-selected": if p.app_icon_style == key { "true" } else { "false" },
                            onclick: {
                                let mut bump = bump.clone();
                                move |_| {
                                    crate::prefs::update(|x| x.app_icon_style = key.to_string());
                                    let _ = std::fs::write(pronto_core::paths::file("app_icon_style"), key);
                                    bump();
                                }
                            },
                            span { "{label}" }
                        }
                    }
                }
            }'''

# 自下而上删除三个块，保证行号不漂移
lines = lines[:tabs_start] + lines[tabs_end + 1:]
lines = lines[:icon_start] + lines[icon_end + 1:]
lines = lines[:color_start] + lines[color_end + 1:]

src = "\n".join(lines)
src = src.replace('title: "个性化",', 'title: "显示与主题",', 1)
for gone in ('SetGroup { title: "强调色",', 'SetGroup { title: "应用图标",', 'SetGroup { title: "底栏与快捷功能",'):
    assert gone not in src, gone
assert 'SetGroup { title: "外观",' in src
assert 'SetGroup { title: "记忆页背景",' in src
assert 'title: "显示与主题"' in src

src = src.replace(
    "    NotificationMemory,\n}",
    "    NotificationMemory,\n    ThemeColor,\n    AppIcon,\n    TabOrder,\n}",
    1,
)
assert "    ThemeColor," in src

src = src.replace(
    '                SetLink { label: "显示与主题", on_click: move |_| on_navigate.call(SettingsTarget::Personalization) }',
    '                SetLink { label: "显示与主题", on_click: move |_| on_navigate.call(SettingsTarget::Personalization) }\n'
    '                        div { class: "set-div" }\n'
    '                SetLink { label: "主题色", on_click: move |_| on_navigate.call(SettingsTarget::ThemeColor) }\n'
    '                        div { class: "set-div" }\n'
    '                SetLink { label: "自定义图标", on_click: move |_| on_navigate.call(SettingsTarget::AppIcon) }\n'
    '                        div { class: "set-div" }\n'
    '                SetLink { label: "自定义底栏", on_click: move |_| on_navigate.call(SettingsTarget::TabOrder) }',
    1,
)
assert "SettingsTarget::ThemeColor" in src

pages = '''

/// 主题色：强调色选择（从「显示与主题」拆出，对齐 Kotlin ThemeColorScreen）。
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
            __COLOR_BLOCK__
            p { class: "set-info", "选择「默认」时跟随系统；自定义颜色会立即生效。" }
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
            __ICON_BLOCK__
            p { class: "set-info", "图标样式只影响桌面入口，不影响应用内部。返回桌面后可能需要重新拖动图标才会刷新。" }
        }
    }
}

/// 自定义底栏（对齐 Kotlin TabOrderScreen）。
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
    rsx! {
        SettingsSubPage {
            title: "自定义底栏",
            subtitle: Some("底栏至少保留一个页签；顺序与显示项会保存"),
            on_back: on_back,
            __TABS_BLOCK__
        }
    }
}
'''

pages = pages.replace("__COLOR_BLOCK__", color_block.strip("\n"))
pages = pages.replace("__ICON_BLOCK__", icon_block_new.strip("\n"))
pages = pages.replace("__TABS_BLOCK__", tabs_block.strip("\n"))

write(SETTINGS, src.rstrip() + "\n" + pages)
print("settings.rs patched")

lib = read(LIB)
lib = lib.replace(
    '''            SettingsTarget::Personalization => rsx! {
                style { dangerous_inner_html: global_css_once() }
                PersonalizationPage { on_back: move |_| route.set(Route::Settings) }
            },''',
    '''            SettingsTarget::Personalization => rsx! {
                style { dangerous_inner_html: global_css_once() }
                PersonalizationPage { on_back: move |_| route.set(Route::Settings) }
            },
            SettingsTarget::ThemeColor => rsx! {
                style { dangerous_inner_html: global_css_once() }
                ThemeColorPage { on_back: move |_| route.set(Route::Settings) }
            },
            SettingsTarget::AppIcon => rsx! {
                style { dangerous_inner_html: global_css_once() }
                AppIconPage { on_back: move |_| route.set(Route::Settings) }
            },
            SettingsTarget::TabOrder => rsx! {
                style { dangerous_inner_html: global_css_once() }
                TabOrderPage { on_back: move |_| route.set(Route::Settings) }
            },''',
    1,
)
assert "SettingsTarget::ThemeColor =>" in lib
write(LIB, lib)
print("lib.rs patched")
