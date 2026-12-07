//! 轻量用户偏好（主题色 / 瀑布流 / 隐私 PIN 开关等），落盘到应用私有文件。
//!
//! 不用 MMKV/Proto：P2–P4 过渡期几个布尔/字符串足够；P5 可再迁到统一配置。

use std::path::PathBuf;
use std::sync::Mutex;

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Prefs {
    /// 强调色 key（theme_color_names 同源），空 = 默认橙。
    #[serde(default)]
    pub theme_color: String,
    #[serde(default)]
    pub waterfall: bool,
    #[serde(default)]
    pub dark_mode: bool,
    /// 主题模式：`system` / `light` / `dark`；空串 = 旧数据，按 `dark_mode` 判。
    #[serde(default)]
    pub theme_mode: String,
    /// 隐私记忆开关（UI 级；校验仍走 PIN 文件桥）。
    #[serde(default)]
    pub privacy_on: bool,
    /// 旧版明文 PIN（迁移用）：只在读到老 `ui_prefs.json` 时非空，迁移后立即清空且不再写盘。
    #[serde(default, skip_serializing_if = "String::is_empty")]
    pub privacy_pin: String,
    /// PIN 的 PBKDF2 哈希（hex）；空 = 未设置。**明文永不落盘**。
    #[serde(default)]
    pub privacy_pin_hash: String,
    /// PIN 的盐（hex）。
    #[serde(default)]
    pub privacy_pin_salt: String,
    /// 诱饵 PIN 的 PBKDF2 哈希（hex）；空 = 未设置。
    #[serde(default)]
    pub privacy_decoy_hash: String,
    /// 诱饵 PIN 的盐（hex）。
    #[serde(default)]
    pub privacy_decoy_salt: String,
    /// 个性化背景图（应用私有目录里的绝对路径）；空 = 用主题渐变。
    ///
    /// P3 之前只有这一种背景；现在由 `background_id` 统一表达（自定义图 = `file:<path>`），
    /// 本字段保留用于读旧数据。
    #[serde(default)]
    pub background_image: String,
    /// 记忆页背景 id（与 Kotlin `MemoryBackgrounds` 同源）：
    /// `gradient` / `solid:<key>` / `scene:<key>` / `file:<path>`；空 = 旧数据。
    #[serde(default)]
    pub background_id: String,

    // ── P3 显示与材质 ──────────────────────────────────────────────
    /// 顶栏毛玻璃（Kotlin MotionPrefs.topBarBlur）。
    #[serde(default = "default_true")]
    pub header_blur: bool,
    /// 照片背景模糊（Kotlin MotionPrefs.backgroundBlur）。
    #[serde(default = "default_true")]
    pub background_blur: bool,
    /// 设置列表分割线（Kotlin SettingsPrefs.dividerVisible）。
    #[serde(default = "default_true")]
    pub divider_visible: bool,
    /// 材质：glass / frost / solid（Kotlin AppearancePrefs.material）。
    #[serde(default = "default_material")]
    pub material: String,
    /// 预测性返回手势；Android 壳消费同名字段。
    #[serde(default = "default_true")]
    pub predictive_back: bool,
    /// 减少动态效果：WebView 侧关闭 CSS 动画/过渡。
    #[serde(default)]
    pub reduced_motion: bool,

    // ── P5 时间轴 ──────────────────────────────────────────────────
    /// 时间轴顶部「{year} 年度回顾」卡片。
    #[serde(default = "default_true")]
    pub timeline_year_review: bool,
    /// 时间轴「那年今日」横排卡片。
    #[serde(default = "default_true")]
    pub timeline_on_this_day: bool,
    /// 时间轴卡片右侧的缩略图。
    #[serde(default = "default_true")]
    pub timeline_images: bool,

    // ── P3 导航偏好 ────────────────────────────────────────────────
    /// 自定义分组顺序；未列出的分组按原顺序追加。
    #[serde(default)]
    pub group_order: Vec<i64>,
    /// 底栏页签与顺序：memory / groups / reminders。
    #[serde(default)]
    pub bottom_tabs: Vec<String>,
    /// 快捷功能：new / timeline / search / privacy。
    #[serde(default)]
    pub quick_features: Vec<String>,
    /// 是否由用户显式配置过快捷功能（区分旧数据默认值与「全部关闭」）。
    #[serde(default)]
    pub quick_features_configured: bool,

    // ── P3/P4 AI 与 MCP ─────────────────────────────────────────────
    /// AI 总开关。关闭后聊天不再发起 LLM 请求。
    #[serde(default = "default_true")]
    pub ai_enabled: bool,
    /// 失败自动重试一次。
    #[serde(default)]
    pub ai_retry: bool,
    /// 节省模式：缩短上下文与回复预算。
    #[serde(default)]
    pub ai_save_mode: bool,
    /// Agent 模式：在系统提示中声明可主动使用记忆上下文。
    #[serde(default)]
    pub agent_mode: bool,
    /// MCP 端口（1024–65535）。
    #[serde(default = "default_mcp_port")]
    pub mcp_port: u16,
    /// 允许局域网访问（绑定 0.0.0.0，仍要求 Bearer token）。
    #[serde(default)]
    pub mcp_allow_lan: bool,
    /// 用户选择的 MCP 开关；进程重建后由 Kotlin 前台服务恢复。
    #[serde(default)]
    pub mcp_enabled: bool,

    /// 隐私记忆切后台自动上锁（Rust 轮询 + Kotlin 生命周期桥）。
    #[serde(default = "default_true")]
    pub privacy_auto_lock: bool,
    /// 应用锁生物识别开关（Kotlin 壳为真源，Rust 只保存 UI 状态）。
    #[serde(default)]
    pub app_lock_biometric: bool,
    /// 隐私记忆生物识别解锁（与隐私 PIN 独立，Kotlin 壳执行）。
    #[serde(default)]
    pub privacy_biometric: bool,
    /// 应用锁开关（镜像 Kotlin AppLock.isEnabled；PIN 本体由 app-rs 壳持有）。
    #[serde(default)]
    pub app_lock_on: bool,
    /// 启动图标风格：default / glass / mono（Kotlin activity-alias）。
    #[serde(default = "default_app_icon")]
    pub app_icon_style: String,
}

fn default_true() -> bool {
    true
}

fn default_material() -> String {
    "glass".into()
}

fn default_mcp_port() -> u16 {
    8711
}

fn default_app_icon() -> String {
    "default".into()
}

impl Default for Prefs {
    /// 与 Kotlin `AppearancePrefs` 一致：默认单列、跟随系统。
    fn default() -> Self {
        Self {
            theme_color: String::new(),
            waterfall: false,
            dark_mode: false,
            theme_mode: "system".into(),
            privacy_on: false,
            privacy_pin: String::new(),
            privacy_pin_hash: String::new(),
            privacy_pin_salt: String::new(),
            privacy_decoy_hash: String::new(),
            privacy_decoy_salt: String::new(),
            background_image: String::new(),
            background_id: String::new(),
            header_blur: true,
            background_blur: true,
            divider_visible: true,
            material: "glass".into(),
            predictive_back: true,
            reduced_motion: false,
            timeline_year_review: true,
            timeline_on_this_day: true,
            timeline_images: true,
            group_order: Vec::new(),
            bottom_tabs: Vec::new(),
            quick_features: Vec::new(),
            quick_features_configured: false,
            ai_enabled: true,
            ai_retry: false,
            ai_save_mode: false,
            agent_mode: false,
            mcp_port: 8711,
            mcp_allow_lan: false,
            mcp_enabled: false,
            privacy_auto_lock: true,
            app_lock_biometric: false,
            privacy_biometric: false,
            app_lock_on: false,
            app_icon_style: "default".into(),
        }
    }
}

static PREFS: Mutex<Option<Prefs>> = Mutex::new(None);

/// 偏好版本号：每次 `set`/`update` 自增，`lib::global_css` 用它决定要不要重建样式缓存。
static REV: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);

/// 当前偏好版本（单调递增）。
pub fn rev() -> u64 {
    REV.load(std::sync::atomic::Ordering::SeqCst)
}
static PRIVACY_UNLOCKED: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);
static PRIVACY_DECOY_MODE: std::sync::atomic::AtomicBool =
    std::sync::atomic::AtomicBool::new(false);

/// 本会话隐私 PIN 是否已通过（不落盘）。
pub fn privacy_unlocked() -> bool {
    PRIVACY_UNLOCKED.load(std::sync::atomic::Ordering::SeqCst)
        && !PRIVACY_DECOY_MODE.load(std::sync::atomic::Ordering::SeqCst)
}

/// 当前是否处于诱饵 PIN 的空隐私视图。
pub fn privacy_decoy_mode() -> bool {
    PRIVACY_DECOY_MODE.load(std::sync::atomic::Ordering::SeqCst)
}

pub fn set_privacy_unlocked(v: bool) {
    PRIVACY_UNLOCKED.store(v, std::sync::atomic::Ordering::SeqCst);
    if v {
        PRIVACY_DECOY_MODE.store(false, std::sync::atomic::Ordering::SeqCst);
    }
}

pub fn set_privacy_decoy_mode(v: bool) {
    PRIVACY_DECOY_MODE.store(v, std::sync::atomic::Ordering::SeqCst);
    if v {
        PRIVACY_UNLOCKED.store(false, std::sync::atomic::Ordering::SeqCst);
    }
}

/// 主题模式（三态）。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ThemeMode {
    System,
    Light,
    Dark,
}

impl Prefs {
    /// 是否已设置副作用 PIN。
    pub fn has_pin(&self) -> bool {
        !self.privacy_pin_hash.trim().is_empty()
    }

    /// 校验 PIN（常数时间比较；未设置时恒 false）。
    pub fn verify_pin(&self, pin: &str) -> bool {
        if !self.has_pin() {
            return false;
        }
        pronto_core::pin::verify_pin(pin, &self.privacy_pin_salt, &self.privacy_pin_hash)
    }

    pub fn has_decoy_pin(&self) -> bool {
        !self.privacy_decoy_hash.trim().is_empty()
    }

    pub fn verify_decoy_pin(&self, pin: &str) -> bool {
        self.has_decoy_pin()
            && pronto_core::pin::verify_pin(pin, &self.privacy_decoy_salt, &self.privacy_decoy_hash)
    }

    /// 解析主题模式：新字段优先，空串回落 `dark_mode`（兼容旧 `ui_prefs.json`）。
    pub fn theme_mode(&self) -> ThemeMode {
        match self.theme_mode.trim() {
            "system" => ThemeMode::System,
            "light" => ThemeMode::Light,
            "dark" => ThemeMode::Dark,
            _ if self.dark_mode => ThemeMode::Dark,
            _ => ThemeMode::System,
        }
    }

    /// 底栏页签：非法值丢弃，至少保留一个；空列表回退默认三项。
    pub fn bottom_tabs(&self) -> Vec<&'static str> {
        const ALL: [&str; 3] = ["memory", "groups", "reminders"];
        let mut seen = std::collections::HashSet::new();
        let mut out: Vec<&'static str> = self
            .bottom_tabs
            .iter()
            .filter_map(|raw| ALL.iter().copied().find(|key| *key == raw.trim()))
            .filter(|key| seen.insert(*key))
            .collect();
        if out.is_empty() {
            out = ALL.to_vec();
        }
        out
    }

    /// 快捷功能：顺序保存，未知值忽略；空列表表示用户主动全部关闭。
    pub fn quick_features(&self) -> Vec<&'static str> {
        // 隐私记忆入口已移到首页下滑手势，不再出现在「更多」快捷功能里。
        const ALL: [&str; 3] = ["new", "timeline", "search"];
        if !self.quick_features_configured {
            return ALL.to_vec();
        }
        self.quick_features
            .iter()
            .filter_map(|raw| ALL.iter().copied().find(|key| *key == raw.trim()))
            .collect()
    }

    /// 分组排序：去重并丢弃非正数 id。
    pub fn group_order(&self) -> Vec<i64> {
        let mut seen = std::collections::HashSet::new();
        self.group_order
            .iter()
            .copied()
            .filter(|id| *id > 0 && seen.insert(*id))
            .collect()
    }

    pub fn material(&self) -> &'static str {
        match self.material.trim() {
            "frost" => "frost",
            "solid" => "solid",
            _ => "glass",
        }
    }

    pub fn mcp_port(&self) -> u16 {
        self.mcp_port.clamp(1024, 65535)
    }
}

/// 恢复默认外观与导航偏好：主题、材质、底栏、快捷功能、分组排序。
///
/// 刻意不动 `privacy_on` / `privacy_pin` / `privacy_auto_lock`——把 PIN 清掉会让隐私记忆直接暴露。
pub fn reset_appearance() {
    update(|p| {
        p.theme_color.clear();
        p.theme_mode = "system".into();
        p.dark_mode = false;
        p.waterfall = false;
        p.background_image.clear();
        p.background_id.clear();
        p.header_blur = true;
        p.background_blur = true;
        p.divider_visible = true;
        p.material = "glass".into();
        p.predictive_back = true;
        p.reduced_motion = false;
        p.group_order.clear();
        p.bottom_tabs.clear();
        p.quick_features.clear();
        p.quick_features_configured = false;
        p.app_icon_style = "default".into();
    });
}

/// 恢复 AI/MCP 默认配置；LLM 地址与密钥由用户单独管理，不在这里清空。
pub fn reset_ai_mcp() {
    update(|p| {
        p.ai_enabled = true;
        p.ai_retry = false;
        p.ai_save_mode = false;
        p.agent_mode = false;
        p.mcp_port = 8711;
        p.mcp_allow_lan = false;
        p.mcp_enabled = false;
    });
}

/// 设置 PIN：校验形态 → 新盐 → PBKDF2 哈希；同时清掉可能存在的明文。
pub fn set_pin(pin: &str) -> Result<(), String> {
    if !pronto_core::pin::is_valid_pin(pin) {
        return Err("PIN 需 4–12 位数字".into());
    }
    if get().verify_decoy_pin(pin) {
        return Err("真实隐私 PIN 不能与诱饵 PIN 相同".into());
    }
    let salt = pronto_core::pin::new_salt_hex();
    let hash = pronto_core::pin::hash_pin(pin, &salt).ok_or("PIN 哈希失败（盐无效）")?;
    update(|p| {
        p.privacy_pin.clear();
        p.privacy_pin_salt = salt;
        p.privacy_pin_hash = hash;
    });
    Ok(())
}

/// 设置诱饵 PIN：单独加盐哈希，不能与真实 PIN 相同。
pub fn set_decoy_pin(pin: &str) -> Result<(), String> {
    if !pronto_core::pin::is_valid_pin(pin) {
        return Err("诱饵 PIN 需 4–12 位数字".into());
    }
    let current = get();
    if !current.has_pin() {
        return Err("请先设置真实隐私 PIN".into());
    }
    if current.verify_pin(pin) {
        return Err("诱饵 PIN 不能与真实隐私 PIN 相同".into());
    }
    let salt = pronto_core::pin::new_salt_hex();
    let hash = pronto_core::pin::hash_pin(pin, &salt).ok_or("诱饵 PIN 哈希失败（盐无效）")?;
    update(|p| {
        p.privacy_decoy_salt = salt;
        p.privacy_decoy_hash = hash;
    });
    Ok(())
}

pub fn clear_decoy_pin() {
    update(|p| {
        p.privacy_decoy_salt.clear();
        p.privacy_decoy_hash.clear();
    });
    set_privacy_decoy_mode(false);
}

/// 关闭隐私密码：清掉哈希与盐，同时关闭隐私记忆（没有 PIN 就进不了隐私空间，
/// 否则隐私内容会从普通页和隐私页同时消失）；诱饵 PIN 一并清除。应用锁 PIN 不动。
pub fn clear_pin() {
    update(|p| {
        p.privacy_pin.clear();
        p.privacy_pin_hash.clear();
        p.privacy_pin_salt.clear();
        p.privacy_on = false;
    });
    clear_decoy_pin();
    set_privacy_unlocked(false);
}

/// 旧数据迁移：把明文 `privacyPin` 换成哈希，迁移后立刻落盘。
///
/// 返回 `true` 表示发生了迁移（调用方无需关心，`get()` 内部已处理）。
fn migrate_plaintext_pin(p: &mut Prefs) -> bool {
    if p.privacy_pin.is_empty() {
        return false;
    }
    let pin = std::mem::take(&mut p.privacy_pin);
    if p.privacy_pin_hash.is_empty() {
        if let Ok(salt) = std::panic::catch_unwind(|| pronto_core::pin::new_salt_hex()) {
            if let Some(hash) = pronto_core::pin::hash_pin(&pin, &salt) {
                p.privacy_pin_salt = salt;
                p.privacy_pin_hash = hash;
            }
        }
    }
    true
}

fn prefs_path() -> PathBuf {
    pronto_core::paths::file("ui_prefs.json")
}

/// 读取（首次从磁盘加载）。
pub fn get() -> Prefs {
    let mut slot = PREFS.lock().expect("prefs");
    if let Some(p) = slot.clone() {
        return p;
    }
    let mut p: Prefs = std::fs::read_to_string(prefs_path())
        .ok()
        .and_then(|t| serde_json::from_str::<Prefs>(&t).ok())
        .unwrap_or_default();
    if migrate_plaintext_pin(&mut p) {
        // 迁移结果必须立刻覆盖磁盘，否则明文还会在文件里躺着。
        write_prefs(&p);
    }
    *slot = Some(p.clone());
    p
}

/// 写入并落盘（不做缓存，供迁移/内部使用）。
fn write_prefs(next: &Prefs) {
    if let Ok(json) = serde_json::to_string_pretty(next) {
        let _ = std::fs::write(prefs_path(), json);
    }
}

/// 写入并落盘。
pub fn set(next: Prefs) {
    write_prefs(&next);
    if let Ok(mut slot) = PREFS.lock() {
        *slot = Some(next);
    }
    REV.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
}

pub fn update(f: impl FnOnce(&mut Prefs)) {
    let mut p = get();
    f(&mut p);
    set(p);
}

/// 强调色候选（对齐 Kotlin SettingsPrefs.themeColorNames）。
pub const THEME_COLORS: &[(&str, &str, &str)] = &[
    // (key, label, accent hex)
    ("default", "默认橙", "#FF6900"),
    ("blue", "晴空蓝", "#3B82F6"),
    ("green", "松石绿", "#10B981"),
    ("purple", "暮紫", "#8B5CF6"),
    ("pink", "樱粉", "#EC4899"),
    ("red", "朱砂", "#EF4444"),
];

pub fn accent_hex(key: &str) -> &'static str {
    THEME_COLORS
        .iter()
        .find(|(k, _, _)| *k == key)
        .map(|(_, _, c)| *c)
        .unwrap_or("#FF6900")
}

/// 生成覆盖 :root 强调色的 CSS。
pub fn accent_css() -> String {
    let hex = accent_hex(&get().theme_color);
    let dark = hex.trim_start_matches('#');
    // 品牌渐变用同色稍亮/稍暗近似
    format!(
        ":root{{--sg-accent:{hex};--sg-accent-text:{hex};--sg-brand-from:{hex};--sg-brand-to:{hex};}}"
    )
    .replace("{hex}", hex)
    // silence unused
    .replace("{dark}", dark)
}

/// 显示/材质偏好的 CSS 覆盖（P3）。
///
/// 这里只生成用户可关掉的装饰层，不改变布局数值：
/// - `header_blur=false`：顶栏改为半透明纯色，不做 backdrop blur；
/// - `material=frost`：提高玻璃模糊与不透明度；
/// - `material=solid`：关闭所有 backdrop blur，玻璃面改为实色；
/// - `divider_visible=false`：隐藏设置分组内的发丝线；
/// - `reduced_motion=true`：关闭 CSS 动画与过渡。
pub fn appearance_css() -> String {
    let p = get();
    let mut css = String::new();
    if !p.header_blur {
        css.push_str(
            ".topbar::before{-webkit-backdrop-filter:none!important;backdrop-filter:none!important;background:color-mix(in srgb,var(--sg-bg) 88%,transparent)!important;}\n",
        );
    }
    match p.material() {
        "frost" => css.push_str(
            ":root{--sg-glass-fill:color-mix(in srgb,var(--sg-card) 72%,transparent);--sg-glass-line:color-mix(in srgb,var(--sg-card) 82%,transparent);}\n.topbar::before,.chip,.tabbar,.round-btn{-webkit-backdrop-filter:blur(22px) saturate(140%)!important;backdrop-filter:blur(22px) saturate(140%)!important;}\n",
        ),
        "solid" => css.push_str(
            ":root{--sg-glass-fill:var(--sg-card);--sg-glass-line:var(--sg-hairline);}\n.topbar::before,.chip,.tabbar,.round-btn,.menu-scrim,.bottom-sheet{-webkit-backdrop-filter:none!important;backdrop-filter:none!important;}\n.topbar::before{background:var(--sg-bg)!important;}\n",
        ),
        _ => {}
    }
    if !p.divider_visible {
        css.push_str(".set-div{display:none!important;}\n");
    }
    if p.reduced_motion {
        css.push_str("*,*::before,*::after{animation:none!important;transition:none!important;scroll-behavior:auto!important;}\n");
    }
    css
}

/// 背景图样式：把用户选的图内联成 data URL 盖在 `.app` 的渐变之上。
///
/// - 未设置 → 返回空串（沿用主题渐变，零开销）
/// - 图片不可用 → 返回一条注释，不破坏页面
/// - 结果按 `(路径, 大小, 修改时间)` 缓存，翻页时不会反复读盘/编码
pub fn background_css() -> String {
    static CACHE: Mutex<Option<(String, String)>> = Mutex::new(None);
    let prefs = get();
    // 新字段优先；旧数据只有 background_image，按 file: 处理。
    let id = {
        let id = prefs.background_id.trim().to_string();
        if !id.is_empty() {
            id
        } else {
            let legacy = prefs.background_image.trim().to_string();
            if legacy.is_empty() {
                "gradient".to_string()
            } else {
                format!("file:{legacy}")
            }
        }
    };
    if id == "gradient" {
        return String::new();
    }
    let dark = matches!(prefs.theme_mode(), ThemeMode::Dark);
    if !id.starts_with("file:") {
        // 场景 / 纯色：纯字符串计算，按 id 缓存。
        let key = format!("{id}|{dark}|blur={}", prefs.background_blur);
        if let Ok(slot) = CACHE.lock() {
            if let Some((cached_key, css)) = slot.as_ref() {
                if cached_key == &key {
                    return css.clone();
                }
            }
        }
        let mut css = crate::scene::css_for_with_blur(&id, dark, prefs.background_blur);
        if matches!(prefs.theme_mode(), ThemeMode::System) {
            // 跟随系统时给纯色补一份深色覆盖；图片背景不区分深浅。
            if id.starts_with("solid:") {
                let night = crate::scene::css_for_with_blur(&id, true, prefs.background_blur);
                if !night.is_empty() {
                    css.push_str("@media (prefers-color-scheme: dark){\n");
                    css.push_str(&night);
                    css.push_str("}\n");
                }
            }
        }
        if let Ok(mut slot) = CACHE.lock() {
            *slot = Some((key, css.clone()));
        }
        return css;
    }
    let path = id.trim_start_matches("file:").trim().to_string();
    if path.is_empty() {
        return String::new();
    }
    let key = match std::fs::metadata(&path) {
        Ok(meta) => {
            let mtime = meta
                .modified()
                .ok()
                .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
                .map(|d| d.as_secs())
                .unwrap_or(0);
            format!(
                "{path}|{}|{mtime}|blur={}",
                meta.len(),
                prefs.background_blur
            )
        }
        Err(e) => {
            return format!(".app.memory-bg{{/* 背景图读不到：{e} */}}\n");
        }
    };
    if let Ok(slot) = CACHE.lock() {
        if let Some((cached_key, css)) = slot.as_ref() {
            if cached_key == &key {
                return css.clone();
            }
        }
    }
    let css = match pronto_core::image::data_url(&path, pronto_core::image::MAX_IMAGE_BYTES) {
        Ok(url) if prefs.background_blur => format!(
            ".app.memory-bg{{isolation:isolate;overflow-x:clip;background-image:linear-gradient(180deg,rgba(0,0,0,.16),rgba(0,0,0,.26) 58%,rgba(0,0,0,.36));background-size:cover;}}\n\
             .app.memory-bg::before{{content:\"\";position:absolute;inset:-14px;z-index:-1;pointer-events:none;background-image:url(\"{url}\");background-size:cover;background-position:center;filter:blur(12px);transform:scale(1.05);}}\n\
"
        ),
        Ok(url) => format!(
            ".app.memory-bg{{background-image:linear-gradient(180deg,rgba(0,0,0,.16),rgba(0,0,0,.26) 58%,rgba(0,0,0,.36)),url(\"{url}\");\
             background-size:cover,cover;background-position:center,center;\
             background-repeat:no-repeat,no-repeat;}}\n"
        ),
        Err(e) => format!(".app.memory-bg{{/* 背景图不可用：{e} */}}\n"),
    };
    if let Ok(mut slot) = CACHE.lock() {
        *slot = Some((key, css.clone()));
    }
    css
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn default_accent_is_orange() {
        assert_eq!(accent_hex("nope"), "#FF6900");
        assert_eq!(accent_hex("blue"), "#3B82F6");
    }

    #[test]
    fn fresh_defaults_match_kotlin() {
        let p = Prefs::default();
        assert!(!p.waterfall);
        assert_eq!(p.theme_mode(), ThemeMode::System);
        assert_eq!(p.bottom_tabs(), vec!["memory", "groups", "reminders"]);
    }

    #[test]
    fn bottom_tabs_are_sanitized_and_never_empty() {
        let mut p = Prefs::default();
        p.bottom_tabs = vec!["groups".into(), "bogus".into(), "groups".into()];
        assert_eq!(p.bottom_tabs(), vec!["groups"]);
        p.bottom_tabs.clear();
        assert_eq!(p.bottom_tabs(), vec!["memory", "groups", "reminders"]);
    }

    #[test]
    fn quick_features_distinguish_default_from_all_off() {
        let mut p = Prefs::default();
        assert_eq!(
            p.quick_features(),
            vec!["new", "timeline", "search"]
        );
        p.quick_features_configured = true;
        p.quick_features.clear();
        assert!(p.quick_features().is_empty());
    }

    #[test]
    fn group_order_drops_invalid_and_duplicate_ids() {
        let mut p = Prefs::default();
        p.group_order = vec![3, -1, 3, 0, 7];
        assert_eq!(p.group_order(), vec![3, 7]);
    }
}
