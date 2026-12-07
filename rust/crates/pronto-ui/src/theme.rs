//! 设计令牌（design tokens）：与 Kotlin 侧 `ui/ShiGuangTheme.kt` + `ui/ShiGuangDesign.kt` 一一对应。
//!
//! 为什么单独一个模块：迁移期间最容易漂移的就是颜色、圆角、字阶、间距。
//! 这里只放「数值 + 基础样式」，不写布局，Rust 页面用 CSS 变量与语义类消费它们。
//!
//! 对应关系（Kotlin → 这里）：
//! - `ShiGuangPalette.light()/dark()` → [`LIGHT`] / [`DARK`]
//! - `SgShape`（SuperellipseShape, smoothness 0.72）→ [`Radius`]：CSS 只能用圆弧，
//!   按 Kotlin 视觉半径 ×0.85 取（24dp 的超椭圆看起来≈20px 圆弧），见 [`Radius::superellipse`]。
//! - `SgSpacing` → [`Space`]
//! - `SgTextRole` → `.t-*` 类（Hero 30/38 · XL 23/30 · L 19/27 · M 16/24 · BodyLarge 15/23 · Body 14/22 · Label 12/16，字距 0）
//!
//! 规格来源：`docs/rust/UI-PARITY.md`（逐页对齐表），Kotlin 源码行号见该文档。

/// 一套配色（对应 Kotlin `ShiGuangPalette`）。
pub struct Palette {
    pub bg: &'static str,
    pub bg_gradient: [&'static str; 3],
    pub card: &'static str,
    pub detail: &'static str,
    pub surface_variant: &'static str,
    pub on_surface: &'static str,
    pub on_surface_secondary: &'static str,
    pub on_surface_tertiary: &'static str,
    pub hairline: &'static str,
    pub accent: &'static str,
    pub accent_text: &'static str,
    pub accent_soft: &'static str,
    pub brand_from: &'static str,
    pub brand_to: &'static str,
    pub danger: &'static str,
    /// 危险操作的浅底（Kotlin `dangerSoft`）：用于「彻底删除」这类次要危险按钮。
    pub danger_soft: &'static str,
    /// 拟物白面（胶囊 / 页签底片）的上沿高光色。
    pub tile_hi: &'static str,
    /// 拟物白面的下沿颜色（自上而下：hi → lo，读起来是凸起）。
    pub tile_lo: &'static str,
    /// 拟物面顶部 1px 内高光。
    pub glass_edge: &'static str,
    /// 玻璃面填充（Kotlin `sgGlass`/`glassConvex` 的白色底）。
    pub glass_fill: &'static str,
    /// 玻璃面描边（白色高光边）。
    pub glass_line: &'static str,
    /// 选中态前景色（Kotlin `ShiGuangPalette.action`，默认 = onSurface）。
    pub action: &'static str,
    /// action 底色上的内容色（Kotlin `onAction` = surface）。
    pub on_action: &'static str,
}

/// 浅色（Kotlin `lightDefaultPalette()`，ShiGuangTheme.kt:236-268）。
pub const LIGHT: Palette = Palette {
    bg: "#EEF0F4",
    bg_gradient: ["#F1F3F6", "#EBEDF2", "#F1F3F6"],
    card: "#FFFFFF",   // cardSurface
    detail: "#FFFFFF", // detailSurface（详情/编辑页的纸面）
    surface_variant: "#E3E6EC",
    on_surface: "#2B2D33",
    on_surface_secondary: "#6A6E78",
    on_surface_tertiary: "#9AA0AB",
    hairline: "#D8DCE3",
    accent: "#FF6900",
    accent_text: "#C24E00",
    accent_soft: "#FBE8D8",
    brand_from: "#FF8A1F",
    brand_to: "#F54F00",
    danger: "#E5342A",
    danger_soft: "#FBE3E1",
    tile_hi: "#FFFFFF",
    on_action: "#FFFFFF",
    tile_lo: "#EFF1F5",
    glass_edge: "rgba(255,255,255,.92)",
    glass_fill: "rgba(255,255,255,.54)",
    glass_line: "rgba(255,255,255,.70)",
    action: "#2B2D33",
};

/// 深色（Kotlin `darkDefaultPalette()`，ShiGuangTheme.kt:207-236）。
pub const DARK: Palette = Palette {
    bg: "#0E0E10",
    bg_gradient: ["#111114", "#16161A", "#0E0E11"],
    card: "#1B1B1E",
    detail: "#131315",
    surface_variant: "#252528",
    on_surface: "#F3F3F5",
    on_surface_secondary: "#9C9CA3",
    on_surface_tertiary: "#6E6E76",
    hairline: "#2C2C31",
    accent: "#FF8A33",
    accent_text: "#FF9E52",
    accent_soft: "#3A2517",
    brand_from: "#FFA04D",
    brand_to: "#FF6A18",
    danger: "#FF6B66",
    danger_soft: "#3A1B1A",
    tile_hi: "#2E2E33",
    on_action: "#1B1B1E",
    tile_lo: "#212125",
    glass_edge: "rgba(255,255,255,.14)",
    glass_fill: "rgba(255,255,255,.08)",
    glass_line: "rgba(255,255,255,.16)",
    action: "#F3F3F5",
};

/// 圆角（对应 `SgShape`：small 12 / medium 16 / large 24 / xLarge 28 / popup 25 / sheet 32，全部超椭圆）。
///
/// CSS 没有超椭圆，这里用「×0.85 的圆弧」近似：24dp 超椭圆的圆角观感约等于 20px 的
/// `border-radius`（拐角收得更急）。真要逐像素一致得用 `paint worklet` 或 SVG 路径，
/// 见 PLAN §14 的取舍说明。
pub struct Radius;
impl Radius {
    /// Kotlin 24dp 超椭圆 → CSS 圆弧。
    pub const LG: &'static str = "20px";
    /// Kotlin 16dp → CSS。
    pub const MD: &'static str = "14px";
    /// Kotlin 12dp → CSS。
    pub const SM: &'static str = "10px";
    /// 普通 `RoundedCornerShape(22dp)`（详情正文卡）。
    pub const CARD_22: &'static str = "22px";
    /// 详情/编辑器整页容器变换圆角 25dp。
    pub const PAGE: &'static str = "25px";
    /// 普通 `RoundedCornerShape(24dp)`（画廊/图片）。
    pub const IMAGE_24: &'static str = "24px";
    /// 菜单 `SgGlassShape.popup` = 30dp。
    pub const POPUP_30: &'static str = "30px";
    /// 纯圆。
    pub const CIRCLE: &'static str = "50%";
    /// 胶囊。
    pub const PILL: &'static str = "999px";

    /// Kotlin 超椭圆半径（dp）→ CSS 近似值。
    pub fn superellipse(dp: u32) -> String {
        let scaled = (dp as f32 * 0.85).round() as u32;
        format!("{scaled}px")
    }
}

/// 间距（对应 `SgSpacing`，单位 dp = CSS px）。
pub struct Space;
impl Space {
    pub const XS: &'static str = "4px";
    pub const SM: &'static str = "8px";
    pub const MD: &'static str = "12px";
    pub const LG: &'static str = "16px";
    pub const XL: &'static str = "20px";
    pub const XXL: &'static str = "24px";
    pub const XXXL: &'static str = "32px";
    /// 屏幕左右留白（`screenHorizontal`）。
    pub const SCREEN_H: &'static str = "20px";
    /// 卡片内边距（`cardPadding`）。
    pub const CARD_PADDING: &'static str = "16px";
    /// 卡片间距（`cardGap`）。
    pub const CARD_GAP: &'static str = "12px";
    /// 顶栏上下留白（`headerVertical`）。
    pub const HEADER_V: &'static str = "8px";
    /// 顶栏圆形按钮直径（`headerButton`）。
    pub const HEADER_BUTTON: &'static str = "40px";
}

fn vars(p: &Palette) -> String {
    format!(
        "--sg-bg:{bg};--sg-bg-0:{g0};--sg-bg-1:{g1};--sg-bg-2:{g2};\
--sg-card:{card};--sg-detail:{detail};--sg-surface-variant:{sv};\
--sg-on:{on};--sg-on-2:{on2};--sg-on-3:{on3};--sg-hairline:{hairline};\
--sg-accent:{accent};--sg-accent-text:{accent_text};--sg-accent-soft:{accent_soft};\
--sg-brand-from:{brand_from};--sg-brand-to:{brand_to};--sg-danger:{danger};--sg-danger-soft:{danger_soft};--sg-tile-hi:{tile_hi};--sg-tile-lo:{tile_lo};--sg-glass-edge:{glass_edge};--sg-glass-fill:{glass_fill};--sg-glass-line:{glass_line};--sg-action:{action};--sg-on-action:{on_action};",
        bg = p.bg,
        g0 = p.bg_gradient[0],
        g1 = p.bg_gradient[1],
        g2 = p.bg_gradient[2],
        card = p.card,
        detail = p.detail,
        sv = p.surface_variant,
        on = p.on_surface,
        on2 = p.on_surface_secondary,
        on3 = p.on_surface_tertiary,
        hairline = p.hairline,
        accent = p.accent,
        accent_text = p.accent_text,
        accent_soft = p.accent_soft,
        brand_from = p.brand_from,
        brand_to = p.brand_to,
        danger = p.danger,
        danger_soft = p.danger_soft,
        tile_hi = p.tile_hi,
        tile_lo = p.tile_lo,
        glass_edge = p.glass_edge,
        glass_fill = p.glass_fill,
        glass_line = p.glass_line,
        action = p.action,
        on_action = p.on_action,
    )
}

/// 浅色令牌变量（`lib::global_css` 里「强制浅色」用）。
pub fn light_vars() -> String {
    vars(&LIGHT)
}

/// 深色令牌变量（「强制深色」用）。
pub fn dark_vars() -> String {
    vars(&DARK)
}

pub fn global_css() -> String {
    let mut css = String::new();
    css.push_str(":root{");
    css.push_str(&vars(&LIGHT));
    for (name, value) in [
        ("--sg-r-sm", Radius::SM),
        ("--sg-r-md", Radius::MD),
        ("--sg-r-lg", Radius::LG),
        ("--sg-r-card", Radius::CARD_22),
        ("--sg-r-page", Radius::PAGE),
        ("--sg-r-img", Radius::IMAGE_24),
        ("--sg-r-popup", Radius::POPUP_30),
        ("--sg-screen-h", Space::SCREEN_H),
        ("--sg-card-pad", Space::CARD_PADDING),
        ("--sg-card-gap", Space::CARD_GAP),
        ("--sg-header-v", Space::HEADER_V),
        ("--sg-header-btn", Space::HEADER_BUTTON),
    ] {
        css.push_str(name);
        css.push(':');
        css.push_str(value);
        css.push(';');
    }
    css.push_str("}\n@media (prefers-color-scheme: dark){:root{");
    css.push_str(&vars(&DARK));
    css.push_str("}}\n");
    css.push_str(BASE_CSS);
    css
}

/// 全局样式。分节顺序 = 页面自外向内：外壳 → 顶栏 → 列表/卡片 → 底栏 → 详情 → 编辑 → 选项 → 其余页面。
///
/// 数值全部来自 Kotlin 源码（见 `docs/rust/UI-PARITY.md` 的逐行出处），不要在这里「顺手调好看一点」。
const BASE_CSS: &str = r##"
  *, *::before, *::after { box-sizing: border-box; -webkit-tap-highlight-color: transparent; }
  html, body { margin: 0; padding: 0; min-height: 100%; }
  body {
    background: var(--sg-bg);
    color: var(--sg-on);
    font-family: -apple-system, "HarmonyOS Sans SC", "MiSans", "Noto Sans SC", "PingFang SC", system-ui, sans-serif;
    -webkit-font-smoothing: antialiased;
    overscroll-behavior-y: none;
  }
  button { font-family: inherit; color: inherit; }
  /* 页面外壳：首页/列表页用彩色底（Kotlin colors.bg + bgGradient） */
  .app {
    position: relative;
    min-height: 100vh;
    /* 内容超宽时在页面级裁切（clip 不建立滚动容器，不影响 sticky 顶栏），
       避免任何一页把整页撑成可横向拖动。 */
    overflow-x: clip;
    background:
      radial-gradient(120% 60% at 12% -8%, color-mix(in srgb, var(--sg-brand-from) 10%, transparent), transparent 70%),
      linear-gradient(168deg, var(--sg-bg-0), var(--sg-bg-1) 46%, var(--sg-bg-2));
  }
  /* 详情/编辑页的「纸面」：纯 detailSurface，不挂背景图也不做玻璃（Kotlin 设计如此） */
  .paper { min-height: 100vh; background: var(--sg-detail); }

  /* ---------- 排印：对应 SgTextRole（页面不许自己写 px 字号） ---------- */
  .t-hero { font-size: 30px; line-height: 38px; font-weight: 700; }
  .t-xl { font-size: 23px; line-height: 30px; font-weight: 700; }
  .t-lg { font-size: 19px; line-height: 27px; font-weight: 700; }
  .t-md { font-size: 16px; line-height: 24px; font-weight: 600; }
  .t-body-lg { font-size: 15px; line-height: 23px; font-weight: 500; }
  .t-body { font-size: 14px; line-height: 22px; font-weight: 400; }
  .t-sm { font-size: 13px; line-height: 19px; font-weight: 400; }
  .t-label { font-size: 12px; line-height: 16px; font-weight: 500; }
  .on2 { color: var(--sg-on-2); }
  .on3 { color: var(--sg-on-3); }

  /* 图标：SgIcons 的 24×24 视觉盒，尺寸由容器决定 */
  .ic { width: 20px; height: 20px; display: block; flex: 0 0 auto; }
  .ic-18 { width: 18px; height: 18px; }
  .ic-22 { width: 22px; height: 22px; }
  .ic-15 { width: 15px; height: 15px; }

  /* ---------- 顶栏：SgPageHeader + 悬浮玻璃（MemoryChrome.kt:430-446 / SgPageHeader.kt:46-103） ----------
     工具栏 56dp = 8 + 40 + 8；标题 TitleXLarge（主页）；动作钮 40dp 圆钮、间距 8dp。 */
  .topbar {
    position: sticky; top: 0; z-index: 20;
    display: flex; align-items: center;
    min-height: 56px;
    padding: calc(env(safe-area-inset-top, 0px) + 8px) 20px 8px;
  }
  .topbar::before {
    content: ""; position: absolute; inset: 0; z-index: -1;
    background: transparent;
    -webkit-backdrop-filter: blur(48px) saturate(180%);
    backdrop-filter: blur(48px) saturate(180%);
    /* 遮罩：不透明段到 45% 高度，之后 5 段 smoothstep 渐隐（SgGlass.kt:196-239 的等价近似） */
    -webkit-mask-image: linear-gradient(to bottom, #000 0%, #000 45%, rgba(0,0,0,.93) 56%, rgba(0,0,0,.74) 67%, rgba(0,0,0,.5) 78%, rgba(0,0,0,.26) 89%, transparent 100%);
    mask-image: linear-gradient(to bottom, #000 0%, #000 45%, rgba(0,0,0,.93) 56%, rgba(0,0,0,.74) 67%, rgba(0,0,0,.5) 78%, rgba(0,0,0,.26) 89%, transparent 100%);
  }
  .topbar h1 {
    margin: 0; flex: 1 1 auto; min-width: 0;
    font-size: 23px; line-height: 30px; font-weight: 700; letter-spacing: 0;
    color: var(--sg-on); white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
  }
  .topbar .heading { display: flex; flex-direction: column; gap: 2px; flex: 1 1 auto; min-width: 0; }
  .topbar .heading .sub { font-size: 12px; line-height: 16px; font-weight: 500; color: var(--sg-on-3); }
  .topbar .actions { display: flex; align-items: center; gap: 8px; margin-left: 8px; flex: 0 0 auto; }
  /* 顶栏圆钮：glassConvex（白面 + 上沿内高光 + 极轻投影），无描边 */
  .round-btn {
    width: 40px; height: 40px; padding: 0;
    display: grid; place-items: center;
    border: 0; border-radius: 50%;
    color: var(--sg-on);
    background: var(--sg-glass-fill);
    box-shadow: inset 0 1px 0 var(--sg-glass-edge), 0 2px 6px rgba(16,16,20,.10);
    -webkit-backdrop-filter: blur(8px);
    backdrop-filter: blur(8px);
  }
  .round-btn:active { transform: scale(.97); }
  .round-btn .ic { width: 20px; height: 20px; }
  /* 纸面上的顶栏：无玻璃、无分隔线（详情/编辑页用） */
  .topbar.plain { position: sticky; }
  .topbar.plain::before { display: none; }
  .topbar.plain .round-btn {
    background: var(--sg-surface-variant);
    box-shadow: none;
    -webkit-backdrop-filter: none;
    backdrop-filter: none;
  }

  /* ---------- 内容区：左右 20dp；列表底留 120dp 让开悬浮底栏 ---------- */
  .content { padding: 0 20px 120px; max-width: 100%; min-width: 0; }
  .content-flat { padding: 0; }

  /* ---------- 分类筛选 chip 行（MemoryChrome.kt:459-490） ----------
     行内边距 H20/V4、间距 10、每颗等宽；高 = 文字 22 + 上下 10×2 = 42dp；
     未选中凸起、选中凹陷（sgSkeuWhite(pressed)），文字 Body 14/22。 */
  .sync-warn {
  display: flex;
  gap: 8px;
  align-items: flex-start;
  margin: 4px 20px 10px;
  padding: 10px 14px;
  border-radius: 14px;
  background: color-mix(in srgb, var(--sg-danger) 12%, var(--sg-card));
  color: var(--sg-on);
  font-size: 13px;
  line-height: 19px;
}
.sync-warn .ic { width: 18px; height: 18px; flex: 0 0 18px; margin-top: 1px; color: var(--sg-danger); }
.sync-warn span { flex: 1; }

.filters { display: flex; gap: 10px; padding: 4px 20px 4px; }
  .chip {
    flex: 1 1 0; min-width: 0; height: 42px; padding: 0;
    display: grid; place-items: center;
    border: 0; border-radius: 999px;
    font-size: 14px; line-height: 22px; font-weight: 400;
    color: var(--sg-on-2); text-align: center;
    background: var(--sg-glass-fill);
    border: 1px solid var(--sg-glass-line);
    -webkit-backdrop-filter: blur(10px) saturate(150%);
    backdrop-filter: blur(10px) saturate(150%);
    box-shadow: inset 0 1px 0 var(--sg-glass-line), 0 1px 3px rgba(16,16,20,.06);
  }
  .chip[data-selected="true"] {
    color: var(--sg-on);
    background: linear-gradient(180deg, var(--sg-tile-hi), var(--sg-tile-lo));
    border-color: color-mix(in srgb, var(--sg-on) 24%, transparent);
    box-shadow: inset 0 1px 3px rgba(16,16,20,.18);
  }

  /* ---------- 记忆列表（MemoryHomeScreen.kt:478-530 / 994-1168） ----------
     卡片：cardSurface 实色 + 1dp hairline、圆角 24 超椭圆（CSS 20px）、内边距 16（compact 12）、
     卡片间距 12；无阴影、无渐变。 */
  .list { display: flex; flex-direction: column; gap: 12px; padding: 8px 20px 120px; }
  .card {
    position: relative; cursor: pointer;
    padding: 16px;
    border-radius: 20px;
    background: var(--sg-card);
    border: 1px solid var(--sg-hairline);
    display: block;
    width: 100%; text-align: left; font: inherit;
  }
  .card:active { transform: scale(.995); }
  .card-head {
    display: flex; align-items: center; gap: 6px;
    font-size: 12px; line-height: 16px; font-weight: 500;
    color: var(--sg-on-2);
  }
  .cat-dot { width: 8px; height: 8px; border-radius: 50%; flex: 0 0 auto; }
  .cat-label { font-weight: 500; }
  .rt-pill {
    padding: 1px 6px; border-radius: 999px;
    background: var(--sg-surface-variant); color: var(--sg-on-2);
    font-size: 12px; line-height: 16px; font-weight: 500;
  }
  .card-head .arch { color: var(--sg-on-3); }
  .card-time { margin-left: auto; color: var(--sg-on-3); font-variant-numeric: tabular-nums; white-space: nowrap; }
  .card-head .bell { color: var(--sg-on-3); }
  /* 正文：BodyLarge 15/23 Medium，6 行（compact 8 行） */
  .card p {
    margin: 8px 0 0;
    font-size: 15px; line-height: 23px; font-weight: 500; color: var(--sg-on);
    display: -webkit-box; -webkit-line-clamp: 6; -webkit-box-orient: vertical;
    overflow: hidden; white-space: pre-wrap; word-break: break-word;
  }
  .card-imgs { display: flex; gap: 8px; margin-top: 10px; }
  .card-imgs img {
    flex: 1 1 0; min-width: 0; width: 0; aspect-ratio: 1.4;
    object-fit: cover; border-radius: 10px;
    background: var(--sg-surface-variant);
  }
  /* 瀑布流窄卡（compact）：内边距 12、首图通栏 1.1、圆角 12、右上 +N 角标 */
  .card.cover { padding: 12px; }
  .card.cover .card-head { gap: 4px; }
  .card.cover .cat-dot { width: 5px; height: 5px; }
  .card.cover p { -webkit-line-clamp: 8; }
  .card.cover .card-imgs { display: block; position: relative; margin-top: 8px; }
  .card.cover .card-imgs img { width: 100%; aspect-ratio: 1.1; border-radius: 12px; }
  .card-more {
    position: absolute; right: 12px; bottom: 12px;
    padding: 2px 6px; border-radius: 999px;
    background: rgba(0,0,0,.55); color: #fff;
    font-size: 12px; line-height: 16px; font-weight: 500;
  }
  /* 选择态：正文下 8dp + 20dp 圆圈 + 「已选择」 */
  .card-select { display: flex; align-items: center; gap: 6px; margin-top: 8px; color: var(--sg-on-2); }
  .check-circle {
    width: 20px; height: 20px; border-radius: 50%;
    border: 1px solid var(--sg-hairline); display: grid; place-items: center;
    color: var(--sg-detail);
  }
  .check-circle[data-on="true"] { background: var(--sg-on); border-color: var(--sg-on); }
  /* 瀑布流：2 列（stagger 近似），间距 12 */
  .list.waterfall { display: block; column-count: 2; column-gap: 12px; }
  .list.waterfall .card { break-inside: avoid; margin-bottom: 12px; }

  /* ---------- 搜索框（ShiGuangComponents.kt:310-396：56dp 高、圆角 16、凹陷玻璃 + hairline） ---------- */
  .search-wrap { padding: 8px 20px; }
  .search-field {
    display: flex; align-items: center; gap: 8px;
    height: 56px; padding: 0 16px; border-radius: 14px;
    background: linear-gradient(180deg, var(--sg-tile-lo), var(--sg-tile-hi));
    box-shadow: inset 0 1px 2px rgba(16,16,20,.10);
    border: 1px solid var(--sg-hairline);
  }
  .search-field:focus-within { border-color: var(--sg-action); }
  .search-field input {
    flex: 1; min-width: 0; height: 100%; border: 0; outline: none; background: transparent;
    font-size: 15px; line-height: 23px; font-weight: 500; color: var(--sg-on);
  }
  .search-field input::placeholder { color: var(--sg-on-2); }
  .search-field .ic { color: var(--sg-on-2); }

  /* ---------- 悬浮底栏（MemoryChrome.kt:144-240） ----------
     外边距 16/8；壳高 70（内容 60 + 内边距 5×2）；圆角 24；玻璃 blur 16 saturate 170%；
     左「问拾光」+ 中页签 + 右「新建」；tab = 30 底座 + 18 图标 + 4 + Label 12/16。 */
  /* 对话框里的危险行（删除分组等） */
  .dialog-danger-row {
    display: flex; align-items: center; gap: 10px; width: 100%;
    border: 0; background: transparent; cursor: pointer; font-family: inherit;
    padding: 12px 2px; margin-top: 4px;
    color: var(--sg-danger); font-size: 15px; line-height: 23px; font-weight: 500;
  }

  /* ---- 分组（GroupReminderScreens 分组页）---- */
  .group-card { background: var(--sg-card); border-radius: 20px; padding: 16px; cursor: pointer; border: 0; margin: 0; }
  .group-row { display: flex; align-items: center; gap: 12px; }
  .group-icon {
    width: 40px; height: 40px; border-radius: 999px; flex: 0 0 auto;
    display: flex; align-items: center; justify-content: center;
    background: var(--sg-surface-variant); color: var(--sg-on);
  }
  .group-main { flex: 1; min-width: 0; }
  .group-name { margin: 0; font-size: 15px; line-height: 23px; font-weight: 500; color: var(--sg-on); }
  .group-count { margin: 2px 0 0; color: var(--sg-on-2); }
  .group-edit {
    width: 36px; height: 36px; border-radius: 999px; border: 0; background: transparent;
    color: var(--sg-on-3); cursor: pointer; flex: 0 0 auto;
    display: flex; align-items: center; justify-content: center;
  }
  .group-chev { color: var(--sg-on-3); flex: 0 0 auto; display: flex; }
  .group-sort {
    width: 34px; height: 34px; border-radius: 999px; border: 0;
    background: var(--sg-surface-variant); color: var(--sg-on);
    font-size: 18px; line-height: 1; cursor: pointer; flex: 0 0 auto;
  }
  .group-sort:disabled { opacity: .35; }

  /* P3：底栏实时预览与快捷功能磁贴 */
  .tabbar-preview {
    display: flex; align-items: center; justify-content: center; gap: 7px;
    margin-top: 10px; padding: 12px 10px; border-radius: 20px;
    background: linear-gradient(180deg, var(--sg-tile-lo), var(--sg-tile-hi));
    border: 1px solid var(--sg-hairline);
    box-shadow: inset 0 1px 2px rgba(16,16,20,.10);
  }
  .tabbar-preview .nav-tile { width: 24px; height: 24px; }
  .tabbar-preview .nav-tile .ic { width: 14px; height: 14px; }
  .tabbar-preview .preview-tab {
    display: flex; flex-direction: column; align-items: center; gap: 2px;
    min-width: 42px; padding: 4px 6px; border-radius: 999px;
    color: var(--sg-on-2); font-size: 10px; line-height: 14px;
  }
  .tabbar-preview .preview-tab .ic { width: 16px; height: 16px; }
  .menu-sep { height: 1px; margin: 6px 4px; background: var(--sg-hairline); }
  .order-item { cursor: default; }
  .order-item .order-icon { flex: 0 0 auto; width: 26px; height: 26px; display: grid; place-items: center; color: var(--sg-on-2); }
  .order-item .order-icon .ic { width: 20px; height: 20px; }
  .order-arrow {
    flex: 0 0 auto; width: 30px; height: 30px; margin-left: 6px; border-radius: 9px;
    display: grid; place-items: center; border: 1px solid var(--sg-divider);
    background: var(--sg-surface); color: var(--sg-on-2);
    font-family: inherit; font-size: 14px; line-height: 1; cursor: pointer;
  }
  .order-arrow:disabled { opacity: .35; }

  /* ---- 提醒卡片（GroupReminderScreens ReminderCard）---- */
  .reminder-card { background: var(--sg-card); border-radius: 20px; padding: 16px; cursor: pointer; }
  .reminder-head { display: flex; align-items: center; gap: 6px; }
  .reminder-head .spacer { flex: 1; }
  .reminder-head .cat-label { color: var(--sg-on-2); }
  .reminder-when { color: var(--sg-on-3); }
  .reminder-when.urgent { color: var(--sg-danger); }
  .reminder-body { margin: 8px 0 0; display: -webkit-box; -webkit-line-clamp: 4; -webkit-box-orient: vertical; overflow: hidden; }
  .reminder-acts { display: flex; gap: 8px; margin-top: 10px; }
  .reminder-act {
    border: 0; cursor: pointer; font-family: inherit;
    padding: 8px 14px; border-radius: 999px;
    background: var(--sg-surface-variant); color: var(--sg-on-2);
    font-size: 12px; line-height: 16px; font-weight: 500;
  }

  /* ---- 回收站（TrashScreen）---- */
  .trash-content { padding: 8px 20px 32px; display: flex; flex-direction: column; gap: 12px; }
  .privacy-locked { background: var(--sg-card); border-radius: 14px; padding: 16px; }
  .privacy-locked .row { display: flex; align-items: center; gap: 8px; }
  .privacy-locked .note { margin: 4px 0 0; font-size: 12px; line-height: 16px; color: var(--sg-on-2); }
  .trash-card { background: var(--sg-card); border-radius: 20px; padding: 16px; }
  .trash-head { display: flex; align-items: center; gap: 6px; }
  .trash-head .t-label { color: var(--sg-on-2); }
  .trash-head .spacer { flex: 1; }
  .trash-left { font-size: 12px; line-height: 16px; font-weight: 500; color: var(--sg-on-3); }
  .trash-left.urgent { color: var(--sg-danger); }
  .trash-body { display: flex; align-items: flex-start; gap: 10px; margin-top: 6px; }
  .trash-text { margin: 0; flex: 1; display: -webkit-box; -webkit-line-clamp: 4; -webkit-box-orient: vertical; overflow: hidden; }
  .trash-thumb { width: 64px; height: 64px; border-radius: 10px; object-fit: cover; flex: 0 0 auto; background: var(--sg-surface-variant); }
  .trash-since { margin: 8px 0 0; font-size: 12px; line-height: 16px; color: var(--sg-on-3); }
  .trash-acts { display: flex; gap: 8px; margin-top: 10px; }
  .trash-act {
    border: 0; cursor: pointer; font-family: inherit;
    padding: 7px 14px; border-radius: 999px;
    font-size: 12px; line-height: 16px; font-weight: 500;
  }
  .trash-act.restore { background: var(--sg-surface-variant); color: var(--sg-on); }
  .trash-act.purge { background: var(--sg-danger-soft); color: var(--sg-danger); }

  /* ---- 时间轴（TimelineScreen）---- */
  .tl-content { padding: 8px 20px 32px; display: flex; flex-direction: column; gap: 12px; max-width: 100%; min-width: 0; }
  .tl-section { display: flex; align-items: center; gap: 8px; padding-top: 8px; }
  .tl-bar { width: 3px; height: 14px; border-radius: 999px; background: var(--sg-on); flex: 0 0 auto; }
  .year-card { background: var(--sg-card); border-radius: 20px; padding: 16px; }
  .year-head { display: flex; align-items: center; }
  .year-head .spacer, .tl-head .spacer { flex: 1; }
  .year-stats { display: flex; flex-wrap: wrap; gap: 12px 24px; margin-top: 12px; min-width: 0; }
  .year-stat { display: flex; flex-direction: column; }
  .year-note { margin: 10px 0 0; font-size: 12px; line-height: 16px; color: var(--sg-on-2); }
  .year-note + .year-note { margin-top: 2px; }
  .otd-row {
    display: flex; gap: 10px;
    width: 100%; max-width: 100%; min-width: 0;
    overflow-x: auto; overscroll-behavior-x: contain;
    -webkit-overflow-scrolling: touch;
    padding-bottom: 2px;
  }
  .otd-card { flex: 0 0 220px; width: 220px; background: var(--sg-card); border-radius: 20px; padding: 12px; cursor: pointer; }
  .otd-date { display: block; color: var(--sg-on-3); }
  .otd-body { display: flex; gap: 8px; margin-top: 6px; align-items: flex-start; }
  .otd-text { margin: 0; flex: 1; display: -webkit-box; -webkit-line-clamp: 3; -webkit-box-orient: vertical; overflow: hidden; }
  .otd-thumb { width: 56px; height: 56px; border-radius: 8px; object-fit: cover; flex: 0 0 auto; background: var(--sg-surface-variant); }
  .tl-month { margin: 12px 0 2px; }
  .tl-row { display: flex; align-items: flex-start; gap: 8px; width: 100%; max-width: 100%; min-width: 0; }
  .tl-date { width: 44px; flex: 0 0 44px; display: flex; flex-direction: column; align-items: center; }
  .tl-date .t-label { color: var(--sg-on-3); }
  .tl-line { width: 1px; height: 26px; margin-top: 4px; background: var(--sg-hairline); }
  .tl-card { flex: 1; min-width: 0; background: var(--sg-card); border-radius: 20px; padding: 16px; cursor: pointer; }
  .tl-head { display: flex; align-items: center; min-width: 0; }
  .tl-head .t-label { color: var(--sg-on-2); }
  .tl-time { color: var(--sg-on-3) !important; }
  .tl-body { display: flex; align-items: flex-start; gap: 8px; margin-top: 5px; min-width: 0; }
  .tl-text { margin: 0; flex: 1; min-width: 0; display: -webkit-box; -webkit-line-clamp: 4; -webkit-box-orient: vertical; overflow: hidden; overflow-wrap: anywhere; word-break: break-word; }
  .tl-thumb { width: 72px; height: 72px; border-radius: 10px; object-fit: cover; flex: 0 0 auto; background: var(--sg-surface-variant); }
  /* 时间轴分批加载：底部居中的「加载更早的记忆」按钮 */
  .tl-more { display: flex; justify-content: center; padding: 14px 0 6px; }
  .tl-more .btn { min-height: 44px; padding: 0 22px; border-radius: 22px; font-size: 14px; }

  /*
   * 底栏：三个动作各自独立——「问拾光」「+」是两侧 52dp 圆形玻璃钮（同一套
   * 玻璃质感，+ 不再是实心主色），中间只剩一条贴着「记忆 / 分组 / 提醒」标签
   * 收紧的玻璃胶囊（不再铺满屏宽）。
   * 三个标签页都挂同一条 dock；页面之间左右滑动切换（`swipe` 模块），
   * 所以胶囊同时是位置指示。
   */
  .dock {
    position: fixed; left: 12px; right: 12px;
    bottom: calc(env(safe-area-inset-bottom, 0px) + 6px); z-index: 30;
    display: flex; align-items: center; justify-content: center; gap: 10px;
    pointer-events: none;
  }
  .dock > * { pointer-events: auto; }
  .tabbar {
    display: flex; align-items: center; justify-content: center; gap: 2px;
    padding: 3px 7px;
    border-radius: 22px;
    background: color-mix(in srgb, #ffffff 22%, transparent);
    border: 1px solid var(--sg-glass-line);
    -webkit-backdrop-filter: blur(24px) saturate(180%);
    backdrop-filter: blur(24px) saturate(180%);
    box-shadow: inset 0 1px 0 var(--sg-glass-line), 0 10px 28px rgba(16,16,20,.14);
  }
  .dock-btn {
    width: 52px; height: 52px; flex: 0 0 auto; padding: 0;
    display: grid; place-items: center; border-radius: 50%;
    border: 1px solid var(--sg-glass-line);
    background: color-mix(in srgb, #ffffff 26%, transparent);
    -webkit-backdrop-filter: blur(24px) saturate(180%);
    backdrop-filter: blur(24px) saturate(180%);
    box-shadow: inset 0 1px 0 var(--sg-glass-edge), 0 10px 28px rgba(16,16,20,.14);
    color: var(--sg-on); cursor: pointer;
  }
  .dock-btn .ic { width: 22px; height: 22px; }
  .dock-btn:active { transform: scale(.94); }
  /* 旧版端头小方块样式仍被设置页「底栏预览」复用（`tabbar-preview`），保留。 */
  .nav-btn { width: 32px; height: 32px; padding: 0; display: grid; place-items: center; border: 0; background: transparent; }
  .nav-tile {
    width: 24px; height: 24px; display: grid; place-items: center; border-radius: 8px;
    color: var(--sg-on);
    background: linear-gradient(180deg, var(--sg-tile-hi), var(--sg-tile-lo));
    box-shadow: inset 0 1px 0 var(--sg-glass-edge), 0 1px 2px rgba(16,16,20,.10);
  }
  .nav-tile .ic { width: 14px; height: 14px; }
  .tab {
    display: flex; flex-direction: column; align-items: center; gap: 2px;
    padding: 3px 5px; border: 0; background: transparent;
  }
  .tab .tile { width: 27px; height: 27px; display: grid; place-items: center; border-radius: 9px; color: var(--sg-on-2); }
  .tab .tile .ic { width: 16px; height: 16px; }
  .tab .lbl { font-size: 11px; line-height: 15px; font-weight: 500; color: var(--sg-on-2); }
  .tab[data-selected="true"] .tile {
    color: var(--sg-action);
    background: linear-gradient(180deg, var(--sg-tile-hi), var(--sg-tile-lo));
    box-shadow: inset 0 1px 0 var(--sg-glass-edge), 0 1px 2px rgba(16,16,20,.10);
  }
  .tab[data-selected="true"] .lbl { color: var(--sg-action); font-weight: 600; }

  /* 长按删除条：占住底栏位置，半宽玻璃托盘（Kotlin DeleteActionBar） */
  .delete-bar {
    position: fixed; left: 16px; right: 16px;
    bottom: calc(env(safe-area-inset-bottom, 0px) + 6px); z-index: 30;
    width: calc(50% - 16px); max-width: 420px; margin: 0 auto;
    display: flex; align-items: center; gap: 6px;
    min-height: 54px; padding: 6px 8px 6px 12px;
    border-radius: 22px;
    background: color-mix(in srgb, #ffffff 22%, transparent);
    border: 1px solid var(--sg-glass-line);
    -webkit-backdrop-filter: blur(24px) saturate(180%);
    backdrop-filter: blur(24px) saturate(180%);
    box-shadow: inset 0 1px 0 var(--sg-glass-line), 0 10px 28px rgba(16,16,20,.14);
    animation: delete-bar-in 420ms ease both;
  }
  @keyframes delete-bar-in {
    from { opacity: 0; }
    to { opacity: 1; }
  }
  .delete-bar-main {
    flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px;
  }
  .delete-bar-title {
    font-size: 14px; line-height: 22px; font-weight: 500; color: var(--sg-on);
    white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
  }
  .delete-bar-label {
    font-size: 12px; line-height: 16px; font-weight: 500; color: var(--sg-on-2);
    white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
  }
  .delete-bar-cancel {
    flex: 0 0 auto; border: 0; background: transparent; cursor: pointer;
    padding: 10px 12px; border-radius: 999px;
    font-size: 14px; line-height: 22px; font-weight: 500; color: var(--sg-on-2);
  }
  .delete-bar-confirm {
    flex: 0 0 auto; border: 0; cursor: pointer;
    padding: 10px 14px; border-radius: 999px;
    background: var(--sg-danger); color: #fff;
    font-size: 14px; line-height: 22px; font-weight: 600;
  }
  .delete-bar-cancel:active { background: color-mix(in srgb, var(--sg-on) 6%, transparent); }
  .delete-bar-confirm:active { filter: brightness(0.92); }

  /* ---------- 空态（MemoryChrome.kt:493-541）：72dp 圆底 36dp 图标 + TitleLarge + Body ---------- */
  .empty-state {
    display: flex; flex-direction: column; align-items: center; justify-content: center;
    text-align: center; padding: 0 32px; min-height: 60vh;
  }
  .empty-icon {
    width: 72px; height: 72px; border-radius: 50%;
    display: grid; place-items: center;
    background: color-mix(in srgb, var(--sg-on-3) 55%, transparent);
    color: #fff; margin-bottom: 16px;
  }
  .empty-icon .ic { width: 36px; height: 36px; }
  .empty-state h2 { margin: 0 0 6px; font-size: 19px; line-height: 27px; font-weight: 700; color: var(--sg-on); }
  .empty-state p { margin: 0; font-size: 14px; line-height: 22px; color: var(--sg-on-2); max-width: 280px; }

  /* ---------- 更多菜单（锚定右上：top = 状态栏 + 108、end 20；宽 200；圆角 30；行高 48） ---------- */
  .menu-scrim { position: fixed; inset: 0; z-index: 40; background: transparent; }
  .detail-menu {
    /* 上沿贴住顶栏（.topbar 高度 = safe + 8 + 40 + 8 = safe + 56），右侧与动作钮右缘对齐（20px） */
    position: fixed; top: calc(env(safe-area-inset-top, 0px) + 56px); right: 20px; z-index: 50;
    width: 200px; padding: 6px 0; border-radius: 30px;
    background: var(--sg-card);
    box-shadow: 0 16px 44px rgba(23,24,26,.20);
    transform-origin: top right;
  }
  .menu-row {
    display: flex; align-items: center; gap: 12px;
    width: 100%; min-height: 48px; padding: 11px 16px;
    border: 0; background: transparent; text-align: left; cursor: pointer;
    font-size: 15px; line-height: 23px; font-weight: 500; color: var(--sg-on);
  }
  .menu-row .ic { color: var(--sg-on-2); }
  .menu-row:active { background: color-mix(in srgb, var(--sg-surface-variant) 70%, transparent); }
  .menu-row.danger, .menu-row.danger .ic { color: var(--sg-danger); }
  .menu-sep { height: 1px; background: var(--sg-hairline); margin: 4px 16px; }
  /* 底部弹层式菜单（其它页面复用） */
  .menu-sheet {
    position: fixed; left: 16px; right: 16px;
    bottom: calc(env(safe-area-inset-bottom, 0px) + 16px); z-index: 41;
    padding: 8px; border-radius: 25px;
    background: var(--sg-card);
    box-shadow: 0 18px 60px rgba(0,0,0,.42), inset 0 1px 0 var(--sg-glass-edge);
    display: flex; flex-direction: column;
  }
  .menu-sheet .menu-row { border-radius: 16px; }

  /* ---------- 底部浮条：删除撤销 / 选择模式操作（MemoryHomeScreen.kt:536-727） ---------- */
  .float-bar {
    position: fixed; left: 20px; right: 20px;
    bottom: calc(env(safe-area-inset-bottom, 0px) + 110px); z-index: 35;
    display: flex; align-items: center; gap: 8px;
    padding: 8px 8px 8px 16px; border-radius: 999px;
    background: var(--sg-card);
    box-shadow: 0 10px 30px rgba(16,16,20,.18);
    font-size: 14px; line-height: 22px;
  }
  .float-bar .text { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .float-bar .act { border: 0; background: transparent; padding: 6px 12px; border-radius: 999px; font-size: 12px; line-height: 16px; font-weight: 500; color: var(--sg-on-2); }
  .float-bar .act.danger { background: color-mix(in srgb, var(--sg-danger) 14%, var(--sg-surface-variant)); color: var(--sg-danger); }
  .float-bar .act.solid { background: var(--sg-surface-variant); color: var(--sg-on); }

  /* ================= 详情页（MemoryDetailScreen.kt:214-634） =================
     纸面纯白、顶栏不滚、单列滚动；标题 Hero 30/38 Bold；正文卡 surfaceVariant 22dp。 */
  .detail-page { background: var(--sg-detail); min-height: 100vh; }
  .detail-topbar { position: sticky; top: 0; z-index: 20; background: var(--sg-detail); }
  .detail-body { padding: 0 20px 88px; }
  .hero {
    margin: 16px 0 0;
    font-size: 30px; line-height: 38px; font-weight: 700; letter-spacing: 0;
    color: var(--sg-on);
    display: -webkit-box; -webkit-line-clamp: 3; -webkit-box-orient: vertical; overflow: hidden;
  }
  .detail-meta {
    display: flex; align-items: center; gap: 8px; margin-top: 8px;
    font-size: 14px; line-height: 22px; font-weight: 400; color: var(--sg-on-2);
  }
  .detail-meta .stamp { font-variant-numeric: tabular-nums; }
  .detail-meta .cat-dot { width: 5px; height: 5px; margin-left: 0; }
  .detail-meta .cat-label { font-size: 12px; line-height: 16px; font-weight: 500; color: var(--sg-on-2); }
  .tags { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 12px; }
  .tag {
    padding: 4px 12px; border-radius: 999px;
    background: var(--sg-surface-variant); color: var(--sg-on-2);
    font-size: 12px; line-height: 16px; font-weight: 500;
  }
  .section-title { margin: 24px 0 12px; font-size: 16px; line-height: 24px; font-weight: 600; color: var(--sg-on); }
  .body-card {
    background: var(--sg-surface-variant); border-radius: 22px; padding: 16px;
  }
  .body-text {
    margin: 0; font-size: 15px; line-height: 23px; font-weight: 500; color: var(--sg-on);
    white-space: pre-wrap; word-break: break-word;
  }
  .info-card {
    background: var(--sg-surface-variant); border-radius: 22px; padding: 16px;
    display: flex; flex-direction: column; gap: 8px;
  }
  .info-row { display: flex; align-items: center; gap: 12px; font-size: 15px; line-height: 23px; font-weight: 500; color: var(--sg-on); }
  .info-row .ic { color: var(--sg-on-2); }
  /* 画廊：4:5 折叠轮播（MemoryImageGallery.kt）——不是网格 */
  .carousel {
    position: relative; width: 100%; aspect-ratio: 4 / 5; margin: 16px 0 20px;
    border-radius: 24px; background: var(--sg-surface-variant); overflow: hidden;
  }
  .carousel-scroll {
    width: 100%; height: 100%; display: flex; overflow-x: auto; overflow-y: hidden;
    scroll-snap-type: x mandatory; overscroll-behavior-x: contain;
    scrollbar-width: none; -webkit-overflow-scrolling: touch;
  }
  .carousel-scroll::-webkit-scrollbar { display: none; }
  .carousel-track { display: flex; height: 100%; width: 100%; }
  .slide { flex: 0 0 100%; height: 100%; scroll-snap-align: center; scroll-snap-stop: always; }
  .slide img { width: 100%; height: 100%; object-fit: cover; display: block; pointer-events: none; }
  .count-badge {
    position: absolute; right: 18px; bottom: 18px; z-index: 2;
    padding: 5px 9px; border-radius: 999px;
    background: rgba(0,0,0,.46); color: #fff;
    font-size: 12px; line-height: 16px; font-weight: 500;
  }
  .del-badge {
    position: absolute; right: 18px; top: 18px; z-index: 2;
    width: 30px; height: 30px; border-radius: 50%; border: 0;
    display: grid; place-items: center;
    background: rgba(0,0,0,.42); color: #fff;
  }
  .del-badge .ic { width: 15px; height: 15px; }
  /* 列表缩略图（回收站 / 时间轴）：整宽横幅 */
  .thumb-banner {
    width: 100%; height: 112px; object-fit: cover;
    border-radius: 14px; margin: 10px 0 4px; display: block;
    background: rgba(127,127,127,.12);
  }
  /* 大图查看器：全屏纯黑、内容 Fit、右上/左上 40dp 白圆钮（ShiGuangComponents.kt:962-1008） */
  .image-viewer { position: fixed; inset: 0; z-index: 70; background: #000; overflow: hidden; }
  .viewer-scroll {
    position: absolute; inset: 0; display: flex; overflow-x: auto; overflow-y: hidden;
    scroll-snap-type: x mandatory; overscroll-behavior-x: contain;
    scrollbar-width: none; -webkit-overflow-scrolling: touch;
  }
  .viewer-scroll::-webkit-scrollbar { display: none; }
  .viewer-track { display: flex; height: 100%; width: 100%; }
  .viewer-slide {
    flex: 0 0 100%; height: 100%; display: grid; place-items: center;
    scroll-snap-align: center; scroll-snap-stop: always;
  }
  .viewer-slide img { max-width: 100%; max-height: 100%; width: auto; height: auto; object-fit: contain; display: block; }
  .viewer-count {
    position: absolute; left: 50%; bottom: calc(env(safe-area-inset-bottom, 0px) + 20px);
    transform: translateX(-50%); z-index: 2;
    padding: 5px 10px; border-radius: 999px;
    background: rgba(0,0,0,.46); color: #fff;
    font-size: 12px; line-height: 16px; font-weight: 500;
  }
  .viewer-close, .viewer-del {
    position: absolute; top: calc(env(safe-area-inset-top, 0px) + 12px);
    width: 40px; height: 40px; border-radius: 50%; border: 0;
    display: grid; place-items: center; background: #fff; color: #111;
  }
  .viewer-close { right: 12px; }
  .viewer-del { right: 60px; color: var(--sg-danger); }
  .viewer-path { display: none; }

  /* ================= 编辑器（NewMemorySheet.kt:289-745） =================
     顶栏 16/12：44dp 关闭 + TitleMedium 标题 + 44dp 保存；内容卡 surfaceVariant 18dp + 16 内边距。 */
  .editor-page { background: var(--sg-detail); min-height: 100vh; display: flex; flex-direction: column; }
  .editor-bar {
    position: sticky; top: 0; z-index: 20;
    display: flex; align-items: center; gap: 12px;
    padding: calc(env(safe-area-inset-top, 0px) + 12px) 16px 12px;
    background: var(--sg-detail);
  }
  .editor-bar h1 {
    margin: 0; flex: 1; min-width: 0; text-align: center;
    font-size: 16px; line-height: 24px; font-weight: 600; color: var(--sg-on);
    white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
  }
  .circle-btn {
    width: 44px; height: 44px; flex: 0 0 auto; border: 0; border-radius: 50%;
    display: grid; place-items: center;
    background: var(--sg-surface-variant); color: var(--sg-on);
  }
  .circle-btn .ic { width: 20px; height: 20px; }
  .circle-btn .ic-22 { width: 22px; height: 22px; }
  .circle-btn[data-disabled="true"] { opacity: .5; color: var(--sg-on-3); }
  .editor-scroll { flex: 1; overflow-y: auto; padding: 4px 20px 24px; }
  .sheet-card {
    background: var(--sg-surface-variant);
    border-radius: 18px;
    padding: 16px;
  }
  .editor-content {
    width: 100%; min-height: 260px; max-height: 480px; resize: none;
    border: 0; outline: none; background: transparent; display: block;
    font-size: 15px; line-height: 23px; font-weight: 500; color: var(--sg-on);
    caret-color: var(--sg-accent-text);
  }
  .editor-content::placeholder { color: var(--sg-on-3); }
  .editor-foot {
    display: flex; align-items: center; gap: 4px;
    border-top: 1px solid var(--sg-hairline); margin-top: 12px; padding-top: 1px;
  }
  .editor-foot .paste {
    border: 0; background: transparent; padding: 12px 0;
    font-size: 15px; line-height: 23px; font-weight: 600; color: var(--sg-on);
  }
  .editor-foot .clear {
    margin-left: auto; border: 0; background: transparent;
    padding: 12px 8px; font-size: 14px; line-height: 22px; color: var(--sg-on-2);
  }
  .editor-foot .count { font-size: 12px; line-height: 16px; font-weight: 500; color: var(--sg-on-3); }
  .editor-label {
    display: flex; align-items: center; justify-content: space-between;
    margin: 20px 4px 6px;
    font-size: 12px; line-height: 16px; font-weight: 500; color: var(--sg-on-3);
  }
  /* 图片条：92dp 方形、圆角 20、间距 10、容器内边距 14 */
  .img-strip {
    display: flex; gap: 10px; overflow-x: auto; padding: 14px;
    scrollbar-width: none;
  }
  .img-strip::-webkit-scrollbar { display: none; }
  .thumb {
    position: relative; width: 92px; height: 92px; flex: 0 0 auto;
    border-radius: 20px; overflow: hidden;
    background: var(--sg-surface-variant);
  }
  .thumb img { width: 100%; height: 100%; object-fit: cover; display: block; }
  .thumb-del {
    position: absolute; right: 4px; top: 4px;
    width: 22px; height: 22px; border-radius: 50%; border: 0;
    display: grid; place-items: center;
    background: rgba(0,0,0,.46); color: #fff; padding: 0;
  }
  .thumb-del .ic { width: 12px; height: 12px; }
  .add-tile {
    width: 92px; height: 92px; flex: 0 0 auto;
    border: 0; border-radius: 20px;
    display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 5px;
    background: var(--sg-card);
  }
  .add-tile .plus { width: 30px; height: 30px; border-radius: 50%; display: grid; place-items: center; background: var(--sg-surface-variant); color: var(--sg-on-2); }
  .add-tile .plus .ic { width: 18px; height: 18px; }
  .add-tile span:last-child { font-size: 12px; line-height: 16px; font-weight: 500; color: var(--sg-on-2); }
  /* 「更多选项」行（52dp，内边距 16/10，尾箭头 18） */
  .more-row {
    display: flex; align-items: center; gap: 12px;
    width: 100%; min-height: 52px; padding: 10px 16px;
    border: 0; background: transparent; text-align: left;
    font-size: 15px; line-height: 23px; font-weight: 500; color: var(--sg-on);
  }
  .more-row .sub { font-size: 12px; line-height: 16px; font-weight: 500; color: var(--sg-on-2); margin-top: 2px; }
  .more-row .grow { flex: 1; min-width: 0; }
  .more-row .chev { color: var(--sg-on-2); }
  .sheet-split { height: 1px; background: var(--sg-hairline); }

  /* ================= 更多选项页（MemoryOptionsScreen.kt:84-492） ================= */
  .options-page { background: var(--sg-bg); min-height: 100vh; }
  .options-list { padding: 8px 20px 40px; }
  .group-title { margin: 20px 2px 6px; font-size: 12px; line-height: 16px; font-weight: 500; color: var(--sg-on-3); }
  .group-card {
    background: var(--sg-card); border-radius: 20px;
    padding: 4px 14px;
  }
  .opt-row {
    display: flex; align-items: center; gap: 12px;
    width: 100%; min-height: 52px; padding: 11px 2px;
    border: 0; background: transparent; text-align: left; font: inherit;
    font-size: 15px; line-height: 23px; font-weight: 500; color: var(--sg-on);
  }
  .opt-row .grow { flex: 1; min-width: 0; }
  .opt-row .value { font-size: 14px; line-height: 22px; font-weight: 400; color: var(--sg-on-2); }
  .opt-row .chev { color: var(--sg-on-3); }
  .opt-sub { font-size: 12px; line-height: 16px; font-weight: 500; color: var(--sg-on-3); margin-top: 2px; }
  .opt-divider { height: 1px; background: var(--sg-hairline); margin: 0 2px; }
  .opt-sub-row {
    display: flex; align-items: center; gap: 12px;
    width: 100%; min-height: 46px; padding: 10px 2px;
    border: 0; background: transparent; text-align: left; font: inherit;
    font-size: 15px; line-height: 23px; font-weight: 500; color: var(--sg-on);
  }
  .opt-sub-row .dot { width: 10px; height: 10px; border-radius: 50%; flex: 0 0 auto; }
  .opt-sub-row .check { margin-left: auto; color: var(--sg-on); }
  .field-label { margin: 2px 2px 6px; font-size: 12px; line-height: 16px; font-weight: 500; color: var(--sg-on-3); }
  /* 输入框 = 新拟态「凹陷」面（SgTextField / glassConcave）：内阴影 + hairline，聚焦只改描边 */
  .text-field {
    width: 100%; min-height: 56px; border-radius: 16px; padding: 16px 14px;
    background: color-mix(in srgb, var(--sg-surface-variant) 62%, var(--sg-card));
    border: 1px solid var(--sg-hairline);
    box-shadow: inset 2px 2px 6px rgba(16,16,20,.10), inset -2px -2px 6px rgba(255,255,255,.55);
    font-size: 15px; line-height: 23px; font-weight: 500; color: var(--sg-on); outline: none;
    font-family: inherit;
  }
  .text-field::placeholder { color: var(--sg-on-2); font-weight: 500; }
  .text-field:focus { border-color: var(--sg-action); }
  /* 开关 = Material3 Switch（52×32 轨道 / 24 滑块）：开=accent 轨 + 反白滑块，关=surfaceVariant 轨 + on2 滑块 */
  .switch {
    position: relative; width: 52px; height: 32px; flex: 0 0 auto;
    border-radius: 16px; border: 0; padding: 0;
    background: var(--sg-surface-variant); cursor: pointer;
    transition: background .18s ease;
  }
  .switch[data-on="true"] { background: var(--sg-accent); }
  .switch::after {
    content: ""; position: absolute; top: 4px; left: 4px;
    width: 24px; height: 24px; border-radius: 50%;
    background: var(--sg-on-2);
    transition: left .18s ease, background .18s ease;
  }
  .switch[data-on="true"]::after { left: 24px; background: #fff; }

  /* ---------- 设置中心（SettingsScaffold.kt：居中标题 + 分组灰标 + 白色大圆角卡片） ---------- */
  /* 外壳：Kotlin SettingsScaffold 用静态 colors.bg，不叠首页那层 radial + 168deg 渐变 */
  .app.settings { background: var(--sg-bg); }
  /* 宽屏：Kotlin sgContentWidth() = isWideScreen()(?600dp) 时 widthIn(max = 720.dp) */
  @media (min-width: 600px) {
    .set-list { max-width: 720px; margin-left: auto; margin-right: auto; }
  }
  .topbar.center { display: grid; grid-template-columns: 40px 1fr 40px; align-items: center; gap: 0; }
  .topbar.center h1 {
    grid-column: 2; text-align: center;
    font-size: 19px; line-height: 27px; font-weight: 700;
  }
  .topbar.center .round-btn { grid-column: 1; grid-row: 1; }
  .set-list { display: flex; flex-direction: column; padding: 8px 20px 40px; }
  .set-sub { margin: 0 0 8px 16px; font-size: 12px; line-height: 16px; font-weight: 500; color: var(--sg-on-2); }
  .set-group + .set-group { margin-top: 24px; }
  /* 子页里并排的裸卡片之间同样按 Kotlin `Spacer(24.dp)` 拉开 24 */
  .set-card + .set-card { margin-top: 24px; }
  .set-group-title { margin: 0 0 8px 16px; font-size: 12px; line-height: 16px; font-weight: 500; color: var(--sg-on-2); }
  .set-card {
    display: flex; flex-direction: column; overflow: hidden;
    background: var(--sg-card); border-radius: 24px;
  }
  .set-row {
    display: flex; align-items: center; gap: 12px;
    width: 100%; min-height: 64px; padding: 14px 16px;
    border: 0; background: transparent; cursor: pointer; text-align: left;
    font-family: inherit; color: var(--sg-on);
  }
  .set-row:active { background: color-mix(in srgb, var(--sg-on) 4%, transparent); }
  .set-row .set-check { margin-left: auto; display: grid; place-items: center; color: var(--sg-accent-text); }
  .set-row .set-check .ic { width: 20px; height: 20px; }
  .set-row.disabled { opacity: .45; }
  .set-row.disabled .switch { pointer-events: none; }
  .set-row .set-title { flex: 1 1 auto; min-width: 0; font-size: 15px; line-height: 23px; font-weight: 600; }
  .set-row .set-note { display: block; margin-top: 2px; font-size: 12px; line-height: 16px; font-weight: 500; color: var(--sg-on-2); }
  .set-row .chev { flex: 0 0 auto; display: grid; place-items: center; color: var(--sg-on-3); }
  /* SettingsLinkRow 右箭头 = ChevronRight 18dp（Kotlin size = 18.dp，默认 .ic 是 20） */
  .set-row .chev .ic { width: 18px; height: 18px; }
  /* 行内可选图标瓦片 = SettingsIconTile：36dp + Superellipse(11dp) + surfaceVariant + 18dp 图标 */
  .set-tile {
    width: 36px; height: 36px; flex: 0 0 auto;
    display: grid; place-items: center;
    border-radius: 10px; background: var(--sg-surface-variant); color: var(--sg-on);
  }
  .set-tile .ic { width: 18px; height: 18px; }
  .set-row.action { justify-content: center; }
  .set-row.action .set-title { flex: 0 0 auto; text-align: center; font-weight: 500; }
  .set-row.action.danger, .set-row.action.danger .set-title { color: var(--sg-danger); }
  .set-div { height: 1px; margin-left: 16px; background: var(--sg-hairline); }
  .set-row-main { display: flex; flex-direction: column; gap: 2px; flex: 1; min-width: 0; }
  /* 卡内说明文字 = SettingsHint（卡外 12sp tertiary） / SettingsInfoCard 内的 Body */
  .set-hint { margin: 8px 0 0; padding: 0 20px; font-size: 12px; line-height: 16px; font-weight: 500; color: var(--sg-on-3); }
  /* SettingsHint 后紧跟分组、状态卡后紧跟分组：Kotlin 用 Spacer(24) 拉开 */
  .set-hint + .set-group, .set-card + .set-group { margin-top: 24px; }
  .set-group + .set-info-card { margin-top: 10px; }
  /* 单行输入字段行（Kotlin SettingsField）：标题在上、输入框在下 */
  .set-row.set-field { flex-direction: column; align-items: stretch; gap: 6px; min-height: 0; padding: 12px 16px; cursor: default; }
  .set-row.set-field:active { background: transparent; }
  .set-row.set-field .field-label { font-size: 12px; line-height: 16px; font-weight: 500; color: var(--sg-on-2); }
  .set-row.set-field .dialog-input { margin-bottom: 0; }
  /* SettingsInfoCard：Superellipse(24dp)→20px、surfaceVariant@70%、padding 16/14、Body 14 secondary */
  .set-info-card {
    margin: 0; padding: 14px 16px; border-radius: 20px;
    background: color-mix(in srgb, var(--sg-surface-variant) 70%, transparent);
    font-size: 14px; line-height: 22px; font-weight: 400; color: var(--sg-on-2);
  }
  /* 主题色 / 底栏等卡内选择器（ThemeColorRow / cat-pill）：36dp 色块 + 15/23 600 文字 + 右 Check */
  .cat-grid { display: flex; flex-direction: column; }
  .cat-pill {
    display: flex; align-items: center; gap: 12px;
    width: 100%; min-height: 56px; padding: 16px;
    border: 0; background: transparent; cursor: pointer;
    font-family: inherit; color: var(--sg-on);
    font-size: 15px; line-height: 23px; font-weight: 600; text-align: left;
  }
  .cat-pill:active { background: color-mix(in srgb, var(--sg-on) 4%, transparent); }
  .cat-dot { width: 22px; height: 22px; flex: 0 0 auto; border-radius: 50%; }
  .cat-pill .cat-name { flex: 1 1 auto; min-width: 0; }
  .cat-pill .check { flex: 0 0 auto; display: grid; place-items: center; color: var(--sg-action); }
  .cat-pill .check .ic { width: 18px; height: 18px; }
  .bg-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 10px; padding: 12px 16px 4px; }
  .bg-tile { position: relative; display: flex; flex-direction: column; gap: 6px; padding: 0; border: 0; background: transparent; cursor: pointer; font-family: inherit; }
  .bg-thumb { width: 100%; aspect-ratio: 3 / 4; border-radius: 12px; border: 1px solid var(--sg-divider); background-size: cover; background-position: center; }
  .bg-tile[data-selected="true"] .bg-thumb { outline: 2px solid var(--sg-accent); outline-offset: 2px; border-color: transparent; }
  .bg-name { font-size: 11px; line-height: 15px; font-weight: 500; color: var(--sg-on-2); text-align: center; }
  .bg-tile[data-selected="true"] .bg-name { color: var(--sg-accent-text); font-weight: 600; }
  .bg-check { position: absolute; top: 6px; right: 6px; width: 20px; height: 20px; border-radius: 50%; display: grid; place-items: center; background: var(--sg-accent); color: var(--sg-on-accent); }
  .bg-check .ic { width: 14px; height: 14px; }
  .set-info {
    margin-top: 12px; padding: 14px 16px; border-radius: 20px;
    background: color-mix(in srgb, var(--sg-surface-variant) 70%, transparent);
    font-size: 14px; line-height: 22px; color: var(--sg-on-2);
  }
  /* 设置子页：把原来的 sheet-surface 白卡映射成设置卡片，正文按行距排版 */
  .set-card > .detail-content {
    margin: 0 16px 12px; font-size: 12px; line-height: 17px; font-weight: 500;
    color: var(--sg-on-3);
  }
  .set-card > .detail-content:first-child { margin-top: 12px; }
  .set-card > .detail-content:last-child { margin-bottom: 16px; }
  .set-card > .btn { margin: 4px 16px 14px; }
  .set-card > .text-field, .set-card > .dialog-input { width: auto; margin: 6px 16px 14px; }
  .set-card > .set-title-row { padding: 16px 16px 0; }
  .set-title-row { display: flex; align-items: baseline; gap: 8px; padding: 12px 16px 0; }
  .set-bullet { display: flex; align-items: flex-start; gap: 10px; padding: 12px 16px; }
  .set-bullet .bullet-dot { flex: 0 0 auto; width: 5px; height: 5px; margin-top: 8px; border-radius: 50%; background: var(--sg-accent); }
  .set-bullet .bullet-text { flex: 1 1 auto; min-width: 0; font-size: 13px; line-height: 20px; font-weight: 500; color: var(--sg-on-2); }
  .set-version { margin: 24px 0 0; text-align: center; font-size: 12px; line-height: 16px; color: var(--sg-on-3); }

  /* ---------- 对话框 / 按钮 / 分段控件 ---------- */
  .confirm-dialog {
    position: fixed; left: 50%; top: 50%; transform: translate(-50%, -50%); z-index: 60;
    width: min(320px, calc(100vw - 40px));
    background: var(--sg-card); border-radius: 25px; padding: 20px;
    box-shadow: 0 16px 40px rgba(23,24,26,.2);
  }
  .confirm-dialog h3 { margin: 0 0 8px; font-size: 17px; line-height: 24px; }
  .confirm-dialog p { margin: 0 0 16px; color: var(--sg-on-2); font-size: 14px; line-height: 22px; }
  .confirm-actions { display: flex; gap: 10px; justify-content: flex-end; }
  /* 对话框/表单输入 = SgTextField：凹陷面 + 16 圆角 + 56 高 */
  .dialog-input {
    width: 100%; min-height: 56px; border-radius: 16px; margin-bottom: 16px;
    border: 1px solid var(--sg-hairline);
    background: color-mix(in srgb, var(--sg-surface-variant) 62%, var(--sg-card));
    box-shadow: inset 2px 2px 6px rgba(16,16,20,.10), inset -2px -2px 6px rgba(255,255,255,.55);
    padding: 16px 14px; font-family: inherit;
    font-size: 15px; line-height: 23px; font-weight: 500; color: var(--sg-on); outline: none;
  }
  .dialog-input::placeholder { color: var(--sg-on-2); font-weight: 500; }
  .dialog-input:focus { border-color: var(--sg-action); }
  /* 按钮 = Primary/Secondary/Danger（ShiGuangComponents.kt:120-232）：min 48 高、胶囊、左右 24、BodyLarge SemiBold */
  .btn {
    display: inline-flex; align-items: center; justify-content: center; gap: 8px;
    border: 0; cursor: pointer; font-family: inherit;
    min-height: 48px; padding: 0 24px; border-radius: 999px;
    font-size: 15px; line-height: 23px; font-weight: 600;
  }
  .btn.primary { background: var(--sg-action); color: var(--sg-on-action); }
  .btn.secondary { background: transparent; color: var(--sg-on); border: 1px solid var(--sg-hairline); }
  .btn.danger { background: var(--sg-danger); color: #fff; }
  .btn.small { min-height: 32px; padding: 0 14px; font-size: 13px; line-height: 19px; }
  .btn:disabled, .btn[disabled] { opacity: .5; cursor: default; }
  /* 分段控件 = SgSegmentedControl：外壳凹陷胶囊 + 选中项凸起白面（min 38 高、圆角 full） */
  .seg {
    display: flex; gap: 4px; padding: 4px; border-radius: 999px;
    background: color-mix(in srgb, var(--sg-surface-variant) 62%, var(--sg-card));
    box-shadow: inset 2px 2px 6px rgba(16,16,20,.10), inset -2px -2px 6px rgba(255,255,255,.55);
    border: 1px solid var(--sg-hairline);
  }
  .seg-btn {
    flex: 1; min-height: 38px; border: 0; border-radius: 999px;
    background: transparent; font: inherit;
    font-size: 15px; line-height: 23px; font-weight: 500; color: var(--sg-on-2); cursor: pointer;
  }
  .seg-btn.on {
    background: linear-gradient(180deg, var(--sg-tile-hi), var(--sg-tile-lo));
    color: var(--sg-action);
    box-shadow: inset 0 1px 0 var(--sg-glass-edge), 0 2px 6px rgba(16,16,20,.10);
  }

  /* ---------- 其余页面（分组/时间线/回收站/设置/聊天）沿用既有块级样式 ---------- */
  .trash-actions { margin-left: auto; display: flex; gap: 8px; }
  .group-row { display: flex; align-items: center; gap: 12px; }
  .group-main { flex: 1; min-width: 0; }
  .group-main h2 { margin: 0 0 4px; }
  .group-main p { margin: 0; font-size: 12px; line-height: 16px; color: var(--sg-on-3); }
  .group-actions { display: flex; gap: 8px; }
  .month-block { margin-bottom: 20px; }
  .month-title { margin: 8px 0 10px; font-size: 14px; line-height: 22px; font-weight: 700; color: var(--sg-on-2); }
  .reminder-body { margin: 8px 0 0; font-size: 15px; line-height: 23px; color: var(--sg-on); white-space: pre-wrap; word-break: break-word; }
  .badge { padding: 1px 6px; border-radius: 999px; background: var(--sg-surface-variant); color: var(--sg-on-2); font-size: 12px; line-height: 16px; font-weight: 500; }
  .badge.muted { background: transparent; color: var(--sg-on-3); }
  .row { display: flex; align-items: center; gap: 8px; }
  .grow { flex: 1; min-width: 0; }
  .mt-12 { margin-top: 12px; }
  .mt-20 { margin-top: 20px; }

  /* ---------- 聊天（MemoryChatScreen） ----------
     外壳沿 `.app` 的品牌渐变（不覆盖背景），顶栏沿用 `.topbar` 的玻璃与 56dp 版式，
     输入面/胶囊/圆角与全局 token 对齐，避免这一页自成一派。 */
  .chat-app { display: flex; flex-direction: column; height: 100vh; height: 100dvh; }
  .chat-topbar { gap: 8px; }
  .chat-title { flex: 1; min-width: 0; }
  .chat-title h1 { margin: 0; font-size: 23px; line-height: 30px; font-weight: 700; }
  .chat-title p { margin: 2px 0 0; font-size: 12px; line-height: 16px; font-weight: 500; color: var(--sg-on-3); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .chat-body { flex: 1; overflow-y: auto; padding: 8px 20px; min-height: 0; scroll-behavior: smooth; }
  .chat-welcome { display: flex; flex-direction: column; justify-content: center; min-height: calc(100vh - 220px); padding: 12px 0; }
  .chat-welcome h2 { margin: 0 0 4px; font-size: 23px; line-height: 30px; font-weight: 700; color: var(--sg-on); }
  .chat-welcome > p { margin: 0 0 16px; color: var(--sg-on-3); font-size: 12px; line-height: 16px; font-weight: 500; }
  .suggestion-card { padding: 8px 0; }
  .suggestion-card .section-title { margin: 8px 0 4px; }
  .chat-divider { height: 1px; background: var(--sg-hairline); margin: 0; opacity: .7; }
  .chat-list { display: flex; flex-direction: column; gap: 16px; padding-bottom: 12px; }
  .msg-user-row { display: flex; justify-content: flex-end; }
  .msg-user-col { display: flex; flex-direction: column; align-items: flex-end; gap: 8px; max-width: 300px; }
  .msg-user {
    max-width: 300px; padding: 10px 14px; border-radius: 18px;
    background: var(--sg-card);
    border: 1px solid var(--sg-hairline);
    font-size: 15px; line-height: 23px; font-weight: 500; color: var(--sg-on);
    white-space: pre-wrap; word-break: break-word;
  }
  .chat-imgs { display: flex; flex-wrap: wrap; gap: 8px; justify-content: flex-end; }
  .chat-img {
    width: 112px; height: 112px; border-radius: 12px; object-fit: cover;
    background: var(--sg-surface-variant);
  }
  .msg-assistant { display: flex; flex-direction: column; gap: 6px; }
  .md-body { display: flex; flex-direction: column; gap: 8px; }
  .md-para { margin: 0; font-size: 15px; line-height: 25px; color: var(--sg-on); white-space: pre-wrap; }
  .md-bullet { display: flex; gap: 8px; font-size: 15px; line-height: 25px; color: var(--sg-on); }
  .md-marker { color: var(--sg-on-3); width: 18px; flex: 0 0 auto; }
  .md-code {
    margin: 0; padding: 10px 12px; border-radius: 12px;
    background: var(--sg-surface-variant); color: var(--sg-on);
    font-family: ui-monospace, "Cascadia Code", Consolas, monospace;
    font-size: 13px; line-height: 20px; white-space: pre-wrap; overflow-x: auto;
  }
  .msg-actions { display: flex; align-items: center; gap: 8px; font-size: 12px; line-height: 16px; color: var(--sg-on-2); }
  .msg-action {
    display: inline-flex; align-items: center; gap: 4px;
    padding: 4px 8px; border-radius: 8px; background: transparent;
    border: 0; color: inherit; font: inherit; font-size: 12px; line-height: 16px; cursor: pointer;
  }
  .msg-action .ic { width: 16px; height: 16px; }
  .msg-time { margin-left: auto; font-variant-numeric: tabular-nums; }
  .msg-typing { display: flex; align-items: center; gap: 8px; color: var(--sg-on-2); font-size: 13px; }
  .msg-typing .dots { letter-spacing: 2px; animation: pulse 1s ease-in-out infinite; }
  @keyframes pulse { 0%,100% { opacity: .35; } 50% { opacity: 1; } }
  /* 快捷胶囊：与筛选 chip 同源（glassFill + glassLine + 轻模糊），三级色小字 */
  .quick-row { display: flex; align-items: center; gap: 10px; overflow-x: auto; padding: 6px 20px; scrollbar-width: none; }
  .quick-row::-webkit-scrollbar { display: none; }
  .quick-chip {
    flex: 0 0 auto; display: inline-flex; align-items: center; gap: 5px;
    padding: 7px 11px; border-radius: 999px; border: 1px solid var(--sg-glass-line);
    background: var(--sg-glass-fill); color: var(--sg-on-2);
    -webkit-backdrop-filter: blur(10px) saturate(150%);
    backdrop-filter: blur(10px) saturate(150%);
    box-shadow: inset 0 1px 0 var(--sg-glass-line), 0 1px 3px rgba(16,16,20,.06);
    font: inherit; font-size: 13px; line-height: 19px; font-weight: 400; cursor: pointer; white-space: nowrap;
  }
  .quick-chip .ic { width: 15px; height: 15px; }
  .quick-chip .chev { width: 15px; height: 15px; margin-left: 2px; }
  /* 表单卡：SgFormCard = cardSurface + 24px 超椭圆 + 14/16 内边距 */
  .form-card { background: var(--sg-card); border-radius: 24px; padding: 14px 16px; }
  .form-title { color: var(--sg-on-3); font-size: 12px; line-height: 16px; font-weight: 500; }
  .form-block > .form-title { margin-bottom: 10px; }
  .form-row { display: flex; align-items: center; gap: 11px; width: 100%; padding: 11px 0; border: 0; background: transparent; font: inherit; text-align: left; cursor: pointer; color: var(--sg-on); }
  .form-row:active { opacity: .72; }
  .form-row .txt { flex: 1; min-width: 0; font-size: 15px; line-height: 23px; font-weight: 500; }
  .form-row > .ic { width: 18px; height: 18px; color: var(--sg-on-3); flex: 0 0 auto; }
  .form-row-icon { width: 30px; height: 30px; border-radius: 14px; display: grid; place-items: center; flex: 0 0 auto; background: linear-gradient(180deg, var(--sg-tile-hi), var(--sg-tile-lo)); box-shadow: 0 1px 2px rgba(0,0,0,.08); }
  .form-row-icon .ic { width: 15px; height: 15px; color: var(--sg-on); }
  .form-div { height: 1px; background: var(--sg-hairline); opacity: .5; }
  .form-sep { height: 1px; margin: 14px 0; background: var(--sg-hairline); opacity: .6; }
  .form-refresh { display: flex; align-items: center; gap: 8px; width: 100%; padding: 10px 4px; border: 0; background: transparent; color: var(--sg-on-3); font: inherit; font-size: 12px; line-height: 16px; font-weight: 500; cursor: pointer; }
  .form-refresh .ic { width: 16px; height: 16px; }
  /* 弹层里的单选行：20px 圆环 + 10px 实心点（对齐 ScopeRadioRow） */
  .scope-row { display: flex; align-items: center; gap: 12px; width: 100%; min-height: 56px; padding: 10px 4px; border: 0; background: transparent; font: inherit; text-align: left; cursor: pointer; }
  .scope-row .radio { width: 20px; height: 20px; border-radius: 999px; border: 2px solid var(--sg-on-3); display: grid; place-items: center; flex: 0 0 auto; }
  .scope-row.on .radio { border-color: var(--sg-on); }
  .scope-row .radio i { width: 10px; height: 10px; border-radius: 999px; background: var(--sg-on); display: none; }
  .scope-row.on .radio i { display: block; }
  .scope-row .col { flex: 1; min-width: 0; }
  .scope-row .t { font-size: 15px; line-height: 23px; font-weight: 500; color: var(--sg-on); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .scope-row .s { margin-top: 2px; font-size: 12px; line-height: 16px; color: var(--sg-on-2); }
  /* 输入条：与搜索框同源的凹陷面（tile 渐变 + inset 1px + hairline），21 圆角胶囊 */
  .chat-input-bar {
    display: flex; align-items: center; gap: 8px;
    margin: 8px 20px calc(env(safe-area-inset-bottom, 0px) + 8px);
    padding: 4px 6px;
    border-radius: 21px;
    background: linear-gradient(180deg, var(--sg-tile-lo), var(--sg-tile-hi));
    border: 1px solid var(--sg-hairline);
    box-shadow: inset 0 1px 2px rgba(16,16,20,.10);
  }
  .cam-btn {
    width: 36px; height: 36px; flex: 0 0 auto; border-radius: 50%; border: 0;
    background: transparent; color: var(--sg-on-2); cursor: pointer;
    display: flex; align-items: center; justify-content: center;
  }
  .cam-btn .ic { width: 21px; height: 21px; }
  .chat-input {
    flex: 1; min-height: 24px; max-height: 96px; resize: none;
    border: 0; background: transparent; padding: 12px 0;
    font: inherit; font-size: 15px; line-height: 23px; color: var(--sg-on); outline: none;
  }
  .chat-input::placeholder { color: var(--sg-on-2); }
  .send-btn {
    width: 46px; height: 46px; flex: 0 0 auto; border-radius: 50%; border: 0;
    background: var(--sg-action); color: var(--sg-on-action); cursor: pointer;
    display: flex; align-items: center; justify-content: center;
  }
  .send-btn .ic { width: 20px; height: 20px; }
  .send-btn.disabled { background: var(--sg-surface-variant); color: var(--sg-on-3); cursor: default; }
  /* 底部弹层：黑色 35% 遮罩 + 12px 外margin + 27px 圆角白卡（对齐 SgBottomSheet） */
  .sheet-scrim { position: fixed; inset: 0; z-index: 55; background: rgba(0,0,0,.35); }
  .bottom-sheet {
    position: fixed; left: 12px; right: 12px; bottom: calc(env(safe-area-inset-bottom, 0px) + 12px); z-index: 60;
    max-height: 82vh; display: flex; flex-direction: column;
    background: var(--sg-card); border-radius: 27px;
    box-shadow: 0 18px 48px rgba(0,0,0,.28);
  }
  .bottom-sheet.tall { max-height: 88vh; }
  .sheet-head { display: flex; align-items: center; gap: 10px; padding: 8px 16px 6px; }
  .sheet-head .chat-title { flex: 1; min-width: 0; }
  .sheet-head h2 { margin: 0; font-size: 23px; line-height: 30px; font-weight: 700; color: var(--sg-on); }
  .sheet-head p { margin: 3px 0 0; font-size: 12px; line-height: 16px; font-weight: 500; color: var(--sg-on-3); }
  .sheet-head .round-btn { width: 44px; height: 44px; border-radius: 999px; background: var(--sg-surface-variant); box-shadow: none; border: 0; }
  .sheet-head .round-btn .ic { width: 20px; height: 20px; }
  .sheet-head .save-btn { width: 44px; height: 44px; min-width: 44px; border-radius: 999px; padding: 0; font-size: 0; background: var(--sg-on); color: var(--sg-card); box-shadow: 0 6px 16px rgba(0,0,0,.16); }
  .sheet-head .save-btn .ic { width: 22px; height: 22px; }
  .sheet-head .save-btn.disabled { background: var(--sg-surface-variant); color: var(--sg-on-3); box-shadow: none; }
  .sheet-head .center-title { flex: 1; text-align: center; font-size: 16px; line-height: 24px; font-weight: 600; color: var(--sg-on); }
  .sheet-body { overflow-y: auto; padding: 10px 16px 24px; display: flex; flex-direction: column; gap: 12px; }
  .history-row { display: flex; align-items: center; gap: 8px; padding: 8px 8px 8px 4px; }
  .history-main { flex: 1; text-align: left; border: 0; background: transparent; font: inherit; padding: 8px 12px; cursor: pointer; min-width: 0; }
  /* ---------- 历史对话页（对齐 ConversationHistoryScreen） ---------- */
  .hist-body { flex: 1; overflow-y: auto; padding: 8px 20px 24px; min-height: 0; display: flex; flex-direction: column; }
  .hist-list { display: flex; flex-direction: column; gap: 12px; }
  .hist-card { display: flex; align-items: center; gap: 8px; width: 100%; text-align: left; padding: 16px; border: 1px solid var(--sg-hairline); border-radius: 20px; background: var(--sg-card); font: inherit; cursor: pointer; }
  .hist-card:active { opacity: .8; }
  .hist-card > .ic { width: 20px; height: 20px; color: var(--sg-on-3); flex: 0 0 auto; }
  .hist-card-main { flex: 1; min-width: 0; }
  .hist-card-title { font-size: 15px; line-height: 23px; font-weight: 500; color: var(--sg-on); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .hist-card-preview { margin-top: 4px; font-size: 13px; line-height: 19px; color: var(--sg-on-2); display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
  .hist-card-meta { margin-top: 8px; font-size: 12px; line-height: 16px; font-weight: 500; color: var(--sg-on-3); }
  .hist-bubble-row { display: flex; flex-direction: column; gap: 3px; align-items: flex-start; }
  .hist-bubble-row.user { align-items: flex-end; }
  .hist-bubble { max-width: min(320px, 84vw); border-radius: 20px; padding: 10px 14px; background: var(--sg-card); border: 1px solid var(--sg-hairline); }
  .hist-bubble.user { background: var(--sg-surface-variant); border-color: transparent; }
  .hist-text { font-size: 14px; line-height: 22px; color: var(--sg-on); white-space: pre-wrap; word-break: break-word; }
  .hist-imgs { margin-top: 4px; font-size: 12px; line-height: 16px; color: var(--sg-on-3); }
  .hist-meta { font-size: 12px; line-height: 16px; color: var(--sg-on-3); }
  .hist-foot { margin-top: 12px; padding-bottom: 8px; }
  .btn.block { width: 100%; }
  .guard-scrim { position: fixed; inset: 0; z-index: 55; background: rgba(0,0,0,.35); }
  .topbar h1.sm { font-size: 19px; line-height: 27px; }
  .chat-toast {
    position: fixed; left: 50%; bottom: 120px; transform: translateX(-50%);
    z-index: 80; padding: 10px 16px; border-radius: 999px;
    background: color-mix(in srgb, var(--sg-on) 92%, transparent);
    color: var(--sg-card); font-size: 13px; font-weight: 600;
    box-shadow: 0 8px 24px rgba(0,0,0,.2); max-width: 86vw; text-align: center;
  }
  .sheet-surface {
    background: var(--sg-card);
    border: 1px solid var(--sg-hairline);
    border-radius: 20px;
    padding: 16px;
  }
"##;
