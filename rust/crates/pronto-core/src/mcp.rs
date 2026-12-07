//! 本地 MCP Streamable HTTP 服务。
//!
//! 服务只使用 `std::net`，默认监听 127.0.0.1；[`start_on`] 可配置监听地址。
//! 支持 JSON/SSE POST 响应、GET SSE keepalive、会话删除、通知和 UI 注入的记忆写入器。
//! 除 `GET /health`（以及不带会话头的兼容 `GET /` 探活）外，所有请求都必须带
//! `Authorization: Bearer <token>`；token 由 [`load_or_create_token`] 生成并落在
//! 应用私有目录 `mcp_token.txt`，设置页可查看/重置。

use std::collections::HashMap;
use std::io::{Read, Write};
use std::net::{TcpListener, TcpStream};
use std::sync::atomic::{AtomicBool, AtomicU16, Ordering};
use std::sync::{Arc, LazyLock, Mutex};
use std::thread::JoinHandle;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use crate::model::Memory;

/// 默认端口（对齐 AgentPrefs.mcpPort 默认值）。
pub const DEFAULT_PORT: u16 = 8711;

const LATEST_PROTOCOL_VERSION: &str = "2025-11-25";
const SUPPORTED_PROTOCOL_VERSIONS: [&str; 4] = [
    "2024-11-05",
    "2025-03-26",
    "2025-06-18",
    "2025-11-25",
];
const MAX_HEADER_BYTES: usize = 64 * 1024;
const MAX_BODY_BYTES: usize = 1024 * 1024;
const SSE_KEEPALIVE: Duration = Duration::from_secs(1);

static RUNNING: AtomicBool = AtomicBool::new(false);
/// 实际绑定端口（`start(0)` 时和传入值不同），`stop()` 用它唤醒 accept 循环。
static BOUND_PORT: AtomicU16 = AtomicU16::new(0);
static BOUND_IP: LazyLock<Mutex<String>> =
    LazyLock::new(|| Mutex::new(String::from("127.0.0.1")));
static HANDLE: Mutex<Option<JoinHandle<()>>> = Mutex::new(None);
static STOP_FLAG: Mutex<Option<Arc<AtomicBool>>> = Mutex::new(None);
static SERVICE_LOCK: Mutex<()> = Mutex::new(());

/// UI 层注入的记忆快照，供 tools/call 使用。
static SNAPSHOT: Mutex<Vec<Memory>> = Mutex::new(Vec::new());

/// 当前会话的访问 token（`start` 时注入；空 = 未配置）。
static TOKEN: Mutex<String> = Mutex::new(String::new());

/// UI 注入的记忆写入器。写入器负责持久化，并返回数据库生成的记忆 id。
pub type MemoryWriter = dyn Fn(&Memory) -> Result<i64, String> + Send + Sync;
static MEMORY_WRITER: Mutex<Option<Arc<MemoryWriter>>> = Mutex::new(None);

#[derive(Debug, Clone)]
struct McpSession {
    protocol_version: &'static str,
}

static SESSIONS: LazyLock<Mutex<HashMap<String, McpSession>>> =
    LazyLock::new(|| Mutex::new(HashMap::new()));

/// token 落盘文件名（应用私有目录）。
pub const TOKEN_FILE: &str = "mcp_token.txt";

/// 由 UI（Store）在启动 MCP 前/数据变更后调用。
pub fn set_snapshot(memories: Vec<Memory>) {
    if let Ok(mut snapshot) = SNAPSHOT.lock() {
        *snapshot = memories;
    }
}

pub fn snapshot_count() -> usize {
    SNAPSHOT.lock().map(|s| s.len()).unwrap_or(0)
}

/// 注入记忆写入器。回调应在成功后返回已持久化记忆的 id。
///
/// 调用期间不持有写入器锁，因此回调可以安全地更新 UI 快照或调用其他 MCP API。
pub fn set_memory_writer<F>(writer: F)
where
    F: Fn(&Memory) -> Result<i64, String> + Send + Sync + 'static,
{
    let mut slot = MEMORY_WRITER.lock().unwrap_or_else(|e| e.into_inner());
    *slot = Some(Arc::new(writer));
}

/// 移除记忆写入器；之后 `memory_save` 会明确返回错误。
pub fn clear_memory_writer() {
    let mut slot = MEMORY_WRITER.lock().unwrap_or_else(|e| e.into_inner());
    *slot = None;
}

fn memory_writer() -> Option<Arc<MemoryWriter>> {
    MEMORY_WRITER
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .clone()
}

fn search_snapshot(query: &str) -> Vec<Memory> {
    let q = query.trim().to_lowercase();
    let mut items = SNAPSHOT
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .clone();
    items.sort_by(|a, b| b.updated_at.cmp(&a.updated_at));
    if q.is_empty() {
        return items;
    }
    items
        .into_iter()
        .filter(|m| {
            let hay = format!(
                "{} {} {} {}",
                m.title,
                m.content,
                m.tags.join(" "),
                m.links.join(" ")
            )
            .to_lowercase();
            hay.contains(&q)
        })
        .collect()
}

fn list_snapshot(limit: usize) -> Vec<Memory> {
    let mut items = SNAPSHOT
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .clone();
    items.sort_by(|a, b| b.updated_at.cmp(&a.updated_at));
    items.truncate(limit.max(1).min(50));
    items
}

/// 与 Kotlin 工具一致：默认值由调用方指定，范围限制在 1..=50。
fn tool_limit(args: &serde_json::Value, default: usize) -> usize {
    let requested = args
        .get("limit")
        .and_then(serde_json::Value::as_i64)
        .map(|limit| limit.max(1) as usize)
        .or_else(|| {
            args.get("limit")
                .and_then(serde_json::Value::as_u64)
                .map(|limit| limit.max(1).min(50) as usize)
        })
        .unwrap_or(default);
    requested.max(1).min(50)
}

/// 启动结果。
#[derive(Debug, Clone, PartialEq)]
pub enum McpStartError {
    AlreadyRunning,
    BindFailed(String),
    /// 没配置 token：拒绝启动（P0-3，避免裸奔的本地端口）。
    MissingToken,
}

/// 启动 MCP HTTP 服务，只监听 127.0.0.1；成功返回实际端口（0 = 系统分配）。
///
/// `token` 为空或长度小于 8 时拒绝启动：没有 token 等于把记忆库接口公开。
pub fn start(port: u16, token: &str) -> Result<u16, McpStartError> {
    start_on("127.0.0.1", port, token)
}

/// 启动 MCP HTTP 服务并指定监听地址（例如 `127.0.0.1`、`0.0.0.0` 或 `::1`）。
pub fn start_on(bind_ip: &str, port: u16, token: &str) -> Result<u16, McpStartError> {
    let _service = SERVICE_LOCK.lock().unwrap_or_else(|e| e.into_inner());
    let token = token.trim().to_string();
    if token.len() < 8 {
        return Err(McpStartError::MissingToken);
    }
    if RUNNING.swap(true, Ordering::SeqCst) {
        return Err(McpStartError::AlreadyRunning);
    }

    let listener = TcpListener::bind((bind_ip, port)).map_err(|e| {
        RUNNING.store(false, Ordering::SeqCst);
        McpStartError::BindFailed(e.to_string())
    })?;
    listener.set_nonblocking(true).map_err(|e| {
        RUNNING.store(false, Ordering::SeqCst);
        McpStartError::BindFailed(format!("failed to configure MCP listener: {e}"))
    })?;
    let actual = listener
        .local_addr()
        .map(|a| a.port())
        .unwrap_or(port);
    BOUND_PORT.store(actual, Ordering::SeqCst);
    *BOUND_IP.lock().unwrap_or_else(|e| e.into_inner()) = bind_ip.to_string();
    *TOKEN.lock().unwrap_or_else(|e| e.into_inner()) = token;
    SESSIONS.lock().unwrap_or_else(|e| e.into_inner()).clear();

    let stop = Arc::new(AtomicBool::new(false));
    *STOP_FLAG.lock().unwrap_or_else(|e| e.into_inner()) = Some(stop.clone());
    let accept_stop = stop.clone();
    let handle = std::thread::Builder::new()
        .name("pronto-mcp-accept".into())
        .spawn(move || {
            for stream in listener.incoming() {
                if accept_stop.load(Ordering::SeqCst) {
                    break;
                }
                match stream {
                    Ok(stream) => {
                        let worker_stop = accept_stop.clone();
                        // 每个连接独立 worker；GET SSE 不会阻塞 accept 或其他 POST。
                        let _ = std::thread::Builder::new()
                            .name("pronto-mcp-client".into())
                            .spawn(move || {
                                let _ = handle_client(stream, worker_stop);
                            });
                    }
                    Err(error) if error.kind() == std::io::ErrorKind::WouldBlock => {
                        std::thread::sleep(Duration::from_millis(10));
                    }
                    Err(_) => break,
                }
            }
            // 旧 listener 的收尾不能把刚重启的新服务误置为停止。
            if stop_is_current(&accept_stop) {
                RUNNING.store(false, Ordering::SeqCst);
                if let Ok(mut slot) = STOP_FLAG.lock() {
                    if slot.as_ref().is_some_and(|s| Arc::ptr_eq(s, &accept_stop)) {
                        *slot = None;
                    }
                }
            }
        })
        .map_err(|e| {
            RUNNING.store(false, Ordering::SeqCst);
            BOUND_PORT.store(0, Ordering::SeqCst);
            *STOP_FLAG.lock().unwrap_or_else(|e| e.into_inner()) = None;
            McpStartError::BindFailed(format!("failed to spawn MCP listener: {e}"))
        })?;

    *HANDLE.lock().unwrap_or_else(|e| e.into_inner()) = Some(handle);
    Ok(actual)
}

fn stop_is_current(stop: &Arc<AtomicBool>) -> bool {
    STOP_FLAG
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .as_ref()
        .is_some_and(|current| Arc::ptr_eq(current, stop))
}

/// 停止服务并等待 accept 线程退出，确保同端口可立即重启。
pub fn stop() {
    let _service = SERVICE_LOCK.lock().unwrap_or_else(|e| e.into_inner());
    RUNNING.store(false, Ordering::SeqCst);
    if let Some(stop) = STOP_FLAG.lock().unwrap_or_else(|e| e.into_inner()).take() {
        stop.store(true, Ordering::SeqCst);
    }
    TOKEN.lock().unwrap_or_else(|e| e.into_inner()).clear();
    SESSIONS.lock().unwrap_or_else(|e| e.into_inner()).clear();

    // 用实际监听地址唤醒 accept 循环；监听外部网卡时不能写死 127.0.0.1。
    let port = BOUND_PORT.swap(0, Ordering::SeqCst);
    let ip = BOUND_IP
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .clone();
    if port != 0 {
        let wake_ip = match ip.as_str() {
            "0.0.0.0" => "127.0.0.1",
            "::" => "::1",
            other => other,
        };
        let _ = TcpStream::connect((wake_ip, port));
    }
    let handle = HANDLE.lock().unwrap_or_else(|e| e.into_inner()).take();
    if let Some(handle) = handle {
        let _ = handle.join();
    }
}

pub fn is_running() -> bool {
    RUNNING.load(Ordering::SeqCst)
}

/// 取本机局域网 IPv4（只做 UDP connect 获取本地地址，不发送网络数据）。
pub fn local_ipv4() -> Option<String> {
    let socket = std::net::UdpSocket::bind("0.0.0.0:0").ok()?;
    socket.connect("8.8.8.8:80").ok()?;
    match socket.local_addr().ok()? {
        std::net::SocketAddr::V4(addr) if !addr.ip().is_unspecified() => Some(addr.ip().to_string()),
        _ => None,
    }
}

#[derive(Debug)]
struct HttpRequest {
    method: String,
    target: String,
    headers: Vec<(String, String)>,
    body: String,
}

impl HttpRequest {
    fn path(&self) -> &str {
        self.target.split('?').next().unwrap_or("/")
    }

    fn header(&self, name: &str) -> Option<&str> {
        header_value(&self.headers, name)
    }

    fn header_values<'a>(&'a self, name: &'a str) -> Vec<&'a str> {
        self.headers
            .iter()
            .filter(|(key, _)| key.eq_ignore_ascii_case(name))
            .map(|(_, value)| value.as_str())
            .collect()
    }
}

fn handle_client(mut stream: TcpStream, stop: Arc<AtomicBool>) -> std::io::Result<()> {
    let _ = stream.set_read_timeout(Some(Duration::from_secs(30)));
    let _ = stream.set_write_timeout(Some(Duration::from_secs(10)));
    let Some(request) = read_request(&mut stream)? else {
        return Ok(());
    };

    // MCP 2025-11-25：有 Origin 时校验来源，防止 DNS rebinding / 恶意网页访问。
    if !origin_is_trusted(&request) {
        return write_error(
            &mut stream,
            "403 Forbidden",
            "untrusted Origin".into(),
            Some(LATEST_PROTOCOL_VERSION),
        );
    }

    // P0-3：除健康检查外一律要 Bearer token。兼容旧 GET / 探活；
    // 一旦客户端带会话头，GET / 就是 MCP SSE 端点。
    let root_sse = request.method == "GET"
        && request.path() == "/"
        && request.header("mcp-session-id").is_some();
    let public = request.method == "GET"
        && (request.path() == "/health" || (request.path() == "/" && !root_sse));
    if !public {
        let token = TOKEN.lock().unwrap_or_else(|e| e.into_inner()).clone();
        if !is_authorized(request.header("authorization"), &token) {
            return write_error(
                &mut stream,
                "401 Unauthorized",
                "unauthorized".into(),
                Some(LATEST_PROTOCOL_VERSION),
            );
        }
    }

    match (request.method.as_str(), request.path()) {
        ("GET", "/") if root_sse => handle_get_sse(&mut stream, &request, &stop),
        ("GET", "/" | "/health") => write_json_response(
            &mut stream,
            "200 OK",
            serde_json::json!({
                "ok": true,
                "service": "shiguang-mcp",
                "version": crate::version_string(),
                "protocol": "mcp-streamable-http/1",
                "running": is_running(),
                "snapshot": snapshot_count(),
            })
            .to_string(),
            &[("MCP-Protocol-Version", LATEST_PROTOCOL_VERSION)],
        ),
        ("POST", "/" | "/mcp" | "/sse") => handle_post(&mut stream, &request),
        ("GET", "/mcp" | "/sse") => handle_get_sse(&mut stream, &request, &stop),
        ("DELETE", "/" | "/mcp" | "/sse") => handle_delete(&mut stream, &request),
        _ => write_error(
            &mut stream,
            "404 Not Found",
            "not found; GET /health or POST /mcp".into(),
            Some(LATEST_PROTOCOL_VERSION),
        ),
    }
}

fn read_request(stream: &mut TcpStream) -> std::io::Result<Option<HttpRequest>> {
    let mut buf = Vec::with_capacity(8192);
    let mut tmp = [0u8; 4096];
    let header_end;
    loop {
        let n = stream.read(&mut tmp)?;
        if n == 0 {
            return Ok(None);
        }
        buf.extend_from_slice(&tmp[..n]);
        if let Some(pos) = find_header_end(&buf) {
            header_end = pos;
            break;
        }
        if buf.len() > MAX_HEADER_BYTES {
            return Err(invalid_data("request header too large"));
        }
    }

    let header = String::from_utf8_lossy(&buf[..header_end]).to_string();
    let mut lines = header.lines();
    let request_line = lines.next().unwrap_or_default();
    let mut parts = request_line.split_whitespace();
    let method = parts.next().unwrap_or("").to_string();
    let target = parts.next().unwrap_or("").to_string();
    let version = parts.next().unwrap_or("");
    if method.is_empty()
        || target.is_empty()
        || !version.starts_with("HTTP/1.")
        || parts.next().is_some()
    {
        return Err(invalid_data("malformed request line"));
    }

    let mut headers = Vec::new();
    let mut content_length = None;
    let mut has_transfer_encoding = false;
    for line in lines {
        let Some((name, value)) = line.split_once(':') else {
            return Err(invalid_data("malformed request header"));
        };
        if name.trim().is_empty() {
            return Err(invalid_data("empty request header name"));
        }
        if name.eq_ignore_ascii_case("transfer-encoding") {
            has_transfer_encoding = true;
        }
        if name.eq_ignore_ascii_case("content-length") {
            let parsed = value
                .trim()
                .parse::<usize>()
                .map_err(|_| invalid_data("invalid Content-Length"))?;
            if content_length.is_some_and(|previous| previous != parsed) {
                return Err(invalid_data("conflicting Content-Length headers"));
            }
            content_length = Some(parsed);
        }
        headers.push((name.trim().to_string(), value.trim().to_string()));
    }
    if has_transfer_encoding {
        return Err(invalid_data("Transfer-Encoding is not supported; use Content-Length"));
    }
    let content_length = content_length.unwrap_or(0);
    if content_length > MAX_BODY_BYTES {
        return Err(invalid_data("request body too large"));
    }

    let mut body_bytes = buf[header_end + 4..].to_vec();
    while body_bytes.len() < content_length {
        let n = stream.read(&mut tmp)?;
        if n == 0 {
            return Err(invalid_data("incomplete request body"));
        }
        body_bytes.extend_from_slice(&tmp[..n]);
    }
    body_bytes.truncate(content_length);
    Ok(Some(HttpRequest {
        method,
        target,
        headers,
        body: String::from_utf8_lossy(&body_bytes).to_string(),
    }))
}

fn invalid_data(message: &'static str) -> std::io::Error {
    std::io::Error::new(std::io::ErrorKind::InvalidData, message)
}

fn origin_is_trusted(request: &HttpRequest) -> bool {
    match request.header_values("origin").as_slice() {
        [] => true,
        [origin] => is_trusted_origin(origin),
        _ => false,
    }
}

/// 允许本地 WebView/开发服务器以及 Dioxus 桌面自定义协议，只信任回环主机。
fn is_trusted_origin(origin: &str) -> bool {
    let origin = origin.trim();
    if origin.eq_ignore_ascii_case("null") {
        return true;
    }
    let Some((scheme, authority)) = origin.split_once("://") else {
        return false;
    };
    if !matches!(
        scheme.to_ascii_lowercase().as_str(),
        "http" | "https" | "app" | "dioxus" | "ipc" | "tauri" | "asset"
    ) || authority.is_empty()
        || authority
            .bytes()
            .any(|byte| matches!(byte, b'/' | b'?' | b'#' | b'@'))
    {
        return false;
    }

    let (host, port) = if let Some(authority) = authority.strip_prefix('[') {
        let Some(close) = authority.find(']') else {
            return false;
        };
        let host = &authority[..close];
        let remainder = &authority[close + 1..];
        let port = if remainder.is_empty() {
            None
        } else {
            Some(remainder.strip_prefix(':').unwrap_or(remainder))
        };
        (host, port)
    } else if let Some((host, port)) = authority.rsplit_once(':') {
        (host, Some(port))
    } else {
        (authority, None)
    };
    if port.is_some_and(|port| port.is_empty() || !port.bytes().all(|b| b.is_ascii_digit())) {
        return false;
    }
    if port.is_some_and(|port| port.parse::<u16>().is_err()) {
        return false;
    }

    let host = host.trim_end_matches('.').to_ascii_lowercase();
    host == "localhost"
        || host == "127.0.0.1"
        || host == "::1"
        || host.ends_with(".localhost")
}

fn is_json_content_type(request: &HttpRequest) -> bool {
    match request.header_values("content-type").as_slice() {
        [value] => value
            .split(';')
            .next()
            .is_some_and(|media_type| media_type.trim().eq_ignore_ascii_case("application/json")),
        _ => false,
    }
}

fn handle_post(stream: &mut TcpStream, request: &HttpRequest) -> std::io::Result<()> {
    if !is_json_content_type(request) {
        return write_error(
            stream,
            "415 Unsupported Media Type",
            "Content-Type must be application/json".into(),
            Some(LATEST_PROTOCOL_VERSION),
        );
    }
    let accept = request
        .header_values("accept")
        .join(",");
    // Streamable HTTP 要求 POST 同时接受 JSON 和 SSE。
    if !accepts_media_type(&accept, "application/json")
        || !accepts_media_type(&accept, "text/event-stream")
    {
        return write_error(
            stream,
            "406 Not Acceptable",
            "Accept must list both application/json and text/event-stream".into(),
            Some(LATEST_PROTOCOL_VERSION),
        );
    }

    let header_version = match protocol_version_header(request) {
        Ok(version) => version,
        Err(message) => return write_error(stream, "400 Bad Request", message, None),
    };
    let supplied_session = match session_id_header(request) {
        Ok(session) => session,
        Err(message) => return write_error(stream, "400 Bad Request", message, None),
    };
    let session_version = supplied_session.as_deref().and_then(session_version);
    if supplied_session.is_some() && session_version.is_none() {
        return write_error(
            stream,
            "404 Not Found",
            "unknown Mcp-Session-Id".into(),
            header_version,
        );
    }
    if let (Some(header), Some(session)) = (header_version, session_version) {
        if header != session {
            return write_error(
                stream,
                "400 Bad Request",
                "MCP-Protocol-Version does not match the session protocol version".into(),
                Some(session),
            );
        }
    }
    let default_version = header_version
        .or(session_version)
        .unwrap_or(LATEST_PROTOCOL_VERSION);
    let dispatch = dispatch_jsonrpc(&request.body, default_version);

    let mut response_session = supplied_session;
    if dispatch.initialize {
        response_session = Some(create_session(dispatch.protocol_version));
    }

    let session_value = response_session.as_deref().unwrap_or("");
    let mut extra_headers = vec![("MCP-Protocol-Version", dispatch.protocol_version)];
    if !session_value.is_empty() {
        extra_headers.push(("Mcp-Session-Id", session_value));
    }

    let Some(response) = dispatch.response else {
        // JSON-RPC notification（包括全是 notification 的 batch）没有响应体。
        return write_empty_response(stream, "202 Accepted", &extra_headers);
    };

    let content_type = preferred_response_type(&accept);
    let body = if content_type == "text/event-stream" {
        format!("event: message\ndata: {response}\n\n")
    } else {
        response.to_string()
    };
    write_response(
        stream,
        "200 OK",
        Some(content_type),
        &body,
        &extra_headers,
    )
}

fn handle_get_sse(
    stream: &mut TcpStream,
    request: &HttpRequest,
    stop: &AtomicBool,
) -> std::io::Result<()> {
    let supplied_session = match session_id_header(request) {
        Ok(Some(session)) => session,
        Ok(None) => {
            return write_error(
                stream,
                "400 Bad Request",
                "Mcp-Session-Id is required for GET SSE".into(),
                None,
            )
        }
        Err(message) => return write_error(stream, "400 Bad Request", message, None),
    };
    let Some(session) = session_version(&supplied_session) else {
        return write_error(
            stream,
            "404 Not Found",
            "unknown Mcp-Session-Id".into(),
            None,
        );
    };
    match protocol_version_header(request) {
        Ok(Some(version)) if version != session => {
            return write_error(
                stream,
                "400 Bad Request",
                "MCP-Protocol-Version does not match the session protocol version".into(),
                Some(session),
            );
        }
        Ok(_) => {}
        Err(message) => return write_error(stream, "400 Bad Request", message, None),
    }

    write!(
        stream,
        "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-cache\r\nConnection: keep-alive\r\nX-Accel-Buffering: no\r\nMcp-Session-Id: {}\r\nMCP-Protocol-Version: {}\r\n\r\n",
        supplied_session, session
    )?;
    stream.write_all(b": keepalive\n\n")?;
    stream.flush()?;

    while !stop.load(Ordering::SeqCst) && session_exists(&supplied_session) {
        std::thread::sleep(SSE_KEEPALIVE);
        if stop.load(Ordering::SeqCst) || !session_exists(&supplied_session) {
            break;
        }
        stream.write_all(b": keepalive\n\n")?;
        stream.flush()?;
    }
    Ok(())
}

fn handle_delete(stream: &mut TcpStream, request: &HttpRequest) -> std::io::Result<()> {
    let header_version = match protocol_version_header(request) {
        Ok(version) => version,
        Err(message) => return write_error(stream, "400 Bad Request", message, None),
    };
    let supplied_session = match session_id_header(request) {
        Ok(Some(session)) => session,
        Ok(None) => {
            return write_error(
                stream,
                "400 Bad Request",
                "Mcp-Session-Id is required for DELETE".into(),
                header_version,
            )
        }
        Err(message) => return write_error(stream, "400 Bad Request", message, None),
    };
    let Some(session_version) = session_version(&supplied_session) else {
        return write_error(
            stream,
            "404 Not Found",
            "unknown Mcp-Session-Id".into(),
            header_version,
        );
    };
    if header_version.is_some_and(|version| version != session_version) {
        return write_error(
            stream,
            "400 Bad Request",
            "MCP-Protocol-Version does not match the session protocol version".into(),
            Some(session_version),
        );
    }
    let removed = SESSIONS
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .remove(&supplied_session);
    let Some(session) = removed else {
        return write_error(
            stream,
            "404 Not Found",
            "unknown Mcp-Session-Id".into(),
            header_version,
        );
    };
    write_empty_response(
        stream,
        "200 OK",
        &[("MCP-Protocol-Version", session.protocol_version)],
    )
}

fn protocol_version_header(request: &HttpRequest) -> Result<Option<&'static str>, String> {
    let Some(value) = request.header("mcp-protocol-version") else {
        return Ok(None);
    };
    supported_protocol_version(value.trim()).map(Some).ok_or_else(|| {
        format!(
            "unsupported MCP-Protocol-Version: {value}; supported: {}",
            SUPPORTED_PROTOCOL_VERSIONS.join(", ")
        )
    })
}

fn session_id_header(request: &HttpRequest) -> Result<Option<String>, String> {
    let values = request.header_values("mcp-session-id");
    match values.as_slice() {
        [] => Ok(None),
        [value] if !value.trim().is_empty() => Ok(Some(value.trim().to_string())),
        [_] => Err("Mcp-Session-Id must not be empty".into()),
        _ => Err("multiple Mcp-Session-Id headers are not allowed".into()),
    }
}

fn supported_protocol_version(value: &str) -> Option<&'static str> {
    SUPPORTED_PROTOCOL_VERSIONS
        .iter()
        .copied()
        .find(|supported| *supported == value)
}

fn negotiated_protocol_version(requested: Option<&str>) -> &'static str {
    requested
        .and_then(supported_protocol_version)
        .unwrap_or(LATEST_PROTOCOL_VERSION)
}

fn create_session(protocol_version: &'static str) -> String {
    let id = format!("shiguang-{}", crate::backup::random_password(16));
    SESSIONS
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .insert(id.clone(), McpSession { protocol_version });
    id
}

fn session_version(id: &str) -> Option<&'static str> {
    SESSIONS
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .get(id)
        .map(|session| session.protocol_version)
}

fn session_exists(id: &str) -> bool {
    SESSIONS
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .contains_key(id)
}

fn accepts_media_type(accept: &str, target: &str) -> bool {
    accept
        .split(',')
        .filter_map(media_range)
        .any(|(range, quality)| quality > 0.0 && media_range_matches(&range, target))
}

fn preferred_response_type(accept: &str) -> &'static str {
    let mut best = ("application/json", 0.0_f32);
    for (range, quality) in accept.split(',').filter_map(media_range) {
        let candidate = if media_range_matches(&range, "text/event-stream") {
            Some("text/event-stream")
        } else if media_range_matches(&range, "application/json") {
            Some("application/json")
        } else {
            None
        };
        if let Some(candidate) = candidate {
            if quality > best.1 {
                best = (candidate, quality);
            }
        }
    }
    best.0
}

fn media_range(value: &str) -> Option<(String, f32)> {
    let mut parts = value.split(';');
    let media_type = parts.next()?.trim().to_ascii_lowercase();
    if media_type.is_empty() {
        return None;
    }
    let mut quality = 1.0;
    for parameter in parts {
        let Some((name, value)) = parameter.split_once('=') else {
            continue;
        };
        if name.trim().eq_ignore_ascii_case("q") {
            quality = value.trim().parse::<f32>().ok()?;
        }
    }
    Some((media_type, quality.clamp(0.0, 1.0)))
}

fn media_range_matches(range: &str, target: &str) -> bool {
    range == "*/*"
        || range == target
        || range.split_once('/').is_some_and(|(kind, subtype)| {
            subtype == "*" && target.split_once('/').is_some_and(|(target_kind, _)| target_kind == kind)
        })
}

fn write_json_response(
    stream: &mut TcpStream,
    status: &str,
    body: String,
    extra_headers: &[(&str, &str)],
) -> std::io::Result<()> {
    write_response(
        stream,
        status,
        Some("application/json; charset=utf-8"),
        &body,
        extra_headers,
    )
}

fn write_empty_response(
    stream: &mut TcpStream,
    status: &str,
    extra_headers: &[(&str, &str)],
) -> std::io::Result<()> {
    write_response(stream, status, None, "", extra_headers)
}

fn write_error(
    stream: &mut TcpStream,
    status: &str,
    message: String,
    protocol_version: Option<&str>,
) -> std::io::Result<()> {
    let body = serde_json::json!({ "error": message }).to_string();
    let mut headers = Vec::new();
    if let Some(version) = protocol_version {
        headers.push(("MCP-Protocol-Version", version));
    }
    if status == "401 Unauthorized" {
        headers.push(("WWW-Authenticate", "Bearer"));
    }
    write_json_response(stream, status, body, &headers)
}

fn write_response(
    stream: &mut TcpStream,
    status: &str,
    content_type: Option<&str>,
    body: &str,
    extra_headers: &[(&str, &str)],
) -> std::io::Result<()> {
    write!(stream, "HTTP/1.1 {status}\r\n")?;
    if let Some(content_type) = content_type {
        write!(stream, "Content-Type: {content_type}\r\n")?;
    }
    write!(stream, "Content-Length: {}\r\n", body.len())?;
    write!(stream, "Connection: close\r\n")?;
    for (name, value) in extra_headers {
        write!(stream, "{name}: {value}\r\n")?;
    }
    write!(stream, "\r\n")?;
    stream.write_all(body.as_bytes())?;
    stream.flush()
}

fn find_header_end(buf: &[u8]) -> Option<usize> {
    buf.windows(4).position(|w| w == b"\r\n\r\n")
}

/// 从请求头里取某个头的值（大小写不敏感，返回 trim 后的原值）。
fn header_value<'a>(headers: &'a [(String, String)], name: &str) -> Option<&'a str> {
    headers
        .iter()
        .find(|(key, _)| key.eq_ignore_ascii_case(name))
        .map(|(_, value)| value.as_str())
}

/// 校验 `Authorization: Bearer <token>`（常数时间比较）。
pub fn is_authorized(header: Option<&str>, token: &str) -> bool {
    let token = token.trim();
    if token.is_empty() {
        return false;
    }
    let Some(raw) = header else {
        return false;
    };
    let raw = raw.trim();
    let Some((scheme, rest)) = raw.split_once(' ') else {
        return false;
    };
    if !scheme.eq_ignore_ascii_case("bearer") {
        return false;
    }
    crate::pin::constant_time_eq(rest.trim().as_bytes(), token.as_bytes())
}

/// 重新生成 token 并落盘（正在运行的服务需要重启才生效）。
pub fn reset_token() -> String {
    let token = crate::backup::random_password(24);
    let _ = std::fs::write(crate::paths::file(TOKEN_FILE), &token);
    token
}

/// 读取（不存在则生成并落盘）MCP token。长度 48 位 hex，等价 24 字节随机。
pub fn load_or_create_token() -> String {
    let path = crate::paths::file(TOKEN_FILE);
    if let Ok(text) = std::fs::read_to_string(&path) {
        let token = text.trim().to_string();
        if token.len() >= 16 {
            return token;
        }
    }
    let token = crate::backup::random_password(24);
    let _ = std::fs::write(&path, &token);
    token
}

/// 使用真实 TCP 请求探测健康检查、initialize 和 tools/list。
///
/// 该函数连接 127.0.0.1；绑定 `0.0.0.0` 时同样适用。成功返回 `Ok(())`，
/// 网络、鉴权、HTTP 或协议检查失败时返回可展示的错误文本。
pub fn self_test(port: u16, token: &str) -> Result<(), String> {
    let token = token.trim();
    if token.is_empty() {
        return Err("MCP token 为空".into());
    }

    let health = probe(port, "GET", "/health", None, &[], token)
        .map_err(|e| format!("health probe failed: {e}"))?;
    ensure_status(&health, 200, "health")?;
    let health_json = parse_json_body(&health, "health")?;
    if health_json.get("ok").and_then(serde_json::Value::as_bool) != Some(true) {
        return Err("health response does not contain ok=true".into());
    }

    let initialize = serde_json::json!({
        "jsonrpc": "2.0",
        "id": 1,
        "method": "initialize",
        "params": {
            "protocolVersion": LATEST_PROTOCOL_VERSION,
            "capabilities": {},
            "clientInfo": { "name": "pronto-self-test", "version": "1" }
        }
    })
    .to_string();
    let init = probe(
        port,
        "POST",
        "/mcp",
        Some(&initialize),
        &[("Accept", "application/json, text/event-stream")],
        token,
    )
    .map_err(|e| format!("initialize probe failed: {e}"))?;
    ensure_status(&init, 200, "initialize")?;
    let init_json = parse_json_body(&init, "initialize")?;
    let protocol_version = init_json
        .pointer("/result/protocolVersion")
        .and_then(serde_json::Value::as_str)
        .ok_or_else(|| "initialize response has no result.protocolVersion".to_string())?;
    if supported_protocol_version(protocol_version).is_none() {
        return Err(format!("initialize returned unsupported protocol {protocol_version}"));
    }

    let session = probe_header(&init, "mcp-session-id");
    let mut tools_headers = vec![
        ("Accept", "application/json, text/event-stream"),
        ("MCP-Protocol-Version", protocol_version),
    ];
    if let Some(session) = session.as_deref() {
        tools_headers.push(("Mcp-Session-Id", session));
    }
    let tools_body = serde_json::json!({
        "jsonrpc": "2.0",
        "id": 2,
        "method": "tools/list",
        "params": {}
    })
    .to_string();
    let tools = probe(port, "POST", "/mcp", Some(&tools_body), &tools_headers, token)
        .map_err(|e| format!("tools/list probe failed: {e}"))?;
    ensure_status(&tools, 200, "tools/list")?;
    let tools_json = parse_json_body(&tools, "tools/list")?;
    let names = tools_json
        .pointer("/result/tools")
        .and_then(serde_json::Value::as_array)
        .ok_or_else(|| "tools/list response has no result.tools array".to_string())?;
    if !names.iter().any(|tool| {
        tool.get("name").and_then(serde_json::Value::as_str) == Some("memory_search")
    }) {
        return Err("tools/list response does not contain memory_search".into());
    }
    Ok(())
}

#[derive(Debug)]
struct ProbeResponse {
    status: u16,
    headers: Vec<(String, String)>,
    body: String,
}

fn probe(
    port: u16,
    method: &str,
    path: &str,
    body: Option<&str>,
    headers: &[(&str, &str)],
    token: &str,
) -> Result<ProbeResponse, String> {
    let address = format!("127.0.0.1:{port}")
        .parse::<std::net::SocketAddr>()
        .map_err(|e| e.to_string())?;
    let mut stream = TcpStream::connect_timeout(&address, Duration::from_secs(3))
        .map_err(|e| e.to_string())?;
    let _ = stream.set_read_timeout(Some(Duration::from_secs(5)));
    let _ = stream.set_write_timeout(Some(Duration::from_secs(5)));
    let mut request = format!(
        "{method} {path} HTTP/1.1\r\nHost: 127.0.0.1\r\nAuthorization: Bearer {token}\r\nConnection: close\r\n"
    );
    for (name, value) in headers {
        request.push_str(&format!("{name}: {value}\r\n"));
    }
    let body = body.unwrap_or("");
    if body.is_empty() {
        request.push_str("Content-Length: 0\r\n\r\n");
    } else {
        request.push_str(&format!(
            "Content-Type: application/json\r\nContent-Length: {}\r\n\r\n{body}",
            body.len()
        ));
    }
    stream
        .write_all(request.as_bytes())
        .map_err(|e| e.to_string())?;
    let mut response = String::new();
    stream
        .read_to_string(&mut response)
        .map_err(|e| e.to_string())?;
    parse_probe_response(&response)
}

fn parse_probe_response(raw: &str) -> Result<ProbeResponse, String> {
    let header_end = find_header_end(raw.as_bytes())
        .ok_or_else(|| "incomplete HTTP response headers".to_string())?;
    let header = String::from_utf8_lossy(&raw.as_bytes()[..header_end]).to_string();
    let mut lines = header.lines();
    let status = lines
        .next()
        .and_then(|line| line.split_whitespace().nth(1))
        .and_then(|status| status.parse::<u16>().ok())
        .ok_or_else(|| "malformed HTTP status line".to_string())?;
    let mut headers = Vec::new();
    for line in lines {
        let Some((name, value)) = line.split_once(':') else {
            return Err("malformed HTTP response header".into());
        };
        headers.push((name.trim().to_string(), value.trim().to_string()));
    }
    Ok(ProbeResponse {
        status,
        headers,
        body: raw[header_end + 4..].to_string(),
    })
}

fn probe_header(response: &ProbeResponse, name: &str) -> Option<String> {
    header_value(&response.headers, name).map(str::to_string)
}

fn ensure_status(response: &ProbeResponse, expected: u16, operation: &str) -> Result<(), String> {
    if response.status == expected {
        Ok(())
    } else {
        Err(format!(
            "{operation} returned HTTP {}: {}",
            response.status, response.body
        ))
    }
}

fn parse_json_body(response: &ProbeResponse, operation: &str) -> Result<serde_json::Value, String> {
    let content_type = probe_header(response, "content-type").unwrap_or_default();
    if !content_type.starts_with("application/json") {
        return Err(format!(
            "{operation} returned Content-Type {content_type}, expected application/json"
        ));
    }
    serde_json::from_str(&response.body).map_err(|e| format!("{operation} returned invalid JSON: {e}"))
}

fn memory_brief(m: &Memory) -> serde_json::Value {
    let title = if m.title.is_empty() {
        m.content.chars().take(60).collect::<String>()
    } else {
        m.title.clone()
    };
    serde_json::json!({
        "id": m.id,
        "title": title,
        "category": m.category,
        "groupId": m.group_id,
        "updatedAt": m.updated_at,
        "hasReminder": m.has_reminder(),
        "tags": m.tags,
        "links": m.links,
    })
}

fn resource_index() -> String {
    let items: Vec<_> = list_snapshot(50).iter().map(memory_brief).collect();
    serde_json::to_string_pretty(&serde_json::json!({ "memories": items }))
        .unwrap_or_else(|_| "[]".into())
}

fn resource_welcome() -> String {
    "# 拾光 MCP\n\n本地记忆库查询与写入。\n\n- tools: memory_search / memory_list / memory_get / memory_save\n- resources: memory://index memory://welcome memory://config\n- 先读 memory://index 再 memory_get\n".into()
}

fn resource_config() -> String {
    serde_json::to_string_pretty(&serde_json::json!({
        "service": "shiguang-mcp",
        "version": crate::version_string(),
        "port": BOUND_PORT.load(Ordering::SeqCst),
        "snapshotCount": snapshot_count(),
        "readOnly": memory_writer().is_none(),
    }))
    .unwrap_or_else(|_| "{}".into())
}

#[derive(Debug)]
struct RpcDispatch {
    response: Option<serde_json::Value>,
    protocol_version: &'static str,
    initialize: bool,
}

/// JSON-RPC 2.0 分发；`None` 表示 notification，不应产生响应体。
fn dispatch_jsonrpc(body: &str, default_protocol: &'static str) -> RpcDispatch {
    if body.trim_start().starts_with('[') {
        if let Ok(array) = serde_json::from_str::<Vec<serde_json::Value>>(body) {
            if array.is_empty() {
                return RpcDispatch {
                    response: Some(jsonrpc_error(
                        Some(serde_json::Value::Null),
                        -32600,
                        "invalid request: empty batch".into(),
                    )),
                    protocol_version: default_protocol,
                    initialize: false,
                };
            }
            let responses: Vec<_> = array
                .iter()
                .filter_map(|request| dispatch_one(request, default_protocol))
                .collect();
            return RpcDispatch {
                response: if responses.is_empty() {
                    None
                } else {
                    Some(serde_json::Value::Array(responses))
                },
                protocol_version: default_protocol,
                initialize: false,
            };
        }
    }
    match serde_json::from_str::<serde_json::Value>(body) {
        Ok(request) => {
            let initialize = request.get("method").and_then(serde_json::Value::as_str)
                == Some("initialize")
                && request.get("id").is_some();
            let protocol_version = if initialize {
                negotiated_protocol_version(
                    request.pointer("/params/protocolVersion").and_then(serde_json::Value::as_str),
                )
            } else {
                default_protocol
            };
            RpcDispatch {
                response: dispatch_one(&request, protocol_version),
                protocol_version,
                initialize: initialize && request.get("id").is_some(),
            }
        }
        Err(error) => RpcDispatch {
            response: Some(jsonrpc_error(
                Some(serde_json::Value::Null),
                -32700,
                format!("parse error: {error}"),
            )),
            protocol_version: default_protocol,
            initialize: false,
        },
    }
}

fn dispatch_one(
    request: &serde_json::Value,
    protocol_version: &'static str,
) -> Option<serde_json::Value> {
    let Some(object) = request.as_object() else {
        return Some(jsonrpc_error(
            Some(serde_json::Value::Null),
            -32600,
            "invalid request: expected an object".into(),
        ));
    };
    let id = object.get("id").cloned();
    let is_notification = !object.contains_key("id");
    let Some(method) = object.get("method").and_then(serde_json::Value::as_str) else {
        return Some(jsonrpc_error(
            Some(serde_json::Value::Null),
            -32600,
            "invalid request: method must be a string".into(),
        ));
    };

    let result: Result<serde_json::Value, (i64, String)> = match method {
        "initialize" => Ok(serde_json::json!({
            "protocolVersion": protocol_version,
            "capabilities": {
                "tools": { "listChanged": false },
                "resources": { "subscribe": false, "listChanged": false }
            },
            "serverInfo": { "name": "shiguang-mcp", "version": crate::version_string() },
            "instructions": "拾光 MCP：可搜索、列出、读取和保存记忆。先用 memory_search 或 memory_list 定位，再用 memory_get 读取正文；memory_save 会通过应用写入器持久化。",
        })),
        "notifications/initialized" | "initialized" => Ok(serde_json::json!({})),
        "ping" => Ok(serde_json::json!({})),
        "tools/list" => Ok(serde_json::json!({
            "tools": [
                {
                    "name": "memory_search",
                    "title": "搜索记忆",
                    "description": "按关键词搜索可见记忆（标题/内容/标签/链接）",
                    "inputSchema": {
                        "type": "object",
                        "properties": {
                            "query": { "type": "string", "description": "关键词" },
                            "limit": { "type": "integer", "minimum": 1, "maximum": 50, "default": 20 }
                        },
                        "required": ["query"]
                    },
                    "annotations": {
                        "title": "搜索记忆",
                        "readOnlyHint": true,
                        "destructiveHint": false,
                        "idempotentHint": true,
                        "openWorldHint": false
                    }
                },
                {
                    "name": "memory_list",
                    "title": "列出记忆",
                    "description": "按更新时间列出最近记忆",
                    "inputSchema": {
                        "type": "object",
                        "properties": {
                            "limit": { "type": "integer", "minimum": 1, "maximum": 50, "default": 10 }
                        }
                    },
                    "annotations": {
                        "title": "列出记忆",
                        "readOnlyHint": true,
                        "destructiveHint": false,
                        "idempotentHint": true,
                        "openWorldHint": false
                    }
                },
                {
                    "name": "memory_get",
                    "title": "读取记忆",
                    "description": "按 id 读取单条记忆正文",
                    "inputSchema": {
                        "type": "object",
                        "properties": { "id": { "type": "integer" } },
                        "required": ["id"]
                    },
                    "annotations": {
                        "title": "读取记忆",
                        "readOnlyHint": true,
                        "destructiveHint": false,
                        "idempotentHint": true,
                        "openWorldHint": false
                    }
                },
                {
                    "name": "memory_save",
                    "title": "保存记忆",
                    "description": "通过 UI 注入的写入器保存记忆，成功后返回记忆 id",
                    "inputSchema": {
                        "type": "object",
                        "properties": {
                            "title": { "type": "string", "description": "可选；缺省时从正文生成" },
                            "content": { "type": "string" },
                            "link": { "type": "string", "description": "可选关联链接" }
                        },
                        "required": ["content"]
                    },
                    "annotations": {
                        "title": "保存记忆",
                        "readOnlyHint": false,
                        "destructiveHint": false,
                        "idempotentHint": false,
                        "openWorldHint": false
                    }
                }
            ]
        })),
        "tools/call" => Ok(tool_call(request)),
        "resources/list" => Ok(serde_json::json!({
            "resources": [
                { "uri": "memory://index", "name": "记忆索引", "mimeType": "application/json",
                  "description": "最近可见记忆 id/标题索引" },
                { "uri": "memory://welcome", "name": "使用说明", "mimeType": "text/markdown" },
                { "uri": "memory://config", "name": "生效配置", "mimeType": "application/json" }
            ]
        })),
        "resources/read" => {
            let uri = request
                .pointer("/params/uri")
                .and_then(serde_json::Value::as_str)
                .unwrap_or("");
            let (text, mime) = match uri {
                "memory://index" => (resource_index(), "application/json"),
                "memory://welcome" => (resource_welcome(), "text/markdown"),
                "memory://config" => (resource_config(), "application/json"),
                other => {
                    return if is_notification {
                        None
                    } else {
                        Some(jsonrpc_error(
                            id,
                            -32002,
                            format!("resource not found: {other}"),
                        ))
                    }
                }
            };
            Ok(serde_json::json!({
                "contents": [{
                    "uri": uri,
                    "mimeType": mime,
                    "text": text
                }]
            }))
        }
        other => Err((-32601, format!("method not found: {other}"))),
    };

    if is_notification {
        return None;
    }
    Some(match result {
        Ok(result) => serde_json::json!({ "jsonrpc": "2.0", "id": id, "result": result }),
        Err((code, message)) => jsonrpc_error(id, code, message),
    })
}

fn jsonrpc_error(id: Option<serde_json::Value>, code: i64, message: String) -> serde_json::Value {
    serde_json::json!({
        "jsonrpc": "2.0",
        "id": id,
        "error": { "code": code, "message": message }
    })
}

fn tool_call(request: &serde_json::Value) -> serde_json::Value {
    let name = request
        .pointer("/params/name")
        .and_then(serde_json::Value::as_str)
        .unwrap_or("")
        .to_string();
    let args = request
        .pointer("/params/arguments")
        .cloned()
        .unwrap_or_else(|| serde_json::json!({}));

    let (text, is_err) = match name.as_str() {
        "memory_search" => {
            let query = args.get("query").and_then(serde_json::Value::as_str).unwrap_or("");
            let hits = search_snapshot(query);
            let limit = tool_limit(&args, 20);
            let items: Vec<_> = hits.iter().take(limit).map(memory_brief).collect();
            (
                serde_json::to_string_pretty(&serde_json::json!({
                    "query": query,
                    "count": hits.len(),
                    "items": items
                }))
                .unwrap_or_default(),
                false,
            )
        }
        "memory_list" => {
            let limit = tool_limit(&args, 10);
            let items = list_snapshot(limit);
            let briefs: Vec<_> = items.iter().map(memory_brief).collect();
            (
                serde_json::to_string_pretty(&serde_json::json!({
                    "count": items.len(),
                    "items": briefs
                }))
                .unwrap_or_default(),
                false,
            )
        }
        "memory_get" => {
            let id = args.get("id").and_then(serde_json::Value::as_i64).unwrap_or(-1);
            let found = SNAPSHOT
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .iter()
                .find(|memory| memory.id == id)
                .cloned();
            match found {
                Some(memory) => (
                    serde_json::to_string_pretty(&serde_json::json!({
                        "id": memory.id,
                        "title": memory.title,
                        "content": memory.content,
                        "category": memory.category,
                        "tags": memory.tags,
                        "links": memory.links,
                        "createdAt": memory.created_at,
                        "updatedAt": memory.updated_at,
                        "hasReminder": memory.has_reminder(),
                    }))
                    .unwrap_or_default(),
                    false,
                ),
                None => (format!("memory {id} not found"), true),
            }
        }
        "memory_save" => memory_save(&args),
        other => (format!("unknown tool: {other}"), true),
    };

    serde_json::json!({
        "content": [{ "type": "text", "text": text }],
        "isError": is_err
    })
}

fn memory_save(args: &serde_json::Value) -> (String, bool) {
    let Some(content) = args.get("content").and_then(serde_json::Value::as_str) else {
        return ("memory_save requires a string content argument".into(), true);
    };
    if content.trim().is_empty() {
        return ("memory_save content must not be empty".into(), true);
    }
    let title = args
        .get("title")
        .and_then(serde_json::Value::as_str)
        .map(str::trim)
        .filter(|title| !title.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| {
            content
                .trim()
                .lines()
                .next()
                .unwrap_or("")
                .chars()
                .take(60)
                .collect()
        });
    let link = match args.get("link") {
        None | Some(serde_json::Value::Null) => None,
        Some(serde_json::Value::String(link)) => {
            let link = link.trim();
            (!link.is_empty()).then(|| link.to_string())
        }
        _ => return ("memory_save link must be a string".into(), true),
    };
    let links = link.into_iter().collect();
    let now = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|duration| duration.as_millis() as i64)
        .unwrap_or_default();
    let memory = Memory {
        title,
        content: content.to_string(),
        created_at: now,
        updated_at: now,
        source: "agent".into(),
        privacy: false,
        links,
        ..Default::default()
    };
    match memory_writer() {
        None => (
            "未配置记忆写入器（memory writer），memory_save 拒绝执行。".into(),
            true,
        ),
        Some(writer) => match writer(&memory) {
            Ok(id) => (
                serde_json::json!({ "id": id, "queued": true, "persisted": false }).to_string(),
                false,
            ),
            Err(error) => (format!("记忆写入失败：{error}"), true),
        },
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::{Read, Write};
    use std::net::TcpStream;
    use std::time::Duration;

    /// 测试用固定 token（真实 token 由 `load_or_create_token` 生成并落盘）。
    const TEST_TOKEN: &str = "test-token-0123456789";

    /// MCP 服务、快照和写入器都是进程级单例；所有相关测试共用这把锁串行执行。
    static TEST_LOCK: Mutex<()> = Mutex::new(());

    fn serial() -> std::sync::MutexGuard<'static, ()> {
        TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner())
    }

    fn start_for_test() -> u16 {
        stop();
        clear_memory_writer();
        set_snapshot(Vec::new());
        start(0, TEST_TOKEN).expect("start")
    }

    fn connect(port: u16) -> TcpStream {
        let stream = TcpStream::connect(("127.0.0.1", port)).expect("connect");
        stream
            .set_read_timeout(Some(Duration::from_secs(3)))
            .unwrap();
        stream
            .set_write_timeout(Some(Duration::from_secs(3)))
            .unwrap();
        stream
    }

    fn raw_request(port: u16, request: &str) -> String {
        let mut stream = connect(port);
        stream.write_all(request.as_bytes()).unwrap();
        let mut response = String::new();
        stream.read_to_string(&mut response).unwrap();
        response
    }

    fn rpc(port: u16, body: &str) -> String {
        rpc_with_auth(port, body, Some(TEST_TOKEN))
    }

    fn rpc_with_auth(port: u16, body: &str, token: Option<&str>) -> String {
        let auth = token
            .map(|token| format!("Authorization: Bearer {token}\r\n"))
            .unwrap_or_default();
        raw_request(
            port,
            &format!(
                "POST / HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: application/json\r\nAccept: application/json, text/event-stream\r\nMCP-Protocol-Version: {LATEST_PROTOCOL_VERSION}\r\n{auth}Content-Length: {}\r\nConnection: close\r\n\r\n{}",
                body.len(),
                body
            ),
        )
    }

    fn post_with_options(
        port: u16,
        body: &str,
        accept: Option<&str>,
        session: Option<&str>,
        protocol: Option<&str>,
    ) -> String {
        let mut request = format!(
            "POST /mcp HTTP/1.1\r\nHost: 127.0.0.1\r\nAuthorization: Bearer {TEST_TOKEN}\r\nContent-Type: application/json\r\n"
        );
        if let Some(accept) = accept {
            request.push_str(&format!("Accept: {accept}\r\n"));
        }
        if let Some(session) = session {
            request.push_str(&format!("Mcp-Session-Id: {session}\r\n"));
        }
        if let Some(protocol) = protocol {
            request.push_str(&format!("MCP-Protocol-Version: {protocol}\r\n"));
        }
        request.push_str(&format!(
            "Content-Length: {}\r\nConnection: close\r\n\r\n{}",
            body.len(),
            body
        ));
        raw_request(port, &request)
    }

    fn post_with_content_type_and_origin(
        port: u16,
        body: &str,
        content_type: Option<&str>,
        origin: Option<&str>,
    ) -> String {
        let mut request = format!(
            "POST /mcp HTTP/1.1\r\nHost: 127.0.0.1\r\nAuthorization: Bearer {TEST_TOKEN}\r\nAccept: application/json, text/event-stream\r\n"
        );
        if let Some(content_type) = content_type {
            request.push_str(&format!("Content-Type: {content_type}\r\n"));
        }
        if let Some(origin) = origin {
            request.push_str(&format!("Origin: {origin}\r\n"));
        }
        request.push_str(&format!(
            "Content-Length: {}\r\nConnection: close\r\n\r\n{}",
            body.len(),
            body
        ));
        raw_request(port, &request)
    }

    fn call_tool(port: u16, name: &str, arguments: serde_json::Value) -> serde_json::Value {
        let body = serde_json::json!({
            "jsonrpc": "2.0",
            "id": 1,
            "method": "tools/call",
            "params": { "name": name, "arguments": arguments }
        })
        .to_string();
        let response = rpc(port, &body);
        assert!(response.starts_with("HTTP/1.1 200"), "response={response}");
        json_payload(&response)["result"].clone()
    }

    fn tool_json_text(result: &serde_json::Value) -> serde_json::Value {
        let text = result["content"][0]["text"].as_str().expect("tool text");
        serde_json::from_str(text).expect("tool JSON text")
    }

    fn response_parts(response: &str) -> (&str, Vec<(&str, &str)>, &str) {
        let end = find_header_end(response.as_bytes()).expect("response headers");
        let header = &response[..end];
        let mut lines = header.lines();
        let status = lines.next().unwrap_or("");
        let headers = lines
            .filter_map(|line| line.split_once(':'))
            .map(|(name, value)| (name.trim(), value.trim()))
            .collect();
        (status, headers, &response[end + 4..])
    }

    fn response_header<'a>(response: &'a str, name: &str) -> Option<&'a str> {
        let (_, headers, _) = response_parts(response);
        headers
            .iter()
            .find(|(key, _)| key.eq_ignore_ascii_case(name))
            .map(|(_, value)| *value)
    }

    fn json_payload(response: &str) -> serde_json::Value {
        let content_type = response_header(response, "content-type").unwrap_or("");
        let (_, _, body) = response_parts(response);
        let json = if content_type.starts_with("text/event-stream") {
            body.lines()
                .find_map(|line| line.strip_prefix("data:"))
                .unwrap_or("")
                .trim()
        } else {
            body
        };
        serde_json::from_str(json).unwrap_or_else(|error| panic!("invalid JSON response: {error}\n{response}"))
    }

    fn initialize(port: u16, protocol: &str) -> String {
        let body = serde_json::json!({
            "jsonrpc": "2.0",
            "id": 1,
            "method": "initialize",
            "params": { "protocolVersion": protocol }
        })
        .to_string();
        post_with_options(
            port,
            &body,
            Some("application/json, text/event-stream"),
            None,
            None,
        )
    }

    fn read_sse_prefix(stream: &mut TcpStream) -> String {
        let mut response = Vec::new();
        let mut buffer = [0u8; 1024];
        loop {
            let n = stream.read(&mut buffer).unwrap();
            assert!(n > 0, "SSE endpoint closed before sending headers");
            response.extend_from_slice(&buffer[..n]);
            if response.windows(4).any(|window| window == b"\r\n\r\n")
                && response.windows(2).any(|window| window == b"\n\n")
            {
                break;
            }
        }
        String::from_utf8_lossy(&response).to_string()
    }

    #[test]
    fn is_authorized_matches_bearer_token() {
        assert!(is_authorized(Some("Bearer abc12345"), "abc12345"));
        assert!(is_authorized(Some("bearer abc12345"), "abc12345"));
        assert!(is_authorized(Some("  Bearer   abc12345  "), "abc12345"));
        assert!(!is_authorized(Some("Bearer wrong-token"), "abc12345"));
        assert!(!is_authorized(Some("Basic abc12345"), "abc12345"));
        assert!(!is_authorized(None, "abc12345"));
        assert!(!is_authorized(Some("Bearer abc12345"), ""));
    }

    #[test]
    fn refuses_to_start_without_token() {
        let _serial = serial();
        stop();
        assert_eq!(start(0, ""), Err(McpStartError::MissingToken));
        assert_eq!(start(0, "short"), Err(McpStartError::MissingToken));
        assert!(!is_running());
    }

    #[test]
    fn unauthorized_post_gets_401() {
        let _serial = serial();
        let port = start_for_test();
        let denied = rpc_with_auth(port, r#"{"jsonrpc":"2.0","id":1,"method":"tools/list"}"#, None);
        assert!(denied.starts_with("HTTP/1.1 401"), "denied={denied}");
        assert!(denied.contains("unauthorized"), "denied={denied}");

        // 健康检查不要令牌（便于本机探活）。
        let health = raw_request(
            port,
            "GET /health HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n",
        );
        assert!(health.starts_with("HTTP/1.1 200"), "health={health}");

        // 带对令牌就能拿到列表。
        let ok = rpc(port, r#"{"jsonrpc":"2.0","id":2,"method":"tools/list"}"#);
        assert!(ok.contains("memory_search"), "ok={ok}");
        stop();
    }

    #[test]
    fn post_requires_json_and_sse_accept_types() {
        let _serial = serial();
        let port = start_for_test();
        let body = r#"{"jsonrpc":"2.0","id":1,"method":"ping"}"#;
        let missing = post_with_options(port, body, None, None, None);
        assert!(missing.starts_with("HTTP/1.1 406"), "missing={missing}");
        let json_only = post_with_options(port, body, Some("application/json"), None, None);
        assert!(json_only.starts_with("HTTP/1.1 406"), "json_only={json_only}");
        let wrong = post_with_options(port, body, Some("text/plain, application/xml"), None, None);
        assert!(wrong.starts_with("HTTP/1.1 406"), "wrong={wrong}");
        stop();
    }

    #[test]
    fn post_requires_json_content_type() {
        let _serial = serial();
        let port = start_for_test();
        let body = r#"{"jsonrpc":"2.0","id":1,"method":"ping"}"#;
        let missing = post_with_content_type_and_origin(port, body, None, None);
        assert!(missing.starts_with("HTTP/1.1 415"), "missing={missing}");
        let wrong = post_with_content_type_and_origin(port, body, Some("text/plain"), None);
        assert!(wrong.starts_with("HTTP/1.1 415"), "wrong={wrong}");
        let charset = post_with_content_type_and_origin(
            port,
            body,
            Some("Application/JSON; Charset=UTF-8"),
            None,
        );
        assert!(charset.starts_with("HTTP/1.1 200"), "charset={charset}");
        stop();
    }

    #[test]
    fn origin_is_validated_when_present() {
        let _serial = serial();
        let port = start_for_test();
        let body = r#"{"jsonrpc":"2.0","id":1,"method":"ping"}"#;
        let absent = post_with_content_type_and_origin(port, body, Some("application/json"), None);
        assert!(absent.starts_with("HTTP/1.1 200"), "absent={absent}");
        for origin in [
            "null",
            "http://localhost",
            "http://localhost:1420",
            "https://127.0.0.1:8711",
            "http://[::1]:8080",
            "app://localhost",
            "app://127.0.0.1",
            "app://[::1]",
            "ipc://localhost",
            "dioxus://app.localhost",
        ] {
            let response = post_with_content_type_and_origin(
                port,
                body,
                Some("application/json"),
                Some(origin),
            );
            assert!(response.starts_with("HTTP/1.1 200"), "origin={origin}, response={response}");
        }
        for origin in [
            "",
            "https://evil.example",
            "http://localhost.evil.example",
            "http://127.0.0.1.evil.example",
            "http://user@localhost",
            "http://localhost/path",
            "file:///tmp/index.html",
        ] {
            let response = post_with_content_type_and_origin(
                port,
                body,
                Some("application/json"),
                Some(origin),
            );
            assert!(response.starts_with("HTTP/1.1 403"), "origin={origin}, response={response}");
        }
        let health = raw_request(
            port,
            "GET /health HTTP/1.1\r\nHost: localhost\r\nOrigin: https://evil.example\r\nConnection: close\r\n\r\n",
        );
        assert!(health.starts_with("HTTP/1.1 403"), "health={health}");
        stop();
    }

    #[test]
    fn post_supports_json_and_sse_responses() {
        let _serial = serial();
        let port = start_for_test();
        let body = r#"{"jsonrpc":"2.0","id":1,"method":"ping"}"#;
        let json = post_with_options(
            port,
            body,
            Some("application/json, text/event-stream"),
            None,
            None,
        );
        assert!(response_header(&json, "content-type").unwrap().starts_with("application/json"));
        assert_eq!(json_payload(&json)["result"], serde_json::json!({}));

        let sse = post_with_options(
            port,
            body,
            Some("text/event-stream, application/json;q=0.5"),
            None,
            None,
        );
        assert!(response_header(&sse, "content-type").unwrap().starts_with("text/event-stream"));
        let (_, _, response_body) = response_parts(&sse);
        assert!(response_body.starts_with("event: message\ndata: "));
        assert_eq!(json_payload(&sse)["id"], 1);
        stop();
    }

    #[test]
    fn notification_returns_202_with_empty_body() {
        let _serial = serial();
        let port = start_for_test();
        let response = post_with_options(
            port,
            r#"{"jsonrpc":"2.0","method":"notifications/initialized"}"#,
            Some("application/json, text/event-stream"),
            None,
            None,
        );
        assert!(response.starts_with("HTTP/1.1 202 Accepted"), "response={response}");
        assert_eq!(response_header(&response, "content-length"), Some("0"));
        assert!(response_parts(&response).2.is_empty());

        let batch = post_with_options(
            port,
            r#"[{"jsonrpc":"2.0","method":"notifications/initialized"},{"jsonrpc":"2.0","method":"ping"}]"#,
            Some("application/json, text/event-stream"),
            None,
            None,
        );
        assert!(batch.starts_with("HTTP/1.1 202 Accepted"), "batch={batch}");
        assert!(response_parts(&batch).2.is_empty());
        stop();
    }

    #[test]
    fn initialize_has_instructions_and_random_sessions() {
        let _serial = serial();
        let port = start_for_test();
        assert_eq!(LATEST_PROTOCOL_VERSION, "2025-11-25");
        let first = initialize(port, LATEST_PROTOCOL_VERSION);
        let second = initialize(port, LATEST_PROTOCOL_VERSION);
        let first_payload = json_payload(&first);
        assert_eq!(first_payload["result"]["protocolVersion"], LATEST_PROTOCOL_VERSION);
        assert!(first_payload["result"]["instructions"]
            .as_str()
            .is_some_and(|instructions| !instructions.trim().is_empty()));
        let first_session = response_header(&first, "mcp-session-id").unwrap();
        let second_session = response_header(&second, "mcp-session-id").unwrap();
        assert!(first_session.starts_with("shiguang-"));
        assert!(second_session.starts_with("shiguang-"));
        assert_ne!(first_session, second_session);
        stop();
    }

    #[test]
    fn protocol_versions_are_negotiated_and_validated() {
        let _serial = serial();
        let port = start_for_test();
        for version in SUPPORTED_PROTOCOL_VERSIONS {
            let response = initialize(port, version);
            assert!(response.starts_with("HTTP/1.1 200"), "response={response}");
            assert_eq!(json_payload(&response)["result"]["protocolVersion"], version);
            assert_eq!(response_header(&response, "mcp-protocol-version"), Some(version));
        }
        let fallback = initialize(port, "1900-01-01");
        assert_eq!(
            json_payload(&fallback)["result"]["protocolVersion"],
            LATEST_PROTOCOL_VERSION
        );
        let unsupported = post_with_options(
            port,
            r#"{"jsonrpc":"2.0","id":2,"method":"ping"}"#,
            Some("application/json, text/event-stream"),
            None,
            Some("1900-01-01"),
        );
        assert!(unsupported.starts_with("HTTP/1.1 400"), "unsupported={unsupported}");
        stop();
    }

    #[test]
    fn sse_is_multi_client_and_session_delete_terminates_it() {
        let _serial = serial();
        let port = start_for_test();
        let init = initialize(port, LATEST_PROTOCOL_VERSION);
        let session = response_header(&init, "mcp-session-id")
            .expect("initialize must assign Mcp-Session-Id")
            .to_string();

        let mut sse = connect(port);
        sse.write_all(
            format!(
                "GET / HTTP/1.1\r\nHost: 127.0.0.1\r\nAuthorization: Bearer {TEST_TOKEN}\r\nAccept: text/event-stream\r\nMcp-Session-Id: {session}\r\nMCP-Protocol-Version: {LATEST_PROTOCOL_VERSION}\r\nConnection: keep-alive\r\n\r\n"
            )
            .as_bytes(),
        )
        .unwrap();
        let prefix = read_sse_prefix(&mut sse);
        assert!(prefix.starts_with("HTTP/1.1 200"), "prefix={prefix}");
        assert!(prefix.contains("Content-Type: text/event-stream"));
        assert!(prefix.contains(": keepalive\n\n"), "prefix={prefix}");

        // SSE 连接仍打开时，其他客户端必须能立即得到响应。
        let health = raw_request(
            port,
            "GET /health HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n",
        );
        assert!(health.starts_with("HTTP/1.1 200"), "health={health}");

        let delete_request = format!(
            "DELETE /mcp HTTP/1.1\r\nHost: 127.0.0.1\r\nAuthorization: Bearer {TEST_TOKEN}\r\nMcp-Session-Id: {session}\r\nMCP-Protocol-Version: {LATEST_PROTOCOL_VERSION}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        );
        let deleted = raw_request(port, &delete_request);
        assert!(deleted.starts_with("HTTP/1.1 200"), "deleted={deleted}");
        assert_eq!(response_header(&deleted, "content-length"), Some("0"));
        assert!(response_parts(&deleted).2.is_empty());
        let deleted_again = raw_request(port, &delete_request);
        assert!(deleted_again.starts_with("HTTP/1.1 404"), "deleted_again={deleted_again}");

        let stale = post_with_options(
            port,
            r#"{"jsonrpc":"2.0","id":3,"method":"ping"}"#,
            Some("application/json, text/event-stream"),
            Some(&session),
            Some(LATEST_PROTOCOL_VERSION),
        );
        assert!(stale.starts_with("HTTP/1.1 404"), "stale={stale}");

        sse.set_read_timeout(Some(Duration::from_secs(3))).unwrap();
        let mut remainder = String::new();
        sse.read_to_string(&mut remainder).unwrap();
        assert!(!remainder.contains("data:"), "remainder={remainder}");
        stop();
    }

    #[test]
    fn tool_schemas_and_annotations_match_mcp_parity() {
        let _serial = serial();
        let port = start_for_test();
        let response = rpc(port, r#"{"jsonrpc":"2.0","id":1,"method":"tools/list"}"#);
        let tools = json_payload(&response)["result"]["tools"]
            .as_array()
            .unwrap()
            .clone();
        let search = tools.iter().find(|tool| tool["name"] == "memory_search").unwrap();
        let list = tools.iter().find(|tool| tool["name"] == "memory_list").unwrap();
        let get = tools.iter().find(|tool| tool["name"] == "memory_get").unwrap();
        let save = tools.iter().find(|tool| tool["name"] == "memory_save").unwrap();
        assert_eq!(search["inputSchema"]["properties"]["limit"]["default"], 20);
        assert_eq!(list["inputSchema"]["properties"]["limit"]["default"], 10);
        assert_eq!(list["inputSchema"]["properties"]["limit"]["maximum"], 50);
        assert_eq!(save["inputSchema"]["properties"]["link"]["type"], "string");
        for tool in [&search, &list, &get] {
            assert_eq!(tool["annotations"]["readOnlyHint"], true);
            assert_eq!(tool["annotations"]["destructiveHint"], false);
            assert_eq!(tool["annotations"]["idempotentHint"], true);
            assert_eq!(tool["annotations"]["openWorldHint"], false);
        }
        assert_eq!(save["annotations"]["readOnlyHint"], false);
        assert_eq!(save["annotations"]["destructiveHint"], false);
        assert_eq!(save["annotations"]["idempotentHint"], false);
        assert_eq!(save["annotations"]["openWorldHint"], false);
        stop();
    }

    #[test]
    fn memory_tools_apply_kotlin_limits_and_return_links() {
        let _serial = serial();
        let port = start_for_test();
        let memories: Vec<_> = (1..=55)
            .map(|id| Memory {
                id,
                title: format!("记忆 {id}"),
                content: "共同关键词".into(),
                updated_at: id,
                links: vec![format!("https://example.com/memory/{id}")],
                ..Default::default()
            })
            .collect();
        set_snapshot(memories);

        let search = call_tool(port, "memory_search", serde_json::json!({ "query": "共同关键词" }));
        let search_json = tool_json_text(&search);
        assert_eq!(search_json["count"], 55);
        assert_eq!(search_json["items"].as_array().unwrap().len(), 20);
        assert_eq!(search_json["items"][0]["id"], 55);
        assert_eq!(search_json["items"][0]["links"][0], "https://example.com/memory/55");

        let limited = call_tool(
            port,
            "memory_search",
            serde_json::json!({ "query": "共同关键词", "limit": 2 }),
        );
        assert_eq!(tool_json_text(&limited)["items"].as_array().unwrap().len(), 2);
        let capped = call_tool(
            port,
            "memory_search",
            serde_json::json!({ "query": "共同关键词", "limit": 100 }),
        );
        assert_eq!(tool_json_text(&capped)["items"].as_array().unwrap().len(), 50);
        let by_link = call_tool(
            port,
            "memory_search",
            serde_json::json!({ "query": "example.com/memory/54" }),
        );
        assert_eq!(tool_json_text(&by_link)["count"], 1);
        assert_eq!(tool_json_text(&by_link)["items"][0]["id"], 54);

        let list = call_tool(port, "memory_list", serde_json::json!({}));
        let list_json = tool_json_text(&list);
        assert_eq!(list_json["count"], 10);
        assert_eq!(list_json["items"][0]["id"], 55);
        let zero = call_tool(port, "memory_list", serde_json::json!({ "limit": 0 }));
        assert_eq!(tool_json_text(&zero)["items"].as_array().unwrap().len(), 1);
        let negative = call_tool(port, "memory_list", serde_json::json!({ "limit": -1 }));
        assert_eq!(tool_json_text(&negative)["items"].as_array().unwrap().len(), 1);
        let list_capped = call_tool(port, "memory_list", serde_json::json!({ "limit": 100 }));
        assert_eq!(tool_json_text(&list_capped)["items"].as_array().unwrap().len(), 50);

        let get = call_tool(port, "memory_get", serde_json::json!({ "id": 54 }));
        let get_json = tool_json_text(&get);
        assert_eq!(get_json["links"][0], "https://example.com/memory/54");
        stop();
    }

    #[test]
    fn memory_save_without_writer_is_explicit_error() {
        let _serial = serial();
        let port = start_for_test();
        let out = rpc(
            port,
            r#"{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"memory_save","arguments":{"content":"不许假成功"}}}"#,
        );
        let payload = json_payload(&out);
        assert_eq!(payload["result"]["isError"], true, "out={out}");
        let text = payload["result"]["content"][0]["text"].as_str().unwrap();
        assert!(text.contains("未配置记忆写入器"), "text={text}");
        assert!(!text.contains("\"queued\":true"), "text={text}");
        stop();
    }

    #[test]
    fn memory_save_writer_success_returns_queued_id() {
        let _serial = serial();
        let port = start_for_test();
        let written = Arc::new(Mutex::new(Vec::new()));
        let captured = written.clone();
        set_memory_writer(move |memory| {
            captured.lock().unwrap().push(memory.clone());
            Ok(73)
        });
        let out = rpc(
            port,
            r#"{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"memory_save","arguments":{"title":"来自 Agent","content":"真正持久化","link":"https://example.com/memory"}}}"#,
        );
        let payload = json_payload(&out);
        assert_eq!(payload["result"]["isError"], false, "out={out}");
        let text = payload["result"]["content"][0]["text"].as_str().unwrap();
        let saved: serde_json::Value = serde_json::from_str(text).unwrap();
        assert_eq!(saved["id"], 73);
        assert_eq!(saved["queued"], true);
        assert_eq!(saved["persisted"], false);
        let captured = written.lock().unwrap();
        assert_eq!(captured.len(), 1);
        assert_eq!(captured[0].title, "来自 Agent");
        assert_eq!(captured[0].content, "真正持久化");
        assert_eq!(captured[0].source, "agent");
        assert!(!captured[0].privacy);
        assert_eq!(captured[0].links, vec!["https://example.com/memory"]);
        drop(captured);
        clear_memory_writer();
        stop();
    }

    #[test]
    fn memory_save_generates_title_and_sets_privacy_false() {
        let _serial = serial();
        let port = start_for_test();
        let written = Arc::new(Mutex::new(Vec::new()));
        let captured = written.clone();
        set_memory_writer(move |memory| {
            captured.lock().unwrap().push(memory.clone());
            Ok(74)
        });
        let result = call_tool(
            port,
            "memory_save",
            serde_json::json!({ "content": "\n  自动生成的标题\n正文第二行" }),
        );
        assert_eq!(result["isError"], false, "result={result}");
        assert_eq!(tool_json_text(&result)["id"], 74);
        let captured = written.lock().unwrap();
        assert_eq!(captured[0].title, "自动生成的标题");
        assert_eq!(captured[0].content, "\n  自动生成的标题\n正文第二行");
        assert_eq!(captured[0].source, "agent");
        assert!(!captured[0].privacy);
        assert!(captured[0].links.is_empty());
        drop(captured);
        clear_memory_writer();
        stop();
    }

    #[test]
    fn memory_save_writer_failure_never_fakes_success() {
        let _serial = serial();
        let port = start_for_test();
        set_memory_writer(|_| Err("database is locked".into()));
        let out = rpc(
            port,
            r#"{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"memory_save","arguments":{"content":"应当失败"}}}"#,
        );
        let payload = json_payload(&out);
        assert_eq!(payload["result"]["isError"], true, "out={out}");
        let text = payload["result"]["content"][0]["text"].as_str().unwrap();
        assert!(text.contains("database is locked"), "text={text}");
        assert!(!text.contains("\"queued\":true"), "text={text}");
        clear_memory_writer();
        stop();
    }

    #[test]
    fn configurable_bind_and_loopback_start_both_work() {
        let _serial = serial();
        stop();
        let port = start_on("0.0.0.0", 0, TEST_TOKEN).expect("start_on wildcard");
        let health = raw_request(
            port,
            "GET /health HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n",
        );
        assert!(health.starts_with("HTTP/1.1 200"), "health={health}");
        stop();

        let invalid = start_on("::not-an-ip", 0, TEST_TOKEN);
        assert!(matches!(invalid, Err(McpStartError::BindFailed(_))), "invalid={invalid:?}");
        assert!(!is_running());

        let loopback_port = start(0, TEST_TOKEN).expect("loopback start");
        assert!(self_test(loopback_port, TEST_TOKEN).is_ok());
        stop();
    }

    #[test]
    fn fixed_port_stop_start_cycles_do_not_leak_listener() {
        let _serial = serial();
        let reserve = TcpListener::bind(("127.0.0.1", 0)).expect("reserve port");
        let port = reserve.local_addr().unwrap().port();
        drop(reserve);
        for cycle in 0..20 {
            // Windows 上 stop() join 后端口仍可能短暂占用（TIME_WAIT / worker 未完全退出），
            // 立刻 bind 会 10048；给 20ms 让 socket 彻底释放。
            let actual = {
                let mut attempt = 0;
                loop {
                    match start(port, TEST_TOKEN) {
                        Ok(p) => break p,
                        Err(McpStartError::BindFailed(_)) if attempt < 10 => {
                            attempt += 1;
                            std::thread::sleep(Duration::from_millis(20));
                        }
                        Err(error) => panic!("start cycle {cycle} failed: {error:?}"),
                    }
                }
            };
            assert_eq!(actual, port);
            self_test(port, TEST_TOKEN).expect("self test");
            stop();
        }
    }

    #[test]
    fn self_test_checks_health_initialize_and_tools() {
        let _serial = serial();
        let port = start_for_test();
        self_test(port, TEST_TOKEN).expect("self test");
        assert!(self_test(port, "wrong-token-0123456789").is_err());
        stop();
    }

    #[test]
    fn mcp_health_and_initialize() {
        let _serial = serial();
        let port = start_for_test();
        assert!(is_running());
        std::thread::sleep(Duration::from_millis(30));

        let health = raw_request(
            port,
            "GET /health HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n",
        );
        assert!(health.contains("shiguang-mcp"), "health={health}");

        let init = rpc(port, r#"{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}"#);
        assert!(init.contains("protocolVersion"), "init={init}");

        let tools = rpc(port, r#"{"jsonrpc":"2.0","id":2,"method":"tools/list"}"#);
        assert!(tools.contains("memory_search"), "tools={tools}");
        assert!(tools.contains("memory_get"), "tools={tools}");

        // 注入快照后 memory_search 应返回真实命中。
        set_snapshot(vec![Memory {
            id: 7,
            title: "MCP测试记忆".into(),
            content: "关键词甲乙丙".into(),
            ..Default::default()
        }]);
        let call = rpc(
            port,
            r#"{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"memory_search","arguments":{"query":"甲乙"}}}"#,
        );
        assert!(call.contains("MCP测试记忆"), "call={call}");

        let res_list = rpc(port, r#"{"jsonrpc":"2.0","id":4,"method":"resources/list"}"#);
        assert!(res_list.contains("memory://index"), "res={res_list}");

        let res_read = rpc(
            port,
            r#"{"jsonrpc":"2.0","id":5,"method":"resources/read","params":{"uri":"memory://index"}}"#,
        );
        assert!(res_read.contains("MCP测试记忆"), "read={res_read}");

        let welcome = rpc(
            port,
            r#"{"jsonrpc":"2.0","id":6,"method":"resources/read","params":{"uri":"memory://welcome"}}"#,
        );
        assert!(welcome.contains("拾光 MCP"), "welcome={welcome}");

        stop();
        assert!(!is_running());
    }

    // 端到端探针依赖本机 node 与代理设置，默认不跑；需要时 `cargo test -- --ignored` 手动执行。
    #[ignore = "e2e: requires node + clean local proxy env"]
    #[test]
    fn official_mcp_sdk_probe_passes() {
        let probe_script = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../../tools/mcp-probe/probe.mjs");
        if !probe_script.is_file() {
            return;
        }
        let _serial = serial();
        let port = start_for_test();
        set_snapshot(vec![Memory {
            id: 1,
            title: "官方探针验证".into(),
            content: "用于 @modelcontextprotocol/sdk 端到端握手".into(),
            ..Default::default()
        }]);
        let url = format!("http://127.0.0.1:{port}/mcp");
        let output = std::process::Command::new("node")
            .arg(&probe_script)
            .arg(&url)
            .arg(TEST_TOKEN)
            // 开发机可能配了系统代理（argo 等），本机回环不能被代理吞掉。
            .env("NO_PROXY", "localhost,127.0.0.1")
            .env("no_proxy", "localhost,127.0.0.1")
            .output();
        stop();
        if let Ok(out) = output {
            let stdout = String::from_utf8_lossy(&out.stdout);
            let stderr = String::from_utf8_lossy(&out.stderr);
            assert!(
                out.status.success() && stdout.contains("PROBE PASS"),
                "official mcp probe failed status={:?}\nstdout={stdout}\nstderr={stderr}",
                out.status
            );
        }
    }
}
