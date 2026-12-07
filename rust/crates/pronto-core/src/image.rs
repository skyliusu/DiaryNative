//! 本地图片 → `data:` URL。
//!
//! WebView 里直接引用 `file://` 需要开 `allowFileAccess`（wry 的 Android 壳默认关着，
//! 而且生成的 Kotlin 文件不能改），自定义协议的注册路径也还没验证。
//! base64 内联是纯 Rust、可单测、不依赖 WebView 配置的做法，代价是体积 ×1.33，
//! 所以调用方要负责把图片压到 `MAX_IMAGE_BYTES` 以内（背景图由 Kotlin 侧降采样）。

/// 单张图片允许内联的最大字节数（base64 之后约 1.33 倍）。
pub const MAX_IMAGE_BYTES: usize = 2 * 1024 * 1024;

/// 按扩展名给出 MIME；只认 WebView 一定支持的四种格式。
pub fn mime_for_path(path: &str) -> Option<&'static str> {
    let ext = path.rsplit('.').next()?.to_ascii_lowercase();
    match ext.as_str() {
        "jpg" | "jpeg" => Some("image/jpeg"),
        "png" => Some("image/png"),
        "webp" => Some("image/webp"),
        "gif" => Some("image/gif"),
        _ => None,
    }
}

/// 读文件并编码成 `data:<mime>;base64,...`。
pub fn data_url_for_file(path: &std::path::Path, max_bytes: usize) -> Result<String, String> {
    let display = path.display().to_string();
    let mime = mime_for_path(&display)
        .ok_or_else(|| "不支持的图片格式（只支持 jpg / png / webp / gif）".to_string())?;
    let bytes = std::fs::read(path).map_err(|e| format!("读不到图片：{e}"))?;
    if bytes.is_empty() {
        return Err("图片是空文件".into());
    }
    if bytes.len() > max_bytes {
        return Err(format!(
            "图片太大（{} KB，上限 {} KB）",
            bytes.len() / 1024,
            max_bytes / 1024
        ));
    }
    Ok(format!(
        "data:{mime};base64,{}",
        crate::webdav::base64_encode(&bytes)
    ))
}

/// 同 [`data_url_for_file`]，入参是字符串路径。
pub fn data_url(path: &str, max_bytes: usize) -> Result<String, String> {
    data_url_for_file(std::path::Path::new(path), max_bytes)
}

/// 内联缓存条数上限（一条 = 一张图，按上限 2 MB 估最坏约 10 MB 常驻）。
const CACHE_ENTRIES: usize = 8;

/// `路径|字节数|修改时间`：文件被替换（同名覆盖）时键会变，自动失效。
static CACHE: std::sync::Mutex<Vec<(String, String)>> = std::sync::Mutex::new(Vec::new());

fn cache_key(path: &std::path::Path, max_bytes: usize) -> Option<String> {
    let meta = std::fs::metadata(path).ok()?;
    let mtime = meta
        .modified()
        .ok()?
        .duration_since(std::time::UNIX_EPOCH)
        .ok()?
        .as_millis();
    // 上限也进键：列表页 240KB 与详情页 2MB 的同一路径不能共用条目，
    // 否则小上限调用会拿到超限的大 data URL。
    Some(format!(
        "{}|{}|{}|{}",
        path.display(),
        meta.len(),
        mtime,
        max_bytes
    ))
}

/// 主包（`com.diary.app`）导出的卡片缩略图映射：`{"thumbs": {"<绝对路径>": "data:image/jpeg;base64,…"}}`。
///
/// 双装场景下 Rust 包读不到 Kotlin 包的私有目录，图片只能由主包解码成 data URL 交过来
/// （`MemoriesExportProvider` 的 `/thumbs` + `app-rs` 的 `injectThumbs()` 写 `files/thumbs.json`）。
static REMOTE_THUMBS: std::sync::Mutex<Option<std::collections::HashMap<String, String>>> =
    std::sync::Mutex::new(None);

/// 读 `thumbs.json` 建映射；返回条数。只读一次，之后走内存。
pub fn load_remote_thumbs() -> usize {
    load_remote_thumbs_from(&crate::paths::file("thumbs.json"))
}

/// 从指定文件装载映射（测试用；避免依赖全局私有目录注入）。
pub fn load_remote_thumbs_from(path: &std::path::Path) -> usize {
    let mut map = std::collections::HashMap::new();
    if let Ok(text) = std::fs::read_to_string(path) {
        if let Ok(value) = serde_json::from_str::<serde_json::Value>(&text) {
            if let Some(obj) = value.get("thumbs").and_then(|v| v.as_object()) {
                for (key, item) in obj {
                    if let Some(url) = item.as_str() {
                        if !url.is_empty() {
                            map.insert(key.clone(), url.to_string());
                        }
                    }
                }
            }
        }
    }
    let count = map.len();
    if let Ok(mut slot) = REMOTE_THUMBS.lock() {
        *slot = Some(map);
    }
    count
}

/// 问主包要来的缩略图（首次调用时懒加载 `thumbs.json`）。
pub fn remote_thumb(path: &str) -> Option<String> {
    let mut slot = REMOTE_THUMBS.lock().ok()?;
    if slot.is_none() {
        drop(slot);
        load_remote_thumbs();
        slot = REMOTE_THUMBS.lock().ok()?;
    }
    slot.as_ref().and_then(|map| map.get(path).cloned())
}

/// 带进程内缓存的 [`data_url_for_file`]。
///
/// 详情页每次重建都会问一遍同一批路径（开/关查看器、切标签都会重建），
/// 每次都读盘 + base64 太浪费；命中就直接返回克隆，未命中才走完整路径。
pub fn data_url_cached(path: &str, max_bytes: usize) -> Result<String, String> {
    // 跨包私有目录读不到时，用主包交来的缩略图（见 remote_thumb）。
    if let Some(url) = remote_thumb(path) {
        // data URL 的 base64 体积约为原始字节的 4/3，超出本次上限就继续走本地解码。
        let encoded = url.len();
        if encoded.saturating_mul(3) / 4 <= max_bytes {
            return Ok(url);
        }
    }
    let file = std::path::Path::new(path);
    let key = cache_key(file, max_bytes);
    if let Some(key) = key.as_deref() {
        if let Ok(cache) = CACHE.lock() {
            if let Some((_, url)) = cache.iter().find(|(k, _)| k == key) {
                return Ok(url.clone());
            }
        }
    }
    let url = data_url_for_file(file, max_bytes)?;
    if let Some(key) = key {
        if let Ok(mut cache) = CACHE.lock() {
            cache.retain(|(k, _)| k != &key);
            while cache.len() >= CACHE_ENTRIES {
                cache.remove(0);
            }
            cache.push((key, url.clone()));
        }
    }
    Ok(url)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn tmp(name: &str, bytes: &[u8]) -> std::path::PathBuf {
        let dir = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/test-tmp/image");
        std::fs::create_dir_all(&dir).expect("mkdir");
        let p = dir.join(name);
        std::fs::write(&p, bytes).expect("write");
        p
    }

    #[test]
    fn mime_by_extension() {
        assert_eq!(mime_for_path("/x/a.JPG"), Some("image/jpeg"));
        assert_eq!(mime_for_path("/x/a.jpeg"), Some("image/jpeg"));
        assert_eq!(mime_for_path("/x/a.png"), Some("image/png"));
        assert_eq!(mime_for_path("/x/a.webp"), Some("image/webp"));
        assert_eq!(mime_for_path("/x/a.gif"), Some("image/gif"));
        assert_eq!(mime_for_path("/x/a.bmp"), None);
        assert_eq!(mime_for_path("/x/noext"), None);
    }

    #[test]
    fn data_url_prefix_and_payload() {
        // PNG 魔数 0x89 'P' 'N' 'G'
        let p = tmp("tiny.png", &[0x89, b'P', b'N', b'G']);
        let url = data_url_for_file(&p, MAX_IMAGE_BYTES).expect("data url");
        assert!(url.starts_with("data:image/png;base64,"));
        let payload = url.trim_start_matches("data:image/png;base64,");
        assert_eq!(payload, "iVBORw==");
    }

    #[test]
    fn cached_url_survives_and_reacts_to_file_change() {
        let p = tmp("cache-hit.png", &[0x89, b'P', b'N', b'G']);
        let path = p.display().to_string();
        let first = data_url_cached(&path, MAX_IMAGE_BYTES).expect("first");
        let second = data_url_cached(&path, MAX_IMAGE_BYTES).expect("second");
        assert_eq!(first, second);
        // 同名覆盖成 jpg 内容 + 更长字节 → 键变化 → 重新编码
        std::thread::sleep(std::time::Duration::from_millis(5));
        std::fs::write(&p, [0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10]).expect("rewrite");
        let third = data_url_cached(&path, MAX_IMAGE_BYTES).expect("third");
        assert_ne!(first, third);
        assert!(third.starts_with("data:image/png;base64,")); // mime 仍按扩展名
    }

    #[test]
    fn remote_thumb_map_serves_missing_files() {
        // 跨包私有目录：磁盘上根本没有这个文件，只能靠主包交来的 thumbs.json。
        let dir = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/test-tmp/remote-thumbs");
        std::fs::create_dir_all(&dir).expect("mkdir");
        let file = dir.join("thumbs.json");
        let json = r#"{"thumbs":{"/data/user/0/com.diary.app/files/a.jpg":"data:image/jpeg;base64,QUJD","/x/empty.jpg":""}}"#;
        std::fs::write(&file, json).expect("write");
        assert_eq!(load_remote_thumbs_from(&file), 1);
        assert_eq!(
            data_url_cached("/data/user/0/com.diary.app/files/a.jpg", MAX_IMAGE_BYTES).unwrap(),
            "data:image/jpeg;base64,QUJD"
        );
        assert!(data_url_cached("/x/empty.jpg", MAX_IMAGE_BYTES).is_err());
    }

    #[test]
    fn rejects_too_large_and_unsupported() {
        let p = tmp("big.jpg", b"12345");
        let err = data_url_for_file(&p, 4).unwrap_err();
        assert!(err.contains("图片太大"), "{err}");

        let p = tmp("weird.bmp", b"x");
        assert!(data_url_for_file(&p, MAX_IMAGE_BYTES).is_err());

        let p = tmp("empty.png", b"");
        assert!(data_url_for_file(&p, MAX_IMAGE_BYTES).is_err());
    }
}
