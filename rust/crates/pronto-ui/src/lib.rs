//! 拾光（Pronto）Rust UI。
//!
//! 渲染路径：Dioxus RSX → 虚拟 DOM → wry/系统 WebView（Android）。
//! 路由：底栏 问拾光 / 记忆 / 分组 / 设置 + 详情 + 编辑器 + 聊天等。

use dioxus::prelude::*;
use pronto_core::model::Memory;

/// 反向 JNI 调用所需 VM；由首次目录注入保存，Dioxus 事件随后可主动请求重排。
#[cfg(target_os = "android")]
static REMINDER_JAVA_VM: std::sync::OnceLock<jni::JavaVM> = std::sync::OnceLock::new();

#[cfg(target_os = "android")]
pub(crate) fn java_vm() -> Option<&'static jni::JavaVM> {
    REMINDER_JAVA_VM.get()
}

pub mod backup_web;
pub mod charging;
pub mod chat;
pub mod deeplink;
pub mod detail;
pub mod dock;
pub mod editor;
pub mod gesture;
pub mod groups;
pub mod history;
pub mod home;
pub mod icons;
mod notification_memory;
pub mod icons_data;
pub mod images;
pub mod info_pages;
pub mod motion;
pub mod nav;
pub mod notification_bridge;
pub mod popup;
pub mod prefs;
pub mod reminders;
pub mod repository;
pub mod scene;
pub mod secure;
pub mod settings;
pub mod store;
pub mod swipe;
pub mod theme;
pub mod timeline;
pub mod trash;
pub mod writer;

use chat::ChatPage;
use deeplink::DeepTarget;
use detail::DetailPage;
use editor::EditorSheet;
use groups::GroupsPage;
use history::ChatHistoryPage;
use dock::Tab;
use home::HomePage;
use info_pages::{
    ChangelogPage, HelpPage, PrivacyPolicyPage, UpdateSettingsPage, UserAgreementPage,
};
use reminders::RemindersPage;
use settings::{
    AboutPage, AiPage, AppIconPage, AppLockPage, BackupPage, DataPage, PersonalizationPage,
    PrivacyPage, TabOrderPage, ThemeColorPage,
    PrivacySpacePage, SettingsPage, SettingsTarget, TimelineSettingsPage,
};
use timeline::TimelinePage;
use trash::TrashPage;

pub fn run() {
    dioxus::launch(App);
}

#[cfg(feature = "snapshot")]
pub fn render_static_html() -> String {
    let body = dioxus_ssr::render_element(rsx! { App {} });
    format!(
        "<!doctype html>\n<html lang=\"zh-CN\">\n<head>\n<meta charset=\"utf-8\">\n\
<meta name=\"viewport\" content=\"width=device-width, initial-scale=1, viewport-fit=cover\">\n\
<title>拾光 · Rust</title>\n</head>\n<body>\n{body}\n</body>\n</html>\n"
    )
}

#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "C" fn main() {
    run();
}

/// Kotlin `MainActivity.loadRemoteJson`：方案 C 真数据灌入 Store。
/// 返回 `JNI_TRUE` 表示解析并写入成功。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_MainActivity_loadRemoteJson(
    mut env: jni::JNIEnv,
    _this: jni::objects::JObject,
    json: jni::objects::JString,
) -> jni::sys::jboolean {
    // 确保 log 能进 logcat（若 Kotlin 侧尚未 init）
    android_logger::init_once(
        android_logger::Config::default()
            .with_max_level(log::LevelFilter::Debug)
            .with_tag("pronto-ui"),
    );
    let Ok(raw) = env.get_string(&json) else {
        return jni::sys::JNI_FALSE;
    };
    let text: String = raw.to_string_lossy().into_owned();
    match parse_remote_bundle_with_time(&text) {
        Some((bundle, server_time)) => {
            let n = bundle.memories.len();
            let g = bundle.groups.len();
            // P2-2：全量只在没有水位时走一次，顺便把副本与水位落盘，
            // 下次冷启动就只拉增量（见 `loadRemoteDelta`）。
            let persisted = store::commit_full(bundle, server_time);
            log::info!(
                "loadRemoteJson ok memories={n} groups={g} persisted={persisted} serverTime={server_time:?}"
            );
            jni::sys::JNI_TRUE
        }
        None => {
            log::warn!("loadRemoteJson parse failed len={}", text.len());
            jni::sys::JNI_FALSE
        }
    }
}

/// Kotlin `MainActivity.setOwnerData`：P5 owner 模式启动钩子。
///
/// 接管后 Kotlin 不再注入数据，由这里直接读 Room 库：
/// 1. 只读打开 `shiguang.db`，整包读记忆与分组灌进 store；
/// 2. 第一次接管时把 Room 里的会话导入本地 `chat_history.json`；
/// 3. 把写仓库换成 [`writer::DirectRepository`]（此后所有写命令直接落库）。
///
/// 必须在 UI 首帧之前调用（Kotlin 在 `super.onCreate` 前），否则 `repository::active()`
/// 已经被初始化成文件队列，`set_active` 会失败（只记录日志，不影响读数据）。
/// 返回 `JNI_TRUE` = 接管成功。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_MainActivity_setOwnerData(
    mut env: jni::JNIEnv,
    _this: jni::objects::JObject,
    db_path: jni::objects::JString,
) -> jni::sys::jboolean {
    use pronto_core::db::Database;

    ensure_logger();
    let Ok(raw) = env.get_string(&db_path) else {
        return jni::sys::JNI_FALSE;
    };
    let path: String = raw.to_string_lossy().into_owned();
    let (memories, groups, chats_json) = match Database::open_read_only(&path) {
        Ok(db) => {
            let memories = db.list_all_memories().unwrap_or_default();
            let groups = db.list_groups().unwrap_or_default();
            let chats = db.export_chats_json().unwrap_or_else(|error| {
                log::warn!("owner chat export failed: {error}");
                String::new()
            });
            (memories, groups, chats)
        }
        Err(error) => {
            log::error!("owner open db failed path={path} : {error}");
            return jni::sys::JNI_FALSE;
        }
    };
    let memory_count = memories.len();
    let group_count = groups.len();
    store::commit_full(
        store::RemoteBundle {
            memories,
            groups,
        },
        None,
    );
    let imported_chats = if chats_json.is_empty() {
        0
    } else {
        store::import_chats_from_json(&chats_json)
    };
    match writer::DirectRepository::open(&path) {
        Ok(repository) => {
            let activated = repository::set_active(repository);
            log::info!(
                "owner mode db={path} memories={memory_count} groups={group_count} \
                 chats={imported_chats} writer={activated}"
            );
            // 激活失败（待消费写命令阻塞刷新）时如实返回 FALSE，别让 Kotlin 以为已接管。
            if activated {
                jni::sys::JNI_TRUE
            } else {
                jni::sys::JNI_FALSE
            }
        }
        Err(error) => {
            log::error!("owner writer open failed path={path} : {error}");
            jni::sys::JNI_FALSE
        }
    }
}

/// Kotlin `MainActivity.handleBack`：系统返回键/手势是否已被应用内导航消化。
///
/// 返回 true 表示还有上一级（已弹栈并投递给 UI 轮询），Activity 不要 finish；
/// 返回 false 表示在根页面，交给系统退出 App。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_MainActivity_handleBack(
    _env: jni::JNIEnv,
    _this: jni::objects::JObject,
) -> jni::sys::jboolean {
    if nav::request_back() {
        jni::sys::JNI_TRUE
    } else {
        jni::sys::JNI_FALSE
    }
}

/// Kotlin `MainActivity.canBack`：当前是否还有应用内上一级可退（只读）。
///
/// 预测性返回只在「栈里确实有上一级」时接管；根页面返回 false，Kotlin 侧据此
/// 禁用 `OnBackPressedCallback`，把手势交还系统默认的退出动画。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_MainActivity_canBack(
    _env: jni::JNIEnv,
    _this: jni::objects::JObject,
) -> jni::sys::jboolean {
    if nav::can_back() {
        jni::sys::JNI_TRUE
    } else {
        jni::sys::JNI_FALSE
    }
}

/// Kotlin `NativePaths.runAutoBackup`：到期则跑一次 WebDAV 自动备份。
///
/// 返回人可读结果（空串 = 没到期/没开关，什么都没做）。阻塞式网络调用，
/// 调用方必须在后台线程里用（Kotlin 侧 `NativePaths.runAutoBackupInBackground`）。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_NativePaths_runAutoBackup(
    mut env: jni::JNIEnv,
    _this: jni::objects::JObject,
) -> jni::sys::jstring {
    ensure_logger();
    let message = if backup_web::auto_backup_due() {
        match backup_web::run_auto_backup(false) {
            Ok(msg) => msg,
            Err(e) => {
                backup_web::record_auto_failure(&e);
                format!("自动备份失败：{e}")
            }
        }
    } else {
        String::new()
    };
    if !message.is_empty() {
        log::info!("runAutoBackup: {message}");
    }
    match env.new_string(&message) {
        Ok(text) => text.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

/// Kotlin `MainActivity.syncMarkerSince`：上次增量同步的水位（毫秒）。
///
/// 返回 `-1` 表示没有可信水位（首次启动 / 水位文件损坏 / 协议版本不符），
/// Kotlin 侧应改走全量导出，成功后再由 `loadRemoteJson` 写入新水位。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_MainActivity_syncMarkerSince(
    _env: jni::JNIEnv,
    _this: jni::objects::JObject,
) -> jni::sys::jlong {
    let since = store::sync_marker_since();
    log::info!("syncMarkerSince since={since}");
    since
}

/// Kotlin `MainActivity.loadRemoteDelta`：P2-2 增量合并入口。
///
/// 返回合并后的记忆条数（>= 0）；负数表示失败：
/// `-1` 解析失败、`-2` 增量不可信（必须回退全量，且本地副本未被破坏）、
/// `-3` 内存已更新但落盘失败。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_MainActivity_loadRemoteDelta(
    mut env: jni::JNIEnv,
    _this: jni::objects::JObject,
    json: jni::objects::JString,
) -> jni::sys::jint {
    ensure_logger();
    let Some(text) = read_java_string(&mut env, &json) else {
        return -1;
    };
    let result = store::apply_delta_json(&text);
    log::info!("loadRemoteDelta result={result} bytes={}", text.len());
    result
}

/// Kotlin `MainActivity.setFilesDir`：注入 `Context.filesDir`（P1 边界冻结）。
///
/// 必须在任何 Rust 侧文件读写之前调用（`onCreate` 第一行）。成功后
/// `pronto_core::paths::file` 不再回退到 `app-rs` 的写死目录。
/// 返回 `JNI_TRUE` = 首次注入成功；重复调用返回 `JNI_FALSE`（不覆盖）。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_MainActivity_setFilesDir(
    mut env: jni::JNIEnv,
    _this: jni::objects::JObject,
    dir: jni::objects::JString,
) -> jni::sys::jboolean {
    remember_reminder_java_vm(&env);
    android_logger::init_once(
        android_logger::Config::default()
            .with_max_level(log::LevelFilter::Debug)
            .with_tag("pronto-ui"),
    );
    let Ok(raw) = env.get_string(&dir) else {
        return jni::sys::JNI_FALSE;
    };
    let text: String = raw.to_string_lossy().into_owned();
    let ok = pronto_core::paths::set_files_dir(&text);
    log::info!("setFilesDir ok={ok} dir={text}");
    if ok {
        jni::sys::JNI_TRUE
    } else {
        jni::sys::JNI_FALSE
    }
}

/// Kotlin `NativePaths.setFilesDir`：app-rs 里唯一的私有目录注入点。
///
/// 比 `MainActivity.setFilesDir` 更适合复用：Provider 可能先于 Activity 起来，
/// 两边都要能注入。语义是**幂等**——只要目录已经可用就返回 TRUE。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_NativePaths_setFilesDir(
    mut env: jni::JNIEnv,
    _this: jni::objects::JObject,
    dir: jni::objects::JString,
) -> jni::sys::jboolean {
    remember_reminder_java_vm(&env);
    ensure_logger();
    let Some(text) = read_java_string(&mut env, &dir) else {
        return jni::sys::JNI_FALSE;
    };
    let set_now = pronto_core::paths::set_files_dir(&text);
    let injected = pronto_core::paths::is_injected();
    log::info!("setFilesDir(shared) set_now={set_now} injected={injected} dir={text}");
    if injected {
        jni::sys::JNI_TRUE
    } else {
        jni::sys::JNI_FALSE
    }
}

/// Kotlin `MainActivity.requestReminderSync`：刷新清单并立即请求 Android 重排。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_MainActivity_requestReminderSync(
    mut env: jni::JNIEnv,
    _class: jni::objects::JClass,
) -> jni::sys::jboolean {
    ensure_logger();
    store::global().persist_reminders();
    match env.call_static_method(
        "dev/dioxus/main/MainActivity",
        "onReminderSyncRequested",
        "()V",
        &[],
    ) {
        Ok(_) => jni::sys::JNI_TRUE,
        Err(error) => {
            log::warn!("requestReminderSync callback failed: {error}");
            let _ = env.exception_clear();
            jni::sys::JNI_FALSE
        }
    }
}

/// 循环提醒推进：复用当前 lead/repeat，经 Store 入队 `memory.setReminder`。
/// `next = 0` 供通知的「完成」动作清除提醒。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_MainActivity_advanceReminder(
    _env: jni::JNIEnv,
    _class: jni::objects::JClass,
    id: jni::sys::jlong,
    next: jni::sys::jlong,
) -> jni::sys::jboolean {
    ensure_logger();
    if id <= 0 || next < 0 {
        return jni::sys::JNI_FALSE;
    }
    let Some(memory) = store::global().get(id) else {
        return jni::sys::JNI_FALSE;
    };
    if next > 0 {
        if next <= pronto_core::timefmt::now_ms()
            || pronto_core::reminder::validate_reminder_rule(
                memory.reminder_lead_min,
                memory.reminder_repeat,
            )
            .is_err()
        {
            return jni::sys::JNI_FALSE;
        }
    }
    let updated =
        store::global().set_reminder(id, next, memory.reminder_lead_min, memory.reminder_repeat);
    if updated {
        jni::sys::JNI_TRUE
    } else {
        jni::sys::JNI_FALSE
    }
}

/// Kotlin 调度器只传目标时刻；核心 API 按设备当前时区计算下一次目标时刻。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_MainActivity_nextReminderOccurrence(
    _env: jni::JNIEnv,
    _class: jni::objects::JClass,
    at: jni::sys::jlong,
    repeat: jni::sys::jint,
    now: jni::sys::jlong,
) -> jni::sys::jlong {
    ensure_logger();
    pronto_core::reminder::next_occurrence(
        at,
        repeat,
        now,
        pronto_core::timefmt::tz_offset_minutes(),
    )
    .unwrap_or(0)
}

#[cfg(target_os = "android")]
fn remember_reminder_java_vm(env: &jni::JNIEnv) {
    if let Ok(vm) = env.get_java_vm() {
        let _ = REMINDER_JAVA_VM.set(vm);
    }
}

/// Dioxus 保存/清除提醒后反向调用 Kotlin 静态 JNI 入口，无需等下一次窗口聚焦。
#[cfg(target_os = "android")]
pub(crate) fn request_reminder_sync() -> bool {
    let Some(vm) = REMINDER_JAVA_VM.get() else {
        return false;
    };
    let Ok(mut env) = vm.attach_current_thread() else {
        return false;
    };
    match env.call_static_method(
        "dev/dioxus/main/MainActivity",
        "requestReminderSync",
        "()Z",
        &[],
    ) {
        Ok(value) => value.z().unwrap_or(false),
        Err(error) => {
            log::warn!("request_reminder_sync failed: {error}");
            let _ = env.exception_clear();
            false
        }
    }
}

#[cfg(not(target_os = "android"))]
pub(crate) fn request_reminder_sync() -> bool {
    false
}

/// Dioxus 入队写命令后通知 Kotlin 壳主动唤醒主包消费端。
#[cfg(target_os = "android")]
pub(crate) fn request_command_consume() -> bool {
    let Some(vm) = REMINDER_JAVA_VM.get() else {
        return false;
    };
    let Ok(mut env) = vm.attach_current_thread() else {
        return false;
    };
    let Ok(cls) = env.find_class("dev/dioxus/main/NativePaths") else {
        let _ = env.exception_clear();
        return false;
    };
    match env.call_static_method(cls, "pokeMainAppCommandConsumer", "()V", &[]) {
        Ok(_) => true,
        Err(error) => {
            log::warn!("request_command_consume failed: {error}");
            let _ = env.exception_clear();
            false
        }
    }
}

#[cfg(not(target_os = "android"))]
pub(crate) fn request_command_consume() -> bool {
    false
}

/// Kotlin `NativePaths.setTimeZoneOffsetMinutes`：注入设备时区偏移（分钟）。
///
/// Rust 侧没有时区库，`timefmt` 的「今天/昨天/几月」和时间轴分组都靠这个偏移；
/// 不注入时保持 +08:00。超出 UTC-12…UTC+14 返回 FALSE 并保持原值。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_NativePaths_setTimeZoneOffsetMinutes(
    _env: jni::JNIEnv,
    _this: jni::objects::JObject,
    minutes: jni::sys::jint,
) -> jni::sys::jboolean {
    ensure_logger();
    let ok = pronto_core::timefmt::set_tz_offset_minutes(minutes as i64);
    log::info!("setTimeZoneOffsetMinutes minutes={minutes} ok={ok}");
    if ok {
        jni::sys::JNI_TRUE
    } else {
        jni::sys::JNI_FALSE
    }
}

/// Kotlin `CommandBridgeProvider.pendingCommandsJson`：给正式版拉取待执行写命令。
///
/// 返回 `{"protocolVersion":1,"pending":N,"commands":[...]}`；没注入目录时
/// `paths::file` 会落到桌面回退目录（真机上不会发生，注入在 Provider.onCreate 完成）。
/// 只读：不改变队列，消费端执行成功后再 ack。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_CommandBridgeProvider_pendingCommandsJson(
    env: jni::JNIEnv,
    _this: jni::objects::JObject,
    max: jni::sys::jint,
) -> jni::sys::jstring {
    ensure_logger();
    let limit = if max <= 0 {
        64
    } else {
        (max as usize).min(128)
    };
    let commands = repository::peek(limit);
    let envelope = serde_json::json!({
        "protocolVersion": pronto_core::commands::PROTOCOL_VERSION,
        "pending": repository::pending(),
        "commands": commands,
    });
    match env.new_string(envelope.to_string()) {
        Ok(text) => text.into_raw(),
        Err(e) => {
            log::error!("pendingCommandsJson new_string failed: {e}");
            std::ptr::null_mut()
        }
    }
}

/// Kotlin `CommandBridgeProvider.ackCommands`：消费端确认已执行的命令。
///
/// 入参是 `requestId` 的 JSON 字符串数组；返回**剩余**待执行条数（-1 = 参数错误）。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_CommandBridgeProvider_ackCommands(
    mut env: jni::JNIEnv,
    _this: jni::objects::JObject,
    ids_json: jni::objects::JString,
) -> jni::sys::jint {
    ensure_logger();
    let Some(text) = read_java_string(&mut env, &ids_json) else {
        return -1;
    };
    let ids: Vec<String> = match serde_json::from_str(&text) {
        Ok(ids) => ids,
        Err(e) => {
            log::warn!("ackCommands bad json: {e}");
            return -1;
        }
    };
    let removed = repository::ack(&ids);
    let pending = repository::pending();
    log::info!(
        "ackCommands requested={} removed={removed} pending={pending}",
        ids.len()
    );
    pending as jni::sys::jint
}

/// Kotlin `MainActivity.runDbWriteProbe`：P2 写权实验（**只在副本库上写**）。
/// 入参 `dbPath` = Room 的 `shiguang.db`，`copyPath` = 缓存目录里的副本路径。
/// 返回实验报告 JSON；任何失败都只记 logcat 并返回 null，绝不抛给 Kotlin。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_MainActivity_runDbWriteProbe(
    mut env: jni::JNIEnv,
    _this: jni::objects::JObject,
    db_path: jni::objects::JString,
    copy_path: jni::objects::JString,
) -> jni::sys::jstring {
    android_logger::init_once(
        android_logger::Config::default()
            .with_max_level(log::LevelFilter::Debug)
            .with_tag("pronto-ui"),
    );
    let Some(db_path) = read_java_string(&mut env, &db_path) else {
        return std::ptr::null_mut();
    };
    let Some(copy_path) = read_java_string(&mut env, &copy_path) else {
        return std::ptr::null_mut();
    };
    match pronto_core::db_write::android::probe(&db_path, &copy_path, 40) {
        Ok(report) => {
            log::info!("dbWriteProbe ok db={db_path} bytes={}", report.len());
            match env.new_string(report) {
                Ok(text) => text.into_raw(),
                Err(e) => {
                    log::error!("dbWriteProbe new_string failed: {e}");
                    std::ptr::null_mut()
                }
            }
        }
        Err(e) => {
            log::error!("dbWriteProbe failed: {e}");
            std::ptr::null_mut()
        }
    }
}

/// 解析 Provider 的 `{ memories, groups }`（camelCase，与 Room/Rust serde 同构）。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_MainActivity_remoteCount(
    _env: jni::JNIEnv,
    _this: jni::objects::JObject,
) -> jni::sys::jint {
    store::remote_count() as jni::sys::jint
}

#[cfg(target_os = "android")]
/// 初始化 logcat 日志（幂等；新 JNI 入口统一走这里，省掉重复的 init_once 块）。
#[cfg(target_os = "android")]
fn ensure_logger() {
    android_logger::init_once(
        android_logger::Config::default()
            .with_max_level(log::LevelFilter::Debug)
            .with_tag("pronto-ui"),
    );
}

#[cfg(target_os = "android")]
fn read_java_string(env: &mut jni::JNIEnv, value: &jni::objects::JString) -> Option<String> {
    let raw = env.get_string(value).ok()?;
    Some(raw.to_string_lossy().into_owned())
}

pub(crate) fn parse_remote_bundle(text: &str) -> Option<store::RemoteBundle> {
    parse_remote_bundle_with_time(text).map(|(bundle, _)| bundle)
}

/// 全量导出解析：返回 `(快照, serverTime)`。`serverTime` 用于写同步水位，
/// 老版本 Kotlin 不带这个字段时是 `None` —— 那就永远走全量，行为与 P2-2 之前一致。
fn parse_remote_bundle_with_time(text: &str) -> Option<(store::RemoteBundle, Option<i64>)> {
    #[derive(serde::Deserialize)]
    #[serde(rename_all = "camelCase")]
    struct Wire {
        #[serde(default)]
        memories: Vec<Memory>,
        #[serde(default)]
        groups: Vec<pronto_core::model::Group>,
        #[serde(default)]
        server_time: Option<i64>,
    }
    match serde_json::from_str::<Wire>(text) {
        Ok(wire) => Some((
            store::RemoteBundle {
                memories: wire.memories,
                groups: wire.groups,
            },
            wire.server_time,
        )),
        Err(e) => {
            #[cfg(target_os = "android")]
            log::warn!("parse_remote_bundle failed: {e}");
            #[cfg(not(target_os = "android"))]
            let _ = e;
            None
        }
    }
}

fn global_css() -> String {
    let mut css = theme::global_css().to_string();
    // 用户强调色 / 显示材质 / 背景覆盖
    css.push_str(&prefs::accent_css());
    css.push_str(&prefs::appearance_css());
    css.push_str(&prefs::background_css());
    match prefs::get().theme_mode() {
        // 强制深色：覆盖设备主题
        prefs::ThemeMode::Dark => {
            css.push_str("html,body,.app{filter:none!important;}\n:root{");
            css.push_str(&theme::dark_vars());
            css.push_str("}\n");
        }
        // 强制浅色：同样要覆盖 `prefers-color-scheme: dark`
        prefs::ThemeMode::Light => {
            css.push_str(":root{");
            css.push_str(&theme::light_vars());
            css.push_str("}\n");
        }
        // 跟随系统：交给 `@media (prefers-color-scheme: dark)`
        prefs::ThemeMode::System => {}
    }
    // P5 动效层：放最后，覆盖 theme/base 里各控件的过渡与删除条动画
    css.push_str(&motion::css());
    css
}

/// 全局样式（带版本缓存）：偏好一变就重建，翻页不会反复拼字符串/编码背景图。
fn global_css_once() -> String {
    static CACHE: std::sync::Mutex<Option<(u64, String)>> = std::sync::Mutex::new(None);
    let rev = prefs::rev();
    if let Ok(slot) = CACHE.lock() {
        if let Some((cached_rev, css)) = slot.as_ref() {
            if *cached_rev == rev {
                return css.clone();
            }
        }
    }
    let css = global_css();
    if let Ok(mut slot) = CACHE.lock() {
        *slot = Some((rev, css.clone()));
    }
    css
}

#[derive(Clone, PartialEq)]
enum Route {
    Home,
    Detail(i64),
    Editor(Option<i64>),
    Groups,
    GroupDetail(i64),
    Timeline,
    Trash,
    Settings,
    SettingsSub(SettingsTarget),
    Chat,
    ChatHistory,
    PrivacySpace,
    Reminders,
    AppLock,
}

/// Kotlin `MainActivity.loadDeepLink`：投递 `shiguang://…`。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_MainActivity_loadDeepLink(
    mut env: jni::JNIEnv,
    _this: jni::objects::JObject,
    uri: jni::objects::JString,
) -> jni::sys::jboolean {
    android_logger::init_once(
        android_logger::Config::default()
            .with_max_level(log::LevelFilter::Debug)
            .with_tag("pronto-ui"),
    );
    let Ok(raw) = env.get_string(&uri) else {
        return jni::sys::JNI_FALSE;
    };
    let text: String = raw.to_string_lossy().into_owned();
    let ok = deeplink::deliver(&text);
    log::info!("loadDeepLink {text} ok={ok}");
    if ok {
        jni::sys::JNI_TRUE
    } else {
        jni::sys::JNI_FALSE
    }
}

/// Android 隐私生物识别成功：解锁当前 Rust 会话并刷新隐私空间路由。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_MainActivity_notifyPrivacyBiometricUnlocked(
    _env: jni::JNIEnv,
    _class: jni::objects::JClass,
) {
    prefs::set_privacy_unlocked(true);
    secure::set_secure(true);
    let _ = deeplink::deliver("shiguang://privacy");
}

/// Android 前台服务通知「停止」：关闭 Rust 进程内 MCP listener 与写入器。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_NativePaths_stopMcp(
    _env: jni::JNIEnv,
    _this: jni::objects::JObject,
) {
    pronto_core::mcp::stop();
    pronto_core::mcp::clear_memory_writer();
    prefs::update(|p| p.mcp_enabled = false);
}

/// Android 前台服务启动或进程被杀后 `START_STICKY` 重建：按已保存配置恢复 Rust MCP listener。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_NativePaths_ensureMcpRunning(
    _env: jni::JNIEnv,
    _this: jni::objects::JObject,
) -> jni::sys::jboolean {
    ensure_logger();
    match settings::ensure_mcp_running_from_prefs(store::global(), None) {
        Ok(port) => {
            prefs::update(|p| p.mcp_enabled = true);
            log::info!("ensureMcpRunning ok port={port}");
            jni::sys::JNI_TRUE
        }
        Err(err) => {
            log::warn!("ensureMcpRunning failed: {err}");
            jni::sys::JNI_FALSE
        }
    }
}

/// Kotlin `MainActivity.startRemoteInjectAsync` 完成全部后台拉取（记忆 + `inject_status.txt` + `thumbs.json` + LLM）
/// 后统一通知 Rust 重载缩略图缓存并推进世代，避免 UI 在缩略图写盘前过早刷新。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_MainActivity_notifyRemoteInjectFinished(
    _env: jni::JNIEnv,
    _this: jni::objects::JObject,
) {
    ensure_logger();
    let _ = pronto_core::image::load_remote_thumbs();
    if pronto_core::mcp::is_running() {
        let _ = settings::ensure_mcp_running_from_prefs(store::global(), None);
    }
    store::bump_generation();
}

/// Kotlin `MainActivity.onStop`：按用户偏好清掉本会话隐私解锁态。
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_dioxus_main_MainActivity_lockPrivacy(
    _env: jni::JNIEnv,
    _this: jni::objects::JObject,
) {
    if prefs::get().privacy_auto_lock {
        prefs::set_privacy_unlocked(false);
        prefs::set_privacy_decoy_mode(false);
        secure::set_secure(false);
        // 只改 prefs 不会触发重新渲染：解锁态的列表/卡片会继续显示到下一次操作。
        store::bump_generation();
    }
}

/// 深链目标 → 路由。
fn route_of(target: DeepTarget) -> Route {
    match target {
        DeepTarget::Home => Route::Home,
        DeepTarget::Detail(id) => Route::Detail(id),
        DeepTarget::Chat => Route::Chat,
        DeepTarget::Groups => Route::Groups,
        DeepTarget::Timeline => Route::Timeline,
        DeepTarget::Trash => Route::Trash,
        DeepTarget::Settings => Route::Settings,
        DeepTarget::PrivacySpace => Route::PrivacySpace,
        DeepTarget::Reminders => Route::Reminders,
        DeepTarget::NewMemory => Route::Editor(None),
    }
}

/// 底栏标签 → 路由。
fn tab_route(tab: Tab) -> Route {
    match tab {
        Tab::Memory => Route::Home,
        Tab::Groups => Route::Groups,
        Tab::Trash => Route::Trash,
        Tab::Settings => Route::Settings,
        Tab::Timeline => Route::Timeline,
        Tab::Chat => Route::Chat,
        Tab::Reminders => Route::Reminders,
    }
}

/// 横向滑动落点：只在三个底部标签页（记忆/分组/提醒事项）之间切换，顺序跟随
/// 用户在设置里改过的底栏顺序；到两端就停住，不循环。
fn swipe_target(current: Route, direction: crate::swipe::Slide) -> Option<Route> {
    let order: Vec<Route> = crate::prefs::get()
        .bottom_tabs()
        .iter()
        .map(|key| match *key {
            "groups" => Route::Groups,
            "reminders" => Route::Reminders,
            _ => Route::Home,
        })
        .collect();
    let pos = order.iter().position(|r| *r == current)?;
    let next = match direction {
        crate::swipe::Slide::Next => pos + 1,
        crate::swipe::Slide::Prev => pos.checked_sub(1)?,
    };
    order.get(next).cloned()
}

#[component]
fn App() -> Element {
    let store = store::global().clone();
    // 启动时清一次过期回收站（对齐 Kotlin 版 `purgeExpiredTrash`），并按偏好恢复 MCP 监听。
    use_hook(|| {
        let _purged = store::global().purge_expired_trash();
        if prefs::get().mcp_enabled {
            let _ = settings::ensure_mcp_running_from_prefs(store::global(), None);
        }
    });
    let mut route = use_signal(|| {
        match prefs::get()
            .bottom_tabs()
            .first()
            .copied()
            .unwrap_or("memory")
        {
            "groups" => Route::Groups,
            "reminders" => Route::Reminders,
            _ => Route::Home,
        }
    });
    let mut data_rev = use_signal(|| 0u32);
    // 历史对话页「继续此对话」带入的会话 id（切到 Chat 时消费一次）
    let mut resume_chat = use_signal(|| None::<i64>);
    // 一次性语义：进入 Chat 后清空，避免后续再进聊天页仍自动打开上一次的会话。
    {
        let mut resume_chat = resume_chat;
        use_effect(move || {
            if matches!(*route.peek(), Route::Chat) && resume_chat.peek().is_some() {
                resume_chat.set(None);
            }
        });
    }
    // 深链：冷启动的那一条在首帧直接消费；运行中的由下面的轮询接。
    // 轮询而不是写 Signal —— JNI 来自 Kotlin 主线程，Dioxus Signal 只能在本线程运行时写。
    if let Some(target) = deeplink::take_target().or_else(deeplink::take_disk_target) {
        route.set(route_of(target));
    }
    let mut deep_gen = use_signal(deeplink::generation);
    // 数据世代：后台 Provider 注入完成后自增，驱动整页重绘并重载缩略图映射。
    let mut store_gen = use_signal(store::generation);
    // 偏好世代：设置页的开关（瀑布流等）和主页顶栏布局切换都会 bump prefs 版本，
    // 轮询到变化就让 `data_rev` 自增，让「只改了偏好」也能立刻反映到当前页。
    let mut prefs_gen = use_signal(crate::prefs::rev);
    // 提醒/回收站页依赖「当前时间」：页面自身不会自己重绘，这里按分钟触发一次。
    let mut last_minute = use_signal(|| crate::store::now_minute());
    // 页内二级页（编辑「更多选项」、详情全屏看图）的返回请求信号：JNI 置位后由下面的
    // 轮询递增，页面内的 effect 订阅它去关掉自己这一层。
    let mut layer_req = use_signal(|| 0u32);
    use_context_provider(|| nav::BackLayerRequest(layer_req));
    // 系统返回键：Rust 侧路由栈（见 `nav` 模块）。
    // 冷启动深链会在下面把 route 直接置成目标页；上一级必须从 Home 起算，
    // 否则返回栈缺一级（详情页返回直接退出 App）。
    let mut last_route = use_signal(|| Route::Home);
    use_effect(move || {
        let current = route.read().clone();
        let prev = last_route.peek().clone();
        if current == prev {
            return;
        }
        if nav::take_suppress() {
            last_route.set(current);
            return;
        }
        nav::record(prev, &current);
        // 换页后旧页面的二级页随卸载消失，清掉登记，避免新页面误判「还有一层」。
        nav::set_layer_open(false);
        last_route.set(current);
    });
    // 返回键由 Kotlin JNI 写收件箱，UI 每 60ms 轮询消费（肉眼无感）。
    use_future(move || async move {
        loop {
            tokio::time::sleep(std::time::Duration::from_millis(60)).await;
            if let Some(target) = nav::take_target() {
                nav::mark_suppress();
                route.set(target);
            }
            if nav::take_layer_back() {
                let next = {
                    let v = layer_req.read();
                    *v + 1
                };
                layer_req.set(next);
            }
            if let Some(direction) = crate::swipe::take() {
                let current_route = route.peek().clone();
                if let Some(next) = swipe_target(current_route, direction) {
                    crate::swipe::animate(direction);
                    route.set(next);
                }
            }
        }
    });
    // 首页下滑手势：JS 侧监听（需要 window.scrollY 判断页面在顶部），只启动一次。
    use_future(crate::gesture::listen);
    // 横向滑动切页：同样是 JS 监听 + 轮询消费，只在三个底部标签页之间生效。
    use_future(crate::swipe::listen);
    use_future(move || async move {
        loop {
            tokio::time::sleep(std::time::Duration::from_millis(300)).await;
            let now = deeplink::generation();
            if now != *deep_gen.peek() {
                deep_gen.set(now);
                if let Some(target) = deeplink::take_target() {
                    route.set(route_of(target));
                }
            } else if let Some(target) = deeplink::take_disk_target() {
                route.set(route_of(target));
            }
            if matches!(*route.peek(), Route::Reminders | Route::Trash) {
                let minute = crate::store::now_minute();
                if minute != *last_minute.peek() {
                    last_minute.set(minute);
                    let next = {
                        let v = data_rev.peek();
                        *v + 1
                    };
                    data_rev.set(next);
                }
            }
            let data_gen = store::generation();
            let data_changed = data_gen != *store_gen.peek();
            let prefs_now = crate::prefs::rev();
            let prefs_changed = prefs_now != *prefs_gen.peek();
            if data_changed || prefs_changed {
                if data_changed {
                    store_gen.set(data_gen);
                    // 缩略图可能刚由后台 injectThumbs 写入
                    let _ = pronto_core::image::load_remote_thumbs();
                }
                if prefs_changed {
                    prefs_gen.set(prefs_now);
                }
                let next = {
                    let v = data_rev.read();
                    *v + 1
                };
                data_rev.set(next);
            }
        }
    });

    let rev = *data_rev.read();
    let current = route.read().clone();

    match current {
        Route::Home => rsx! {
            style { dangerous_inner_html: global_css_once() }
            HomePage {
                store: store.clone(),
                rev: rev,
                on_open: move |m: Memory| route.set(Route::Detail(m.id)),
                on_new: move |_| route.set(Route::Editor(None)),
                on_tab: move |tab: Tab| route.set(tab_route(tab)),
                on_privacy: move |_| route.set(Route::PrivacySpace),
            }
        },
        Route::Detail(id) => match store.get_visible(id) {
            Some(memory) => rsx! {
                style { dangerous_inner_html: global_css_once() }
                DetailPage {
                    memory: memory,
                    store: store.clone(),
                    rev: rev,
                    on_back: move |_| route.set(Route::Home),
                    on_edit: move |m: Memory| route.set(Route::Editor(Some(m.id))),
                }
            },
            None => {
                route.set(Route::Home);
                rsx! { style { dangerous_inner_html: global_css_once() } div {} }
            }
        },
        Route::Editor(edit_id) => {
            let editing = edit_id.and_then(|id| store.get(id));
            let return_route = edit_id.map(Route::Detail).unwrap_or(Route::Home);
            rsx! {
                style { dangerous_inner_html: global_css_once() }
                EditorSheet {
                    store: store.clone(),
                    editing: editing,
                    on_close: move |_| {
                        let next = {
                            let v = data_rev.read();
                            *v + 1
                        };
                        data_rev.set(next);
                        route.set(return_route.clone());
                    },
                }
            }
        }
        Route::Groups => rsx! {
            style { dangerous_inner_html: global_css_once() }
            GroupsPage {
                store: store.clone(),
                rev: rev,
                on_tab: move |tab: Tab| route.set(tab_route(tab)),
                on_new: move |_| route.set(Route::Editor(None)),
                on_open_group: move |id: i64| route.set(Route::GroupDetail(id)),
            }
        },
        Route::GroupDetail(id) => {
            let gname = store
                .list_groups()
                .into_iter()
                .find(|g| g.id == id)
                .map(|g| g.name)
                .unwrap_or_else(|| "分组".into());
            let members: Vec<Memory> = store
                .list()
                .into_iter()
                .filter(|m| m.group_id == id)
                .collect();
            rsx! {
                style { dangerous_inner_html: global_css_once() }
                GroupDetailPage {
                    name: gname,
                    members: members,
                    on_back: move |_| route.set(Route::Groups),
                    on_open: move |m: Memory| route.set(Route::Detail(m.id)),
                }
            }
        }
        Route::Timeline => rsx! {
            style { dangerous_inner_html: global_css_once() }
            TimelinePage {
                store: store.clone(),
                rev: rev,
                on_back: move |_| {
                    // 从首页菜单或设置里的「查看时间轴」进来时，返回都交给导航栈。
                    if !crate::nav::request_back() {
                        route.set(Route::Home);
                    }
                },
                on_open: move |m: Memory| route.set(Route::Detail(m.id)),
            }
        },
        Route::Trash => rsx! {
            style { dangerous_inner_html: global_css_once() }
            TrashPage {
                store: store.clone(),
                rev: rev,
                on_back: move |_| route.set(Route::Home),
            }
        },
        Route::Settings => rsx! {
            style { dangerous_inner_html: global_css_once() }
            SettingsPage {
                on_back: move |_| route.set(Route::Home),
                on_navigate: move |t: SettingsTarget| route.set(Route::SettingsSub(t)),
            }
        },
        Route::Chat => rsx! {
            style { dangerous_inner_html: global_css_once() }
            ChatPage {
                store: store.clone(),
                on_back: move |_| route.set(Route::Home),
                on_new_memory: move |_| route.set(Route::Editor(None)),
                on_open_history: move |_| route.set(Route::ChatHistory),
                initial_session: *resume_chat.read(),
            }
        },
        Route::ChatHistory => rsx! {
            style { dangerous_inner_html: global_css_once() }
            ChatHistoryPage {
                store: store.clone(),
                on_back: move |_| route.set(Route::Chat),
                on_continue: move |session: crate::store::ChatSession| {
                    resume_chat.set(Some(session.id));
                    route.set(Route::Chat);
                },
            }
        },
        Route::PrivacySpace => rsx! {
            style { dangerous_inner_html: global_css_once() }
            PrivacySpacePage {
                store: store.clone(),
                on_back: move |_| route.set(Route::Home),
                on_open: move |m: Memory| route.set(Route::Detail(m.id)),
            }
        },
        Route::Reminders => rsx! {
            style { dangerous_inner_html: global_css_once() }
            RemindersPage {
                store: store.clone(),
                rev: rev,
                on_tab: move |tab: Tab| route.set(tab_route(tab)),
                on_new: move |_| route.set(Route::Editor(None)),
                on_open: move |m: Memory| route.set(Route::Detail(m.id)),
            }
        },
        Route::AppLock => rsx! {
            style { dangerous_inner_html: global_css_once() }
            AppLockPage { on_back: move |_| route.set(Route::Settings) }
        },
        Route::SettingsSub(target) => match target {
            SettingsTarget::About => rsx! {
                style { dangerous_inner_html: global_css_once() }
                AboutPage { on_back: move |_| route.set(Route::Settings) }
            },
            SettingsTarget::Data => rsx! {
                style { dangerous_inner_html: global_css_once() }
                DataPage { on_back: move |_| route.set(Route::Settings) }
            },
            SettingsTarget::Personalization => rsx! {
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
            },
            SettingsTarget::Ai => rsx! {
                style { dangerous_inner_html: global_css_once() }
                AiPage { on_back: move |_| route.set(Route::Settings) }
            },
            SettingsTarget::Backup => rsx! {
                style { dangerous_inner_html: global_css_once() }
                BackupPage { on_back: move |_| route.set(Route::Settings) }
            },
            SettingsTarget::Privacy => rsx! {
                style { dangerous_inner_html: global_css_once() }
                PrivacyPage { on_back: move |_| route.set(Route::Settings) }
            },
            SettingsTarget::AppLock => rsx! {
                style { dangerous_inner_html: global_css_once() }
                AppLockPage { on_back: move |_| route.set(Route::Settings) }
            },
            SettingsTarget::Trash => rsx! {
                style { dangerous_inner_html: global_css_once() }
                TrashPage { store: store.clone(), rev: rev, on_back: move |_| route.set(Route::Settings) }
            },
            SettingsTarget::Timeline => rsx! {
                style { dangerous_inner_html: global_css_once() }
                TimelineSettingsPage {
                    on_back: move |_| route.set(Route::Settings),
                    on_open_timeline: move |_| route.set(Route::Timeline),
                }
            },
            SettingsTarget::Help => rsx! {
                style { dangerous_inner_html: global_css_once() }
                HelpPage { on_back: move |_| route.set(Route::Settings) }
            },
            SettingsTarget::UpdateSettings => rsx! {
                style { dangerous_inner_html: global_css_once() }
                UpdateSettingsPage { on_back: move |_| route.set(Route::Settings) }
            },
            SettingsTarget::Changelog => rsx! {
                style { dangerous_inner_html: global_css_once() }
                ChangelogPage { on_back: move |_| route.set(Route::Settings) }
            },
            SettingsTarget::UserAgreement => rsx! {
                style { dangerous_inner_html: global_css_once() }
                UserAgreementPage { on_back: move |_| route.set(Route::Settings) }
            },
            SettingsTarget::PrivacyPolicy => rsx! {
                style { dangerous_inner_html: global_css_once() }
                PrivacyPolicyPage { on_back: move |_| route.set(Route::Settings) }
            },
            SettingsTarget::None => rsx! {
                style { dangerous_inner_html: global_css_once() }
                div {}
            },
        },
    }
}

/// 分组详情：组内记忆列表。
#[component]
fn GroupDetailPage(
    name: String,
    members: Vec<Memory>,
    on_back: EventHandler<()>,
    on_open: EventHandler<Memory>,
) -> Element {
    let now = use_memo(pronto_core::timefmt::now_ms);
    rsx! {
        div { class: "app",
            header { class: "topbar",
                button { class: "round-btn", aria_label: "返回", onclick: move |_| on_back.call(()), "‹" }
                h1 { "{name}" }
                div { class: "actions" }
            }
            main { class: "content",
                if members.is_empty() {
                    div { class: "empty-state",
                        div { class: "empty-icon", "✓" }
                        h2 { "该分组暂无记忆" }
                        p { "在编辑器里选择分组后即可归入。" }
                    }
                }
                for memory in members {
                    GroupMemberCard {
                        key: "{memory.id}",
                        memory: memory.clone(),
                        now: *now.read(),
                        on_open: on_open.clone(),
                    }
                }
            }
        }
    }
}

#[component]
fn GroupMemberCard(memory: Memory, now: i64, on_open: EventHandler<Memory>) -> Element {
    use pronto_core::timefmt::format_time;
    let stamp = format_time(memory.updated_at, now);
    let card = memory.clone();
    let title = if memory.title.is_empty() {
        memory.content.chars().take(30).collect::<String>()
    } else {
        memory.title.clone()
    };
    rsx! {
        article {
            class: "card",
            role: "button",
            onclick: move |_| on_open.call(card.clone()),
            div { class: "card-head",
                span { class: "card-time", "{stamp}" }
            }
            h2 { "{title}" }
        }
    }
}
