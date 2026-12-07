# -*- coding: utf-8 -*-
"""One-shot patch: rewrite Rust AiPage to Kotlin AiSettingsScreen structure."""
import io, sys

PATH = r"rust/crates/pronto-ui/src/settings.rs"

NEW = r'''/// AI 功能：状态条 + 分组开关 + MCP 展开行 + 「AI 模型管理」子视图（对齐 Kotlin AiSettingsScreen）。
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

    let save_llm = {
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
                            onchange: move |_| save_llm(),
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
                            onchange: move |_| save_llm(),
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
                            onchange: move |_| save_llm(),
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

'''

code = io.open(PATH, encoding="utf-8").read()
start_marker = "/// AI 与 MCP：LLM 配置 + 可持久化开关 + Streamable HTTP 配置/自测/写入器。"
end_marker = "/// 通过 WebView 剪贴板 API 复制文本；失败时退回 execCommand。"
i = code.index(start_marker)
j = code.index(end_marker)
new_code = code[:i] + NEW + code[j:]
io.open(PATH, "w", encoding="utf-8", newline="\n").write(new_code)
print("patched:", len(code), "->", len(new_code))

# CSS additions in theme.rs
THEME = r"rust/crates/pronto-ui/src/theme.rs"
tcode = io.open(THEME, encoding="utf-8").read()
anchor = "  .set-hint { margin: 8px 0 0; padding: 0 20px; font-size: 12px; line-height: 16px; font-weight: 500; color: var(--sg-on-3); }\n"
assert anchor in tcode, "set-hint anchor missing"
css = anchor + """  /* SettingsHint 后紧跟分组、状态卡后紧跟分组：Kotlin 用 Spacer(24) 拉开 */
  .set-hint + .set-group, .set-card + .set-group { margin-top: 24px; }
  .set-group + .set-info-card { margin-top: 10px; }
  /* 单行输入字段行（Kotlin SettingsField）：标题在上、输入框在下 */
  .set-row.set-field { flex-direction: column; align-items: stretch; gap: 6px; min-height: 0; padding: 12px 16px; cursor: default; }
  .set-row.set-field:active { background: transparent; }
  .set-row.set-field .field-label { font-size: 12px; line-height: 16px; font-weight: 500; color: var(--sg-on-2); }
  .set-row.set-field .dialog-input { margin-bottom: 0; }
"""
tcode = tcode.replace(anchor, css, 1)
io.open(THEME, "w", encoding="utf-8", newline="\n").write(tcode)
print("theme patched")
