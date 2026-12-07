//! 系统相册选图：写请求文件，Kotlin `ImagePickerBridge` 拉起相册并回写路径。

/// 触发选图（`source` = `editor` | `chat`）。
pub fn request_image_pick(source: &str) {
    #[cfg(target_os = "android")]
    {
        let path = pronto_core::paths::file("pick_request.txt");
        let _ = std::fs::write(path, source);
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = source;
    }
}

/// 读取已选路径（换行分隔）；读完即删。取消时 Kotlin 写空文件也会清掉。
pub fn take_picked_images() -> Vec<String> {
    #[cfg(target_os = "android")]
    {
        let path = pronto_core::paths::file("picked_images.txt");
        if let Ok(text) = std::fs::read_to_string(&path) {
            let items: Vec<String> = text
                .lines()
                .map(|s| s.trim().to_string())
                .filter(|s| !s.is_empty())
                .collect();
            let _ = std::fs::remove_file(&path);
            return items;
        }
    }
    Vec::new()
}

/// 「更换背景图」：先落标记，再把选图请求发给 Kotlin（相册结果由 `take_background_pick` 消费）。
pub fn request_background_pick() {
    #[cfg(target_os = "android")]
    {
        let _ = std::fs::write(pronto_core::paths::file("bg_pick_pending.txt"), "1");
    }
    request_image_pick("background");
}

/// 若之前请求过背景图且相册已回写路径，返回第一张并清标记。
pub fn take_background_pick() -> Option<String> {
    #[cfg(target_os = "android")]
    {
        let flag = pronto_core::paths::file("bg_pick_pending.txt");
        if !flag.exists() {
            return None;
        }
        let picked = take_picked_images();
        let _ = std::fs::remove_file(&flag);
        return picked.into_iter().next();
    }
    #[cfg(not(target_os = "android"))]
    {
        None
    }
}

/// 系统文档桥协议版本；Kotlin `DocumentPickerBridge` 必须保持一致。
pub const DOCUMENT_PROTOCOL_VERSION: u32 = 1;

#[cfg(target_os = "android")]
const DOCUMENT_REQUEST_FILE: &str = "request.json";
const DOCUMENT_RESULT_FILE: &str = "result.json";

/// Rust → Android 系统文件选择器/分享面板的操作类型。
#[derive(Clone, Copy, Debug, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum DocumentOperation {
    ExportPlain,
    ExportEncrypted,
    ImportEncrypted,
    ImportPlain,
    SharePlain,
}

impl DocumentOperation {
    pub fn is_import(self) -> bool {
        matches!(self, Self::ImportEncrypted | Self::ImportPlain)
    }
}

/// Android → Rust 的原子结果状态。
#[derive(Clone, Copy, Debug, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum DocumentStatus {
    Succeeded,
    Cancelled,
    Failed,
}

/// `files/documents/result.json` 的解码结果。
///
/// `path` 是导入文件相对 `filesDir` 的路径，只对成功的导入有意义。
#[derive(Clone, Debug, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DocumentResult {
    pub protocol_version: u32,
    pub request_id: String,
    pub operation: DocumentOperation,
    pub status: DocumentStatus,
    #[serde(default)]
    pub message: String,
    #[serde(default)]
    pub bytes: u64,
    #[serde(default)]
    pub path: Option<String>,
}

#[cfg(target_os = "android")]
#[derive(serde::Serialize)]
#[serde(rename_all = "camelCase")]
struct DocumentRequest {
    protocol_version: u32,
    request_id: String,
    operation: DocumentOperation,
    file_name: String,
    mime_type: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    source_path: Option<String>,
}

/// 生成并原子写入一个系统文档请求，返回 `requestId`。
///
/// 导出/分享复用现有固定文件备份（`backup-export.json` / `backup-encrypted.sgbk`），
/// 请求里只携带私有目录内的相对源路径，绝不携带密码。导入请求只拉起系统选择器，
/// 选中后的字节由 Kotlin 复制到 `files/documents/` 并写结果文件。
pub fn request_document(
    operation: DocumentOperation,
    password: Option<&str>,
) -> Result<String, String> {
    #[cfg(not(target_os = "android"))]
    {
        let _ = (operation, password);
        return Err("系统文档导入/导出/分享仅支持 Android".into());
    }

    #[cfg(target_os = "android")]
    {
        use std::sync::atomic::{AtomicU64, Ordering};

        static NEXT_ID: AtomicU64 = AtomicU64::new(1);
        let files_dir = pronto_core::paths::files_dir()
            .ok_or_else(|| "Rust 尚未注入应用私有目录".to_string())?;
        let documents = document_dir()?;
        let request_path = documents.join(DOCUMENT_REQUEST_FILE);
        let result_path = documents.join(DOCUMENT_RESULT_FILE);
        if request_path.exists() || documents.join("active.json").exists() {
            return Err("已有文档请求等待系统处理，请先完成或取消".into());
        }
        if result_path.exists() {
            return Err("上一次文档操作结果尚未读取，请稍后重试".into());
        }

        let request_id = format!(
            "{}-{}-{}",
            pronto_core::timefmt::now_ms(),
            std::process::id(),
            NEXT_ID.fetch_add(1, Ordering::Relaxed)
        );
        let (source_path, file_name, mime_type) = match operation {
            DocumentOperation::ExportPlain | DocumentOperation::SharePlain => {
                let source = crate::store::global().write_backup_file()?;
                (
                    Some(relative_source_path(&files_dir, &source)?),
                    format!("shiguang-backup-{request_id}.json"),
                    "application/json".to_string(),
                )
            }
            DocumentOperation::ExportEncrypted => {
                let password = password.ok_or_else(|| "加密导出缺少密码".to_string())?;
                let source = crate::store::global().write_encrypted_backup(password)?;
                (
                    Some(relative_source_path(&files_dir, &source)?),
                    format!("shiguang-backup-{request_id}.sgbk"),
                    "application/octet-stream".to_string(),
                )
            }
            DocumentOperation::ImportEncrypted => (
                None,
                "shiguang-backup.sgbk".into(),
                "application/octet-stream".into(),
            ),
            DocumentOperation::ImportPlain => (
                None,
                "shiguang-backup.json".into(),
                "application/json".into(),
            ),
        };
        let request = DocumentRequest {
            protocol_version: DOCUMENT_PROTOCOL_VERSION,
            request_id: request_id.clone(),
            operation,
            file_name,
            mime_type,
            source_path,
        };
        let json = serde_json::to_vec(&request).map_err(|e| e.to_string())?;
        atomic_write(&request_path, &json)?;
        Ok(request_id)
    }
}

/// 读取并删除 Rust 侧的文档结果文件；损坏的结果也会删除，避免永久阻塞后续请求。
pub fn take_document_result() -> Result<Option<DocumentResult>, String> {
    let path = document_files_dir()?
        .join("documents")
        .join(DOCUMENT_RESULT_FILE);
    let bytes = match std::fs::read(&path) {
        Ok(bytes) => bytes,
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => return Ok(None),
        Err(e) => return Err(format!("读取文档结果失败：{e}")),
    };
    let parsed = serde_json::from_slice::<DocumentResult>(&bytes)
        .map_err(|e| format!("解析文档结果失败：{e}"));
    let _ = std::fs::remove_file(&path);
    match parsed {
        Ok(result) if result.protocol_version == DOCUMENT_PROTOCOL_VERSION => Ok(Some(result)),
        Ok(_) => Err(format!(
            "不支持的文档结果协议版本（期望 {DOCUMENT_PROTOCOL_VERSION}）"
        )),
        Err(e) => Err(e),
    }
}

/// 对成功的系统导入执行真实恢复，而不是仅替换本地快照。
///
/// - `.sgbk`：先校验密码与备份格式，再原子更新固定加密备份，最后调用现有
///   [`crate::backup_web::restore_local_backup`]（记忆/分组仍走命令桥）。
/// - `.json`：调用 [`crate::store::Store::restore_backup_json`] 解析 Kotlin v2 信封或旧
///   Rust `{memories, groups}` 包，并投递真实恢复命令；会话写入 Rust 本地历史。
///
/// 暂存文件无论恢复成功或失败都会删除，避免明文备份长期留在私有目录。
pub fn restore_document_import(result: &DocumentResult, password: &str) -> Result<String, String> {
    if result.status != DocumentStatus::Succeeded || !result.operation.is_import() {
        return Err("文档结果不是成功的导入".into());
    }
    let relative = result
        .path
        .as_deref()
        .map(str::trim)
        .filter(|path| !path.is_empty())
        .ok_or_else(|| "导入结果缺少应用私有文件路径".to_string())?;
    let files_dir = document_files_dir()?;
    let path = files_dir.join(relative);
    let canonical = std::fs::canonicalize(&path).map_err(|e| format!("读取导入文件失败：{e}"))?;
    let root = std::fs::canonicalize(&files_dir).map_err(|e| format!("定位私有目录失败：{e}"))?;
    if !canonical.starts_with(&root) {
        return Err("导入文件路径越出应用私有目录".into());
    }

    let restored = (|| {
        match result.operation {
            DocumentOperation::ImportEncrypted => {
                if password.len() < 8 {
                    return Err("备份密码至少 8 位".into());
                }
                let bytes =
                    std::fs::read(&canonical).map_err(|e| format!("读取加密备份失败：{e}"))?;
                let json = pronto_core::backup::decrypt(&bytes, password).map_err(|e| match e {
                    pronto_core::backup::BackupError::WrongPassword => {
                        "密码不对，或导入的加密备份已损坏".to_string()
                    }
                    other => other.to_string(),
                })?;
                // Do not overwrite a known-good fixed backup with a decryptable but
                // structurally invalid document.
                crate::store::parse_backup_json(&json)
                    .map_err(|e| format!("导入文件不是可恢复的拾光备份：{e}"))?;
                atomic_write(&pronto_core::paths::file("backup-encrypted.sgbk"), &bytes)?;
                crate::backup_web::restore_local_backup(password)
            }
            DocumentOperation::ImportPlain => {
                let bytes =
                    std::fs::read(&canonical).map_err(|e| format!("读取明文备份失败：{e}"))?;
                let text =
                    String::from_utf8(bytes).map_err(|_| "明文备份不是 UTF-8 JSON".to_string())?;
                let report = crate::store::global()
                    .restore_backup_json(&text)
                    .map_err(|e| format!("明文文件不是可恢复的拾光备份：{e}"))?;
                Ok(restore_report_message("系统明文备份", &report))
            }
            _ => Err("不是支持的导入操作".into()),
        }
    })();
    let _ = std::fs::remove_file(&canonical);
    restored
}

fn restore_report_message(origin: &str, report: &crate::store::RestoreReport) -> String {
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

#[cfg(target_os = "android")]
fn relative_source_path(files_dir: &std::path::Path, source: &str) -> Result<String, String> {
    let relative = std::path::Path::new(source)
        .strip_prefix(files_dir)
        .map_err(|_| "备份源文件不在应用私有目录".to_string())?;
    Ok(relative.to_string_lossy().replace('\\', "/"))
}

#[cfg(target_os = "android")]
fn document_files_dir() -> Result<std::path::PathBuf, String> {
    pronto_core::paths::files_dir().ok_or_else(|| "Rust 尚未注入应用私有目录".into())
}

#[cfg(not(target_os = "android"))]
fn document_files_dir() -> Result<std::path::PathBuf, String> {
    Ok(pronto_core::paths::files_dir().unwrap_or_else(|| std::env::temp_dir().join("shiguang-rs")))
}

#[cfg(target_os = "android")]
fn document_dir() -> Result<std::path::PathBuf, String> {
    let dir = document_files_dir()?.join("documents");
    std::fs::create_dir_all(&dir).map_err(|e| format!("创建文档桥目录失败：{e}"))?;
    Ok(dir)
}

fn atomic_write(path: &std::path::Path, bytes: &[u8]) -> Result<(), String> {
    use std::io::Write;
    use std::sync::atomic::{AtomicU64, Ordering};

    static NEXT_TEMP: AtomicU64 = AtomicU64::new(1);
    let parent = path
        .parent()
        .ok_or_else(|| format!("文件没有父目录：{}", path.display()))?;
    std::fs::create_dir_all(parent).map_err(|e| format!("创建目录失败：{e}"))?;
    let name = path
        .file_name()
        .and_then(|n| n.to_str())
        .unwrap_or("document");
    let temporary = parent.join(format!(
        ".{name}.{}.{}.{}.tmp",
        std::process::id(),
        pronto_core::timefmt::now_ms(),
        NEXT_TEMP.fetch_add(1, Ordering::Relaxed)
    ));
    let result = (|| {
        let mut file = std::fs::OpenOptions::new()
            .create_new(true)
            .write(true)
            .open(&temporary)
            .map_err(|e| e.to_string())?;
        file.write_all(bytes).map_err(|e| e.to_string())?;
        file.sync_all().map_err(|e| e.to_string())?;
        drop(file);
        std::fs::rename(&temporary, path).map_err(|e| e.to_string())
    })();
    if result.is_err() {
        let _ = std::fs::remove_file(&temporary);
    }
    result
}

/// 列表缩略图：优先 `thumbnailPath`，否则第一张图片；走 data URL 缓存。
///
/// 上限按 480 KB 卡：列表缩略图不需要原图，超限就降级成「没有图」而不是把页面撑爆。
pub fn memory_thumb(memory: &pronto_core::model::Memory, max_bytes: usize) -> Option<String> {
    let path = memory
        .thumbnail_path
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .or_else(|| {
            memory
                .images
                .iter()
                .map(String::as_str)
                .find(|s| !s.trim().is_empty())
        })?;
    pronto_core::image::data_url_cached(path, max_bytes).ok()
}
