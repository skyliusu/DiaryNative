//! 拾光（Pronto）Rust 核心。
//!
//! 这一层是「不依赖 Android SDK 的全部逻辑」：领域模型、SQLite 访问、
//! 搜索与排序、提醒/循环规则、备份导出导入、MCP 服务端。
//! UI（pronto-ui，Dioxus + WebView）与平台壳（Kotlin）都只通过这里的
//! 公开 Rust API 或 JNI 入口访问逻辑，不各自持有业务规则。
//!
//! 模块划分：
//! - [`model`]：与 Room 实体一一对应的领域模型（serde camelCase = 列名）；
//! - [`codec`]：JSON 列编解码，口径严格对齐 Kotlin `Converters`；
//! - [`row`] / [`map`]：行 → 模型映射（可脱离 SQLite 单测）；
//! - [`paths`]：私有目录由 Kotlin 注入，Rust 不拼包名路径；
//! - [`commands`]：写命令协议（P2-4）：带 `requestId` 的幂等命令 + 落盘队列；
//! - [`sync`]：P2-2 增量同步：水位标记 + `/export?since` 增量线格式 + 合并算法；
//! - [`webdav`]：P3 云端备份：地址归一化 + Basic 认证 + PUT/MKCOL 兜底（传输可注入，host 可测）；
//! - [`db`]：只读 SQLite 访问（仅 Android 编译，自带 SQLite 源码）；
//! - [`db_write`]：Room 兼容写入层（SQL/列顺序/JSON 编码 host 可测，
//!   连库部分仅 Android；当前只用于副本库实验）。

use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;

#[cfg(target_os = "android")]
use jni::sys::jint;

pub mod backup;
pub mod categories;
pub mod codec;
pub mod commands;
pub mod db_write;
pub mod ids;
pub mod image;
pub mod llm;
pub mod map;
pub mod mcp;
pub mod model;
pub mod paths;
pub mod pin;
pub mod reminder;
pub mod row;
pub mod summary;
pub mod sync;
pub mod timefmt;
pub mod webdav;

#[cfg(target_os = "android")]
pub mod db;

/// 核心版本号，用于 Kotlin 侧握手时确认加载的是哪份 .so。
/// 约定：major<<16 | minor<<8 | patch。
pub const CORE_VERSION: u32 = 0x00_02_00;

/// 版本号（纯 C ABI，方便非 JNI 场景与单元测试）。
#[unsafe(no_mangle)]
pub extern "C" fn pronto_core_version() -> u32 {
    CORE_VERSION
}

/// 版本号拆成 `major.minor.patch` 字符串（与 [CORE_VERSION] 同源，避免两处漂移）。
pub fn version_string() -> String {
    format!(
        "{}.{}.{}",
        (CORE_VERSION >> 16) & 0xff,
        (CORE_VERSION >> 8) & 0xff,
        CORE_VERSION & 0xff
    )
}

/// 把 Rust 的 `log` 输出接到 Android logcat。
///
/// Kotlin 壳在 `Application.onCreate` 里调用一次即可；重复调用无副作用。
/// `min_level` 与 `android.util.Log` 的等级对齐：0=Off 1=Error 2=Warn 3=Info 4=Debug 5=Trace。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_mt_pronto_core_NativeBridge_initLogging(
    _env: JNIEnv,
    _class: JClass,
    min_level: jint,
) {
    let level = match min_level {
        0 => log::LevelFilter::Off,
        1 => log::LevelFilter::Error,
        2 => log::LevelFilter::Warn,
        3 => log::LevelFilter::Info,
        5 => log::LevelFilter::Trace,
        _ => log::LevelFilter::Debug,
    };
    android_logger::init_once(
        android_logger::Config::default()
            .with_max_level(level)
            .with_tag("pronto-core"),
    );
    log::info!("pronto-core {} logging initialized", version_string());
}

/// JNI 探针：`com.mt.pronto.core.NativeBridge.ping("x")` 返回 `"pong: x (core 1.0.0)"`。
///
/// 之所以在 P0 就用真 JNI 而不是只导出一个 C 函数：要一次性验证
/// 「crates.io 依赖能拉到 + Android target 能编译 + .so 能链接 + JNI 符号名规则对得上」。
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_mt_pronto_core_NativeBridge_ping(
    mut env: JNIEnv,
    _class: JClass,
    msg: JString,
) -> jstring {
    let version = version_string();
    let input: String = env
        .get_string(&msg)
        .map(|s| s.to_string_lossy().into_owned())
        .unwrap_or_default();
    let out = env
        .new_string(format!("pong: {input} (core {version})"))
        .expect("new_string failed");
    out.into_raw()
}

// ---------------------------------------------------------------------------
// 数据库只读入口（P1 起使用；仅 Android 编译，因为要自带 SQLite 源码）
// ---------------------------------------------------------------------------

#[cfg(target_os = "android")]
fn jstring_to_string(env: &mut JNIEnv, value: &JString) -> Option<String> {
    env.get_string(value)
        .ok()
        .map(|s| s.to_string_lossy().into_owned())
}

/// Room 的 schema 版本；失败返回 -1。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_mt_pronto_core_NativeBridge_dbSchemaVersion(
    mut env: JNIEnv,
    _class: JClass,
    path: JString,
) -> jint {
    let Some(path) = jstring_to_string(&mut env, &path) else {
        return -1;
    };
    match db::Database::open_read_only(&path).and_then(|db| db.schema_version()) {
        Ok(version) => version as jint,
        Err(e) => {
            log::warn!("schemaVersion({path}) 失败：{e}");
            -1
        }
    }
}

/// 未删除记忆条数；失败返回 -1。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_mt_pronto_core_NativeBridge_dbCountMemories(
    mut env: JNIEnv,
    _class: JClass,
    path: JString,
) -> jint {
    let Some(path) = jstring_to_string(&mut env, &path) else {
        return -1;
    };
    match db::Database::open_read_only(&path).and_then(|db| db.count_memories()) {
        Ok(count) => count as jint,
        Err(e) => {
            log::warn!("countMemories({path}) 失败：{e}");
            -1
        }
    }
}

/// 首页列表（未删除，按 updatedAt 倒序）的 JSON；失败返回 null。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_mt_pronto_core_NativeBridge_dbListMemoriesJson(
    mut env: JNIEnv,
    _class: JClass,
    path: JString,
    limit: jint,
) -> jstring {
    let Some(path) = jstring_to_string(&mut env, &path) else {
        return std::ptr::null_mut();
    };
    let query = db::Database::open_read_only(&path)
        .and_then(|db| db.list_memories_json(limit.max(0) as i64));
    match query {
        Ok(json) => match env.new_string(json) {
            Ok(out) => out.into_raw(),
            Err(e) => {
                log::warn!("listMemoriesJson 回传失败：{e}");
                std::ptr::null_mut()
            }
        },
        Err(e) => {
            log::warn!("listMemoriesJson({path}) 失败：{e}");
            std::ptr::null_mut()
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn version_is_packed_correctly() {
        let v = pronto_core_version();
        assert_eq!(v >> 16, 0, "major should be 0 for pre-1.0");
        assert_eq!((v >> 8) & 0xff, 2);
        assert_eq!(version_string(), "0.2.0");
    }

    #[test]
    fn model_serializes_with_room_column_names() {
        // JNI/UI 之间传 JSON 时字段名必须等于 Room 列名，否则 Kotlin 侧解析会错位。
        let memory = model::Memory::default();
        let json = serde_json::to_value(&memory).expect("serialize");
        for key in ["createdAt", "updatedAt", "groupId", "reminderLeadMin", "deletedAt"] {
            assert!(json.get(key).is_some(), "缺字段 {key}");
        }
        assert!(json.get("created_at").is_none(), "不应输出 snake_case");
    }
}
