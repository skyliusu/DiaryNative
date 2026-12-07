//! WebDAV 备份上传 / 恢复（P3：设置 → 备份与恢复）。
//!
//! 这里只有**可单测的纯逻辑**：地址归一化、Basic 认证、请求构造、
//! 状态码 → 中文错误、PUT/MKCOL 兜底顺序。真实网络走 [`Transport`]，
//! Android 上由 [`UreqTransport`] 实现，宿主单测用内存 Mock，不发请求。
//!
//! 云端只放一份固定名文件（[`BACKUP_FILE_NAME`]），恢复时总是取这份，
//! 不依赖 PROPFIND 列表顺序；重复上传即覆盖。

use serde::{Deserialize, Serialize};

/// 配置文件（与 UI 偏好分开放，方便单独清理）。
pub const CONFIG_FILE: &str = "webdav_config.json";
/// 云端固定文件名。
pub const BACKUP_FILE_NAME: &str = "shiguang-backup.sgbk";

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WebDavConfig {
    /// 服务器地址：可带 scheme、可带子路径，如 `https://dav.example.com/remote.php/dav/files/me`。
    #[serde(default)]
    pub url: String,
    #[serde(default)]
    pub username: String,
    /// 明文存于应用私有目录（与 PIN 同级别）；仅用于 Basic 认证。
    #[serde(default)]
    pub password: String,
    /// 远程目录（可空 = 根），如 `shiguang/backup`。
    #[serde(default)]
    pub remote_dir: String,
    /// 自动备份开关（P0-2：由 Kotlin 壳在启动/回前台时触发 [`crate::sync`] 之外的一次检查）。
    #[serde(default)]
    pub auto_backup: bool,
    /// 自动备份间隔（小时）；0 = 用默认 24，上限 336（14 天）。
    #[serde(default)]
    pub auto_interval_hours: u32,
    /// 仅充电时自动备份（对齐 Kotlin `SettingsPrefs.autoBackupChargingOnly`）。
    #[serde(default)]
    pub auto_only_charging: bool,
    /// 自动备份是否内嵌图片（对齐 Kotlin `BackupManager.buildJson(includeImages)`）。
    #[serde(default)]
    pub auto_include_images: bool,
    /// 备份范围：`ALL` / `WITHOUT_PRIVACY` / `PRIVACY_ONLY`（默认同 Kotlin）。
    #[serde(default = "default_backup_scope")]
    pub backup_scope: String,
}

fn default_backup_scope() -> String {
    "WITHOUT_PRIVACY".into()
}

/// 自动备份的默认间隔（小时）。
pub const DEFAULT_INTERVAL_HOURS: u32 = 24;
/// 自动备份间隔上限（小时）。
pub const MAX_INTERVAL_HOURS: u32 = 336;

impl WebDavConfig {
    /// 地址是否可用（能拼出 http/https URL）。
    pub fn is_usable(&self) -> bool {
        let base = normalize_base(&self.url);
        base.starts_with("https://") || base.starts_with("http://")
    }

    /// 归一化后的自动备份间隔（小时）：0 → 默认 24，超过 336 取下限。
    pub fn interval_hours(&self) -> u32 {
        if self.auto_backup_hours_invalid() {
            return DEFAULT_INTERVAL_HOURS;
        }
        self.auto_interval_hours.clamp(1, MAX_INTERVAL_HOURS)
    }

    /// 归一化备份范围（未知值回落 `WITHOUT_PRIVACY`）。
    pub fn scope(&self) -> &'static str {
        match self.backup_scope.trim() {
            "ALL" => "ALL",
            "PRIVACY_ONLY" => "PRIVACY_ONLY",
            _ => "WITHOUT_PRIVACY",
        }
    }

    fn auto_backup_hours_invalid(&self) -> bool {
        self.auto_interval_hours == 0
    }

    /// 脱敏后的展示串，用于日志/状态栏，避免把密码写进 UI。
    pub fn display_url(&self) -> String {
        let mut url = backup_url(self);
        let user = self.username.trim();
        if !user.is_empty() && !self.password.is_empty() {
            url = url.replace("://", &format!("://{user}@"));
        }
        url
    }
}

pub fn config_path() -> String {
    crate::paths::file(CONFIG_FILE).to_string_lossy().into_owned()
}

pub fn load_config() -> WebDavConfig {
    std::fs::read_to_string(config_path())
        .ok()
        .and_then(|t| serde_json::from_str(&t).ok())
        .unwrap_or_default()
}

pub fn save_config(cfg: &WebDavConfig) -> Result<(), String> {
    let json = serde_json::to_string_pretty(cfg).map_err(|e| e.to_string())?;
    let path = config_path();
    if let Some(parent) = std::path::Path::new(&path).parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    std::fs::write(path, json).map_err(|e| format!("写 WebDAV 配置失败：{e}"))
}

/// 去掉首尾空白与尾部 `/`；没写 scheme 时补 `https://`。
pub fn normalize_base(url: &str) -> String {
    let trimmed = url.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    let with_scheme = if trimmed.contains("://") {
        trimmed.to_string()
    } else {
        format!("https://{trimmed}")
    };
    with_scheme.trim_end_matches('/').to_string()
}

/// 远程目录 URL（末尾不带 `/`）；根目录时等于 base。
pub fn remote_dir_url(cfg: &WebDavConfig) -> String {
    let mut url = normalize_base(&cfg.url);
    for seg in cfg.remote_dir.trim().trim_matches('/').split('/') {
        let seg = seg.trim();
        if seg.is_empty() {
            continue;
        }
        url.push('/');
        url.push_str(seg);
    }
    url
}

/// 云端备份文件的完整 URL。
pub fn backup_url(cfg: &WebDavConfig) -> String {
    format!("{}/{}", remote_dir_url(cfg), BACKUP_FILE_NAME)
}

/// 标准 base64（不需要额外依赖，只用于 Basic 认证头）。
pub fn base64_encode(bytes: &[u8]) -> String {
    const TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity(bytes.len().div_ceil(3) * 4);
    for chunk in bytes.chunks(3) {
        let b0 = chunk[0] as u32;
        let b1 = *chunk.get(1).unwrap_or(&0) as u32;
        let b2 = *chunk.get(2).unwrap_or(&0) as u32;
        let tri = (b0 << 16) | (b1 << 8) | b2;
        out.push(TABLE[(tri >> 18) as usize & 63] as char);
        out.push(TABLE[(tri >> 12) as usize & 63] as char);
        out.push(if chunk.len() > 1 {
            TABLE[(tri >> 6) as usize & 63] as char
        } else {
            '='
        });
        out.push(if chunk.len() > 2 {
            TABLE[tri as usize & 63] as char
        } else {
            '='
        });
    }
    out
}

/// 标准 base64 解码（忽略空白字符，容忍末尾无 `=` 填充；用于备份 `imageData` 还原）。
pub fn base64_decode(input: &str) -> Result<Vec<u8>, String> {
    fn val(byte: u8) -> Option<u8> {
        match byte {
            b'A'..=b'Z' => Some(byte - b'A'),
            b'a'..=b'z' => Some(byte - b'a' + 26),
            b'0'..=b'9' => Some(byte - b'0' + 52),
            b'+' | b'-' => Some(62),
            b'/' | b'_' => Some(63),
            _ => None,
        }
    }

    let cleaned: Vec<u8> = input
        .bytes()
        .filter(|b| !b.is_ascii_whitespace())
        .collect();
    if cleaned.is_empty() {
        return Ok(Vec::new());
    }
    let without_pad = cleaned
        .iter()
        .copied()
        .take_while(|b| *b != b'=')
        .collect::<Vec<_>>();
    // 校验 `=` 之后不能再出现非 `=` 字符
    if cleaned[without_pad.len()..].iter().any(|b| *b != b'=') {
        return Err("base64 填充符位置非法".into());
    }
    if without_pad.len() % 4 == 1 {
        return Err("base64 长度非法".into());
    }

    let mut out = Vec::with_capacity(without_pad.len() * 3 / 4);
    for chunk in without_pad.chunks(4) {
        let b0 = val(chunk[0]).ok_or_else(|| "base64 含非法字符".to_string())? as u32;
        let b1 = val(chunk[1]).ok_or_else(|| "base64 含非法字符".to_string())? as u32;
        out.push(((b0 << 2) | (b1 >> 4)) as u8);
        if chunk.len() > 2 {
            let b2 = val(chunk[2]).ok_or_else(|| "base64 含非法字符".to_string())? as u32;
            out.push((((b1 & 0x0f) << 4) | (b2 >> 2)) as u8);
            if chunk.len() > 3 {
                let b3 = val(chunk[3]).ok_or_else(|| "base64 含非法字符".to_string())? as u32;
                out.push((((b2 & 0x03) << 6) | b3) as u8);
            }
        }
    }
    Ok(out)
}

/// `Basic <base64>`；用户名为空时不带认证头。
pub fn basic_auth_header(username: &str, password: &str) -> Option<String> {
    let user = username.trim();
    if user.is_empty() {
        return None;
    }
    Some(format!(
        "Basic {}",
        base64_encode(format!("{user}:{password}").as_bytes())
    ))
}

#[derive(Debug, Clone, PartialEq)]
pub struct Request {
    pub method: String,
    pub url: String,
    pub headers: Vec<(String, String)>,
    pub body: Option<Vec<u8>>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Response {
    pub status: u16,
    pub body: Vec<u8>,
}

/// 真实网络的最小抽象：宿主单测注入 Mock，Android 用 ureq。
pub trait Transport: Send + Sync {
    fn send(&self, request: &Request) -> Result<Response, String>;
}

fn common_headers(cfg: &WebDavConfig) -> Vec<(String, String)> {
    let mut headers = vec![("User-Agent".to_string(), "pronto-rs/4.0".to_string())];
    if let Some(auth) = basic_auth_header(&cfg.username, &cfg.password) {
        headers.push(("Authorization".to_string(), auth));
    }
    headers
}

pub fn put_request(cfg: &WebDavConfig, bytes: &[u8]) -> Request {
    let mut headers = common_headers(cfg);
    headers.push(("Content-Type".to_string(), "application/octet-stream".to_string()));
    Request {
        method: "PUT".to_string(),
        url: backup_url(cfg),
        headers,
        body: Some(bytes.to_vec()),
    }
}

/// 目录不存在时补建：对目录 URL 发 MKCOL，已存在（405）视为成功。
/// 逐级 MKCOL 请求：很多服务端（群晖/Nextcloud 的部分配置、坚果云）要求
/// 父目录存在才能创建子目录，只 MKCOL 最深一级会返回 409。
pub fn mkcol_requests(cfg: &WebDavConfig) -> Vec<Request> {
    let mut url = normalize_base(&cfg.url);
    let mut out = Vec::new();
    for seg in cfg.remote_dir.trim().trim_matches('/').split('/') {
        let seg = seg.trim();
        if seg.is_empty() {
            continue;
        }
        url.push('/');
        url.push_str(seg);
        out.push(Request {
            method: "MKCOL".to_string(),
            url: url.clone(),
            headers: common_headers(cfg),
            body: None,
        });
    }
    if out.is_empty() {
        out.push(mkcol_request(cfg));
    }
    out
}

pub fn mkcol_request(cfg: &WebDavConfig) -> Request {
    Request {
        method: "MKCOL".to_string(),
        url: remote_dir_url(cfg),
        headers: common_headers(cfg),
        body: None,
    }
}

pub fn get_request(cfg: &WebDavConfig) -> Request {
    Request {
        method: "GET".to_string(),
        url: backup_url(cfg),
        headers: common_headers(cfg),
        body: None,
    }
}

/// 状态码 → 中文错误（`action` 说明是在做什么）。
pub fn status_error(status: u16, action: &str) -> String {
    match status {
        401 => format!("{action}失败：认证未通过（检查用户名/密码）"),
        403 => format!("{action}失败：没有写权限"),
        404 => format!("{action}失败：远程路径不存在"),
        405 => format!("{action}失败：服务器不允许该操作"),
        409 => format!("{action}失败：远程目录不存在"),
        412 => format!("{action}失败：远程文件被其他端修改"),
        423 => format!("{action}失败：远程文件被锁定"),
        507 => format!("{action}失败：云端空间不足"),
        s if s >= 500 => format!("{action}失败：服务器错误（HTTP {s}）"),
        s => format!("{action}失败：HTTP {s}"),
    }
}

fn is_success(status: u16) -> bool {
    matches!(status, 200..=299)
}

/// 上传加密备份：先 PUT；目录缺失（404/409）时 MKCOL 再重试一次。
pub fn upload(t: &dyn Transport, cfg: &WebDavConfig, bytes: &[u8]) -> Result<String, String> {
    if !cfg.is_usable() {
        return Err("WebDAV 地址未配置".into());
    }
    if bytes.is_empty() {
        return Err("备份内容为空，未上传".into());
    }
    let put = put_request(cfg, bytes);
    let first = t.send(&put)?;
    if is_success(first.status) {
        return Ok(backup_url(cfg));
    }
    if !matches!(first.status, 404 | 409) {
        return Err(status_error(first.status, "上传备份"));
    }

    // 逐级建目录：父级 409 时先建父级，再建下一级。
    let mut mkcol_409 = None;
    for mkcol in mkcol_requests(cfg) {
        let made = t.send(&mkcol)?;
        match made.status {
            // 201 = 新建成功；405 = 已存在。
            s if is_success(s) || s == 405 => {}
            409 => {
                // 父目录不存在：记录后继续尝试更深一层（有些服务端会隐式建父级）。
                mkcol_409 = Some(status_error(409, "创建远程目录"));
            }
            s => return Err(status_error(s, "创建远程目录")),
        }
    }
    if let Some(err) = mkcol_409 {
        return Err(format!("{err}（请先确认 WebDAV 根路径可写，或把远程目录改成已存在的路径）"));
    }

    let retry = t.send(&put)?;
    if is_success(retry.status) {
        Ok(backup_url(cfg))
    } else {
        Err(status_error(retry.status, "上传备份"))
    }
}

/// 下载云端备份；404 单独给出「还没有备份」。
pub fn download(t: &dyn Transport, cfg: &WebDavConfig) -> Result<Vec<u8>, String> {
    if !cfg.is_usable() {
        return Err("WebDAV 地址未配置".into());
    }
    let resp = t.send(&get_request(cfg))?;
    match resp.status {
        200 => {
            if resp.body.is_empty() {
                Err("云端备份为空".into())
            } else {
                Ok(resp.body)
            }
        }
        404 => Err("云端还没有备份".into()),
        status => Err(status_error(status, "下载备份")),
    }
}

/// Android 上的真实传输（ureq）。宿主不编译，避免把网络栈带进单测。
#[cfg(target_os = "android")]
pub struct UreqTransport;

#[cfg(target_os = "android")]
impl UreqTransport {
    fn read_body(reader: Box<dyn std::io::Read + Send + Sync + 'static>) -> Vec<u8> {
        use std::io::Read;
        let mut buf = Vec::new();
        let mut reader = reader;
        let _ = reader.read_to_end(&mut buf);
        buf
    }
}

#[cfg(target_os = "android")]
impl Transport for UreqTransport {
    fn send(&self, request: &Request) -> Result<Response, String> {
        let mut req = ureq::request(&request.method, &request.url);
        for (key, value) in &request.headers {
            req = req.set(key, value);
        }
        let outcome = match &request.body {
            Some(body) => req.send_bytes(body),
            None => req.call(),
        };
        match outcome {
            Ok(resp) => Ok(Response {
                status: resp.status(),
                body: UreqTransport::read_body(resp.into_reader()),
            }),
            // ureq 把 4xx/5xx 当错误返回，这里要拿状态码走统一映射。
            Err(ureq::Error::Status(code, resp)) => Ok(Response {
                status: code,
                body: UreqTransport::read_body(resp.into_reader()),
            }),
            Err(err) => Err(format!("网络请求失败：{}", sanitize_error(&err.to_string()))),
        }
    }
}

/// 网络错误串脱敏：去掉 URL 里的 userinfo（可能内嵌账号密码）与 query。
pub fn sanitize_error(message: &str) -> String {
    let mut out = message.to_string();
    if let Some(scheme) = out.find("://") {
        let start = scheme + 3;
        if let Some(at) = out[start..].find('@') {
            let cut = start + at + 1;
            out.replace_range(start..cut, "***@");
        }
    }
    if let Some(query) = out.find('?') {
        out.truncate(query);
    }
    out
}

#[cfg(not(target_os = "android"))]
pub fn host_transport_error() -> String {
    "宿主环境不发起 WebDAV 请求；请在 Android 上运行".to_string()
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Mutex;

    /// 记录请求、按脚本返回响应。
    struct Mock {
        calls: Mutex<Vec<Request>>,
        script: Mutex<Vec<Response>>,
    }

    impl Mock {
        fn new(script: Vec<Response>) -> Self {
            Self {
                calls: Mutex::new(Vec::new()),
                script: Mutex::new(script),
            }
        }
        fn calls(&self) -> Vec<Request> {
            self.calls.lock().unwrap().clone()
        }
    }

    impl Transport for Mock {
        fn send(&self, request: &Request) -> Result<Response, String> {
            self.calls.lock().unwrap().push(request.clone());
            let mut script = self.script.lock().unwrap();
            if script.is_empty() {
                return Err("脚本用尽".into());
            }
            Ok(script.remove(0))
        }
    }

    fn cfg() -> WebDavConfig {
        WebDavConfig {
            url: "dav.example.com/remote.php/dav/files/me".into(),
            username: "me".into(),
            password: "p@ss".into(),
            remote_dir: "/shiguang/backup/".into(),
            auto_backup: false,
            auto_interval_hours: 0,
            ..Default::default()
        }
    }

    #[test]
    fn interval_defaults_and_clamps() {
        let mut c = cfg();
        assert_eq!(c.interval_hours(), 24);
        c.auto_interval_hours = 12;
        assert_eq!(c.interval_hours(), 12);
        c.auto_interval_hours = 9999;
        assert_eq!(c.interval_hours(), 336);
    }

    #[test]
    fn scope_defaults_and_normalizes() {
        let mut c = cfg();
        // Default::default() 是空串；反序列化缺字段才走 default_backup_scope
        assert_eq!(c.scope(), "WITHOUT_PRIVACY");
        c.backup_scope = "ALL".into();
        assert_eq!(c.scope(), "ALL");
        c.backup_scope = "PRIVACY_ONLY".into();
        assert_eq!(c.scope(), "PRIVACY_ONLY");
        c.backup_scope = "bogus".into();
        assert_eq!(c.scope(), "WITHOUT_PRIVACY");
        let parsed: WebDavConfig = serde_json::from_str(r#"{"url":"https://x/dav"}"#).unwrap();
        assert_eq!(parsed.backup_scope, "WITHOUT_PRIVACY");
    }

    #[test]
    fn auto_policy_flags_roundtrip() {
        let mut c = WebDavConfig::default();
        assert!(!c.auto_only_charging);
        assert!(!c.auto_include_images);
        c.auto_only_charging = true;
        c.auto_include_images = true;
        let json = serde_json::to_string(&c).unwrap();
        let back: WebDavConfig = serde_json::from_str(&json).unwrap();
        assert!(back.auto_only_charging);
        assert!(back.auto_include_images);
        // 旧配置文件缺字段时用默认值（serde rename_all = camelCase）
        let old = r#"{"url":"https://x/dav","autoBackup":true,"autoIntervalHours":24}"#;
        let parsed: WebDavConfig = serde_json::from_str(old).unwrap();
        assert!(parsed.auto_backup);
        assert!(!parsed.auto_only_charging);
        assert_eq!(parsed.scope(), "WITHOUT_PRIVACY");
    }

    #[test]
    fn normalize_adds_scheme_and_trims_slash() {
        assert_eq!(normalize_base("  https://a.com/dav/  "), "https://a.com/dav");
        assert_eq!(normalize_base("a.com"), "https://a.com");
        assert_eq!(normalize_base(""), "");
        assert_eq!(normalize_base("http://a.com/"), "http://a.com");
    }

    #[test]
    fn backup_url_joins_segments_without_double_slash() {
        assert_eq!(
            backup_url(&cfg()),
            "https://dav.example.com/remote.php/dav/files/me/shiguang/backup/shiguang-backup.sgbk"
        );
        let root = WebDavConfig {
            url: "https://a.com/dav/".into(),
            remote_dir: String::new(),
            ..Default::default()
        };
        assert_eq!(backup_url(&root), "https://a.com/dav/shiguang-backup.sgbk");
        assert_eq!(remote_dir_url(&root), "https://a.com/dav");
    }

    #[test]
    fn base64_matches_known_vectors() {
        assert_eq!(base64_encode(b""), "");
        assert_eq!(base64_encode(b"f"), "Zg==");
        assert_eq!(base64_encode(b"fo"), "Zm8=");
        assert_eq!(base64_encode(b"foo"), "Zm9v");
        // 标准向量（RFC 4648 与常见实现的输出）
        assert_eq!(base64_encode(b"user:pass"), "dXNlcjpwYXNz");
        assert_eq!(base64_encode("用户:密码".as_bytes()), "55So5oi3OuWvhueggQ==");
        assert_eq!(base64_decode("").unwrap(), b"");
        assert_eq!(base64_decode("Zg==").unwrap(), b"f");
        assert_eq!(base64_decode("Zm8=").unwrap(), b"fo");
        assert_eq!(base64_decode("Zm9v").unwrap(), b"foo");
        assert_eq!(base64_decode("Zm8").unwrap(), b"fo");
        assert_eq!(
            base64_decode("55So5oi3\nOuWvhueggQ==").unwrap(),
            "用户:密码".as_bytes()
        );
        assert!(base64_decode("Z").is_err());
        assert!(base64_decode("Zg=a").is_err());
        assert!(base64_decode("@@@@").is_err());
    }

    #[test]
    fn basic_auth_uses_base64_and_skips_empty_user() {
        assert_eq!(basic_auth_header("me", "p@ss").unwrap(), "Basic bWU6cEBzcw==");
        assert_eq!(basic_auth_header("user", "pass").unwrap(), "Basic dXNlcjpwYXNz");
        assert_eq!(basic_auth_header("", "x"), None);
        assert_eq!(basic_auth_header("   ", "x"), None);
    }

    #[test]
    fn upload_puts_body_and_returns_url() {
        let mock = Mock::new(vec![Response { status: 201, body: Vec::new() }]);
        let url = upload(&mock, &cfg(), b"payload").expect("upload");
        assert!(url.ends_with("shiguang-backup.sgbk"));
        let calls = mock.calls();
        assert_eq!(calls.len(), 1);
        assert_eq!(calls[0].method, "PUT");
        assert_eq!(calls[0].body.as_deref(), Some(&b"payload"[..]));
        let auth = &calls[0]
            .headers
            .iter()
            .find(|(k, _)| k == "Authorization")
            .expect("auth header")
            .1;
        assert!(auth.starts_with("Basic "));
    }

    #[test]
    fn upload_mkcols_then_retries_on_404() {
        // 远程目录 `shiguang/backup` 逐级建：先 shiguang，再 shiguang/backup。
        let mock = Mock::new(vec![
            Response { status: 404, body: Vec::new() },
            Response { status: 201, body: Vec::new() },
            Response { status: 201, body: Vec::new() },
            Response { status: 201, body: Vec::new() },
        ]);
        upload(&mock, &cfg(), b"x").expect("upload after mkcol");
        let calls = mock.calls();
        assert_eq!(
            calls.iter().map(|c| c.method.as_str()).collect::<Vec<_>>(),
            ["PUT", "MKCOL", "MKCOL", "PUT"]
        );
        assert!(calls[1].url.ends_with("/shiguang"));
        assert_eq!(calls[2].url, remote_dir_url(&cfg()));
        assert!(calls[1].body.is_none());
    }

    #[test]
    fn upload_treats_existing_dir_405_as_ok() {
        let mock = Mock::new(vec![
            Response { status: 409, body: Vec::new() },
            Response { status: 405, body: Vec::new() },
            Response { status: 405, body: Vec::new() },
            Response { status: 204, body: Vec::new() },
        ]);
        upload(&mock, &cfg(), b"x").expect("upload with 405 dir");
        assert_eq!(mock.calls().len(), 4);
    }

    #[test]
    fn mkcol_requests_walk_parents() {
        let reqs = mkcol_requests(&cfg());
        assert_eq!(reqs.len(), 2);
        assert!(reqs[0].url.ends_with("/shiguang"));
        assert_eq!(reqs[1].url, remote_dir_url(&cfg()));
        let root = WebDavConfig { url: "https://a.com/dav".into(), ..Default::default() };
        assert!(mkcol_requests(&root).is_empty() == false);
        assert_eq!(mkcol_requests(&root).len(), 1);
    }

    #[test]
    fn upload_reports_auth_failure_without_retry() {
        let mock = Mock::new(vec![Response { status: 401, body: Vec::new() }]);
        let err = upload(&mock, &cfg(), b"x").unwrap_err();
        assert!(err.contains("认证未通过"), "err = {err}");
        assert_eq!(mock.calls().len(), 1, "401 不应触发 MKCOL 重试");
    }

    #[test]
    fn upload_without_url_fails_fast() {
        let mock = Mock::new(Vec::new());
        let err = upload(&mock, &WebDavConfig::default(), b"x").unwrap_err();
        assert!(err.contains("未配置"));
        assert!(mock.calls().is_empty());
    }

    #[test]
    fn download_returns_body_or_friendly_errors() {
        let ok = Mock::new(vec![Response { status: 200, body: b"sgb1".to_vec() }]);
        assert_eq!(download(&ok, &cfg()).unwrap(), b"sgb1".to_vec());
        assert_eq!(ok.calls()[0].method, "GET");

        let missing = Mock::new(vec![Response { status: 404, body: Vec::new() }]);
        assert!(download(&missing, &cfg()).unwrap_err().contains("还没有备份"));

        let empty = Mock::new(vec![Response { status: 200, body: Vec::new() }]);
        assert!(download(&empty, &cfg()).unwrap_err().contains("为空"));
    }

    #[test]
    fn config_roundtrip_on_disk() {
        let dir = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../target/test-tmp/webdav");
        let _ = std::fs::create_dir_all(&dir);
        assert!(crate::paths::set_files_dir(dir), "注入测试目录失败");

        let mut cfg = cfg();
        cfg.auto_backup = true;
        save_config(&cfg).expect("save");
        let loaded = load_config();
        assert_eq!(loaded, cfg);
        assert!(std::path::Path::new(&config_path()).exists());
    }

    #[test]
    fn display_url_masks_password() {
        let shown = cfg().display_url();
        assert!(shown.contains("me@"), "shown = {shown}");
        assert!(!shown.contains("p@ss"), "密码不能出现在展示串里");
    }
}
