//! OpenAI 兼容 Chat Completions 客户端（P5 真 LLM）。
//!
//! 配置优先级：`files/llm_config.json`（Rust 设置写入 / Kotlin Provider 导出）。
//! 无配置或请求失败时由 UI 回落 mock。

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LlmConfig {
    #[serde(default)]
    pub base_url: String,
    #[serde(default)]
    pub api_key: String,
    #[serde(default)]
    pub model: String,
}

impl LlmConfig {
    pub fn is_usable(&self) -> bool {
        !self.base_url.trim().is_empty() && !self.api_key.trim().is_empty()
    }
}

pub fn config_path() -> String {
    crate::paths::file("llm_config.json")
        .to_string_lossy()
        .into_owned()
}

pub fn load_config() -> LlmConfig {
    std::fs::read_to_string(config_path())
        .ok()
        .and_then(|t| serde_json::from_str(&t).ok())
        .unwrap_or_default()
}

pub fn save_config(cfg: &LlmConfig) -> Result<(), String> {
    let json = serde_json::to_string_pretty(cfg).map_err(|e| e.to_string())?;
    std::fs::write(config_path(), json).map_err(|e| e.to_string())
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ChatMsg {
    pub role: String,
    pub content: String,
}

/// 构建 OpenAI `/chat/completions` 请求体（便于单测）。
pub fn build_request_body(model: &str, messages: &[ChatMsg], temperature: f32) -> String {
    serde_json::json!({
        "model": model,
        "messages": messages,
        "temperature": temperature,
        "stream": false
    })
    .to_string()
}

/// 解析 choices[0].message.content。
pub fn parse_completion(body: &str) -> Result<String, String> {
    let v: serde_json::Value = serde_json::from_str(body).map_err(|e| e.to_string())?;
    v.pointer("/choices/0/message/content")
        .and_then(|c| c.as_str())
        .map(|s| s.to_string())
        .ok_or_else(|| "响应缺少 choices[0].message.content".into())
}

/// 补全 endpoint：base_url 可带或不带 `/v1` 与尾斜杠。
pub fn chat_url(base_url: &str) -> String {
    let b = base_url.trim().trim_end_matches('/');
    if b.ends_with("/chat/completions") {
        b.to_string()
    } else if b.ends_with("/v1") {
        format!("{b}/chat/completions")
    } else {
        format!("{b}/v1/chat/completions")
    }
}

/// 同步 HTTP 调用。仅 Android 链 ureq；宿主返回错误供测试/UI 回落。
pub fn chat_completion(cfg: &LlmConfig, messages: &[ChatMsg]) -> Result<String, String> {
    if !cfg.is_usable() {
        return Err("LLM 未配置".into());
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = messages;
        Err("宿主环境不发起 LLM HTTP；请在 Android 上运行".into())
    }
    #[cfg(target_os = "android")]
    {
        let url = chat_url(&cfg.base_url);
        let body = build_request_body(
            if cfg.model.is_empty() {
                "gpt-4o-mini"
            } else {
                &cfg.model
            },
            messages,
            0.7,
        );
        // 显式超时：黑洞网络下 ureq 默认没有超时，会让聊天界面永远 loading。
        let agent = ureq::AgentBuilder::new()
            .timeout_connect(std::time::Duration::from_secs(8))
            .timeout_read(std::time::Duration::from_secs(60))
            .build();
        let resp = agent
            .post(&url)
            .set("Authorization", &format!("Bearer {}", cfg.api_key.trim()))
            .set("Content-Type", "application/json")
            .send_string(&body)
            .map_err(|e| {
                format!(
                    "模型请求失败：{}",
                    crate::webdav::sanitize_error(&e.to_string())
                )
            })?;
        let text = resp
            .into_string()
            .map_err(|e| format!("读取模型响应失败：{e}"))?;
        parse_completion(&text)
    }
}

/// 异步化后的应答选择：模型返回非空文本就用它，否则回落到本地检索话术。
///
/// 后台线程只负责拿到 `chat_completion` 的结果，选哪句话由这里统一决定，
/// 保证「网络失败 / 未配置 / 空回复」三种情况都不会把空消息塞进对话。
pub fn choose_reply(model: Result<String, String>, fallback: String) -> String {
    match model {
        Ok(text) if !text.trim().is_empty() => text,
        _ => fallback,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn chat_url_normalizes() {
        assert_eq!(chat_url("https://api.openai.com"), "https://api.openai.com/v1/chat/completions");
        assert_eq!(chat_url("https://x.com/v1/"), "https://x.com/v1/chat/completions");
        assert_eq!(
            chat_url("https://x.com/v1/chat/completions"),
            "https://x.com/v1/chat/completions"
        );
    }

    #[test]
    fn build_and_parse() {
        let msgs = vec![ChatMsg { role: "user".into(), content: "hi".into() }];
        let body = build_request_body("m", &msgs, 0.5);
        assert!(body.contains("\"model\":\"m\""));
        let resp = r#"{"choices":[{"message":{"role":"assistant","content":"你好"}}]}"#;
        assert_eq!(parse_completion(resp).unwrap(), "你好");
    }

    #[test]
    fn unusable_without_key() {
        let c = LlmConfig { base_url: "https://x".into(), api_key: String::new(), model: "m".into() };
        assert!(!c.is_usable());
    }

    #[test]
    fn choose_reply_prefers_non_empty_model_text() {
        assert_eq!(choose_reply(Ok("你好".into()), "兜底".into()), "你好");
        assert_eq!(choose_reply(Ok("   ".into()), "兜底".into()), "兜底");
        assert_eq!(choose_reply(Err("超时".into()), "兜底".into()), "兜底");
    }
}
