//! WebDAV 备份上传 / 恢复（设置 → 备份与恢复 的跨层编排）。
//!
//! - 上传：当前镜像 [`crate::store::Store::export_json`] → SGB1 加密 → PUT 到云端；
//! - 恢复：GET 云端文件 → 解密 → [`crate::store::Store::restore_backup_json`]
//!   投递写命令；本地会话单独保存，Room 持久化以主应用消费并 ack 为准。
//!
//! 网络与加解密都在调用线程里同步完成；和 LLM 调用属于同一批「待异步化」项
//! （P4 一起处理，见 docs/rust/PLAN.md）。

use std::path::PathBuf;

use pronto_core::backup;
use pronto_core::webdav::{self, WebDavConfig};

/// 自动备份状态文件（上次执行时间/结果）。
pub const AUTO_STATE_FILE: &str = "auto_backup_state.json";
/// 自动备份用的本机密钥文件（hex 文本，仅存应用私有目录）。
pub const LOCAL_KEY_FILE: &str = "backup_key.bin";

/// 当前保存的配置（可能是空配置）。
pub fn config() -> WebDavConfig {
    webdav::load_config()
}

/// 校验并保存配置：地址必须能拼出 http/https URL。
pub fn save_config(cfg: &WebDavConfig) -> Result<WebDavConfig, String> {
    let trimmed = WebDavConfig {
        url: cfg.url.trim().to_string(),
        username: cfg.username.trim().to_string(),
        password: cfg.password.clone(),
        remote_dir: cfg.remote_dir.trim().trim_matches('/').to_string(),
        auto_backup: cfg.auto_backup,
        auto_interval_hours: cfg.auto_interval_hours,
        auto_only_charging: cfg.auto_only_charging,
        auto_include_images: cfg.auto_include_images,
        backup_scope: cfg.backup_scope.clone(),
    };
    if !trimmed.is_usable() {
        return Err("WebDAV 地址要能拼成 http(s) 链接，例如 https://dav.example.com/dav".into());
    }
    webdav::save_config(&trimmed)?;
    Ok(trimmed)
}

/// 加密导出并上传，返回给用户看的结果串。
pub fn upload_backup(password: &str) -> Result<String, String> {
    let cfg = webdav::load_config();
    if !cfg.is_usable() {
        return Err("先在下面保存 WebDAV 地址".into());
    }
    if password.len() < 8 {
        return Err("备份密码至少 8 位（与加密导出口径一致）".into());
    }
    let store = crate::store::global();
    // 与自动备份共用同一套导出范围：手动上传同样要尊重「不含隐私/不含回收站」，
    // 条数也取导出结果里的条目数，而不是可见列表（后者在锁定隐私时会少报）。
    let json = store.export_json_opts(cfg.scope(), cfg.auto_include_images);
    let blob = backup::encrypt(&json, password).map_err(|e| e.to_string())?;
    let size = format!("{:.1} KB", blob.len() as f64 / 1024.0);
    let transport = transport()?;
    let url = webdav::upload(transport, &cfg, &blob)?;
    let count = serde_json::from_str::<serde_json::Value>(&json)
        .ok()
        .and_then(|v| v.get("memories").and_then(|m| m.as_array()).map(|a| a.len()))
        .unwrap_or(0);
    Ok(format!("已上传 {count} 条（{size}）→ {url}"))
}

/// 从云端下载、解密并投递恢复命令；返回排队结果摘要。
pub fn download_backup(password: &str) -> Result<String, String> {
    let cfg = webdav::load_config();
    if !cfg.is_usable() {
        return Err("先在下面保存 WebDAV 地址".into());
    }
    if password.len() < 8 {
        return Err("备份密码至少 8 位".into());
    }
    let transport = transport()?;
    let bytes = webdav::download(transport, &cfg)?;
    let json = backup::decrypt(&bytes, password).map_err(|e| match e {
        backup::BackupError::WrongPassword => "密码不对，或云端备份已损坏".to_string(),
        other => other.to_string(),
    })?;
    let report = crate::store::global()
        .restore_backup_json(&json)
        .map_err(|e| format!("云端文件不是可恢复的拾光备份：{e}"))?;
    Ok(queued_restore_message("云端备份", &report))
}

/// 从本机 `filesDir/backup-encrypted.sgbk` 解密并恢复（不联网）。
pub fn restore_local_backup(password: &str) -> Result<String, String> {
    if password.len() < 8 {
        return Err("备份密码至少 8 位".into());
    }
    let path = pronto_core::paths::file("backup-encrypted.sgbk");
    if !path.exists() {
        return Err("本机还没有加密备份，先点「加密导出 .sgbk」".into());
    }
    let json = backup::decrypt_file(&path, password).map_err(|e| match e {
        backup::BackupError::WrongPassword => "密码不对，或本机备份已损坏".to_string(),
        other => other.to_string(),
    })?;
    let report = crate::store::global()
        .restore_backup_json(&json)
        .map_err(|e| format!("本机文件不是可恢复的拾光备份：{e}"))?;
    Ok(queued_restore_message("本机备份", &report))
}

fn queued_restore_message(origin: &str, report: &crate::store::RestoreReport) -> String {
    let mut message = format!(
        "已从{origin}导入 {} 条记忆（含 {} 张图片）/ {} 个分组 / {} 个会话 / {} 条识记（命令已入队）",
        report.imported_memories,
        report.restored_images,
        report.imported_groups,
        report.restored_sessions,
        report.imported_snaps
    );
    if !report.errors.is_empty() {
        let preview = report
            .errors
            .iter()
            .take(3)
            .cloned()
            .collect::<Vec<_>>()
            .join("；");
        message.push_str(&format!(
            "；{} 项跳过/警告：{preview}{}",
            report.errors.len(),
            if report.errors.len() > 3 { "…" } else { "" }
        ));
    }
    message
}

/// 自动备份状态。
#[derive(Debug, Clone, Default, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AutoState {
    #[serde(default)]
    pub last_at: i64,
    #[serde(default)]
    pub last_ok: bool,
    #[serde(default)]
    pub last_message: String,
    #[serde(default)]
    pub last_bytes: usize,
}

fn auto_state_path() -> PathBuf {
    pronto_core::paths::file(AUTO_STATE_FILE)
}

/// 读取上次自动备份状态。
pub fn auto_state() -> AutoState {
    std::fs::read_to_string(auto_state_path())
        .ok()
        .and_then(|t| serde_json::from_str::<AutoState>(&t).ok())
        .unwrap_or_default()
}

fn save_auto_state(state: &AutoState) {
    if let Ok(json) = serde_json::to_string_pretty(state) {
        let _ = std::fs::write(auto_state_path(), json);
    }
}

/// 本机密钥（不存在则生成 32 字节随机）：自动备份用它加密，用户不必记密码。
///
/// 密钥只在应用私有目录，随 APK 卸载消失；换机恢复请用「加密导出 + 自设密码」那条路。
pub fn local_backup_key() -> Result<String, String> {
    let path = pronto_core::paths::file(LOCAL_KEY_FILE);
    if let Ok(text) = std::fs::read_to_string(&path) {
        let key = text.trim().to_string();
        if key.len() >= 32 {
            return Ok(key);
        }
    }
    let key = pronto_core::backup::random_password(32);
    std::fs::write(&path, &key).map_err(|e| format!("写本机备份密钥失败：{e}"))?;
    Ok(key)
}

/// 是否到点该自动备份：开关开着、地址可用、距上次已超过间隔。
pub fn auto_backup_due() -> bool {
    let cfg = webdav::load_config();
    if !cfg.is_usable() || !cfg.auto_backup {
        return false;
    }
    let state = auto_state();
    if state.last_at <= 0 {
        return true;
    }
    let interval_ms = cfg.interval_hours() as i64 * 3_600_000;
    pronto_core::timefmt::now_ms() - state.last_at >= interval_ms
}

/// 执行一次自动备份（`force=false` 时只在到期才执行）。
///
/// 策略对齐 Kotlin `BackupManager.autoBackupOnLaunch`：
/// - **仅充电**：`auto_only_charging` 且未在充电 → 跳过且**不推进** `last_at`（下次再试）；
///   拿不到电量状态按「未充电」处理。
/// - **范围 / 含图片**：读 `webdav_config` 的 `backup_scope` / `auto_include_images`。
/// - `force=true`（用户点「现在备份一次」）不受「仅充电」限制。
pub fn run_auto_backup(force: bool) -> Result<String, String> {
    let cfg = webdav::load_config();
    if !cfg.is_usable() {
        return Err("还没配置 WebDAV 地址".into());
    }
    if !force && !auto_backup_due() {
        return Err(format!("未到自动备份间隔（{} 小时）", cfg.interval_hours()));
    }
    if !force && cfg.auto_only_charging && !crate::charging::is_charging() {
        return Ok("已跳过：仅在充电时自动备份".into());
    }
    let key = local_backup_key()?;
    let store = crate::store::global();
    let count = store.list().len();
    let json = store.export_json_opts(cfg.scope(), cfg.auto_include_images);
    let blob = backup::encrypt(&json, &key).map_err(|e| e.to_string())?;
    let transport = transport()?;
    let url = webdav::upload(transport, &cfg, &blob)?;
    let message = format!(
        "已自动备份 {count} 条（{:.1} KB，范围 {}）→ {url}",
        blob.len() as f64 / 1024.0,
        cfg.scope()
    );
    save_auto_state(&AutoState {
        last_at: pronto_core::timefmt::now_ms(),
        last_ok: true,
        last_message: message.clone(),
        last_bytes: blob.len(),
    });
    Ok(message)
}

/// 记录一次自动备份失败（不改 `last_at` 的间隔语义：失败也算跑过，避免每次启动都重试打爆网络）。
pub fn record_auto_failure(message: &str) {
    let mut state = auto_state();
    state.last_at = pronto_core::timefmt::now_ms();
    state.last_ok = false;
    state.last_message = message.to_string();
    save_auto_state(&state);
}

/// 给设置页看的一行摘要。
pub fn auto_backup_summary() -> String {
    let cfg = webdav::load_config();
    let state = auto_state();
    if !cfg.is_usable() {
        return "自动备份：未配置 WebDAV".into();
    }
    let interval = cfg.interval_hours();
    if !cfg.auto_backup {
        return format!("自动备份：关（间隔 {interval} 小时）");
    }
    let flags = {
        let mut parts = vec![format!("范围 {}", cfg.scope())];
        if cfg.auto_only_charging {
            parts.push("仅充电".into());
        }
        if cfg.auto_include_images {
            parts.push("含图片".into());
        }
        parts.join(" · ")
    };
    if state.last_at <= 0 {
        return format!("自动备份：开，间隔 {interval} 小时，尚未执行（{flags}）");
    }
    let when = pronto_core::timefmt::format_full(state.last_at);
    format!(
        "自动备份：{} · {when} · {flags} · {}",
        if state.last_ok {
            "上次成功"
        } else {
            "上次失败"
        },
        state.last_message
    )
}

#[cfg(target_os = "android")]
fn transport() -> Result<&'static dyn webdav::Transport, String> {
    static UREQ: webdav::UreqTransport = webdav::UreqTransport;
    Ok(&UREQ)
}

#[cfg(not(target_os = "android"))]
fn transport() -> Result<&'static dyn webdav::Transport, String> {
    Err(webdav::host_transport_error())
}
