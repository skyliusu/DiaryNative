//! P5 动效层：把 Kotlin `MotionSpec` 的 iOS 弹簧（ζ = 0.8 / stiffness = 200）搬进 WebView。
//!
//! 为什么不是「随便给个 cubic-bezier」：
//! - Compose 的 spring 在 ζ < 1 时会**过冲**（ζ=0.8 约 1.5%），cubic-bezier 的值域是
//!   [0,1] 的单调曲线，表达不了「冲过落点再回来」；CSS 的 `linear()` 可以，于是这里
//!   按阻尼振荡的解析解逐点采样，喂给 `linear()`——过冲、回弹、落地时刻都是真弹簧的。
//! - 透明度不跟弹簧：Kotlin 明确用 tween（260/200ms）先完成淡入淡出，透明度的
//!   「惯性」在观感上就是闪一下，这里照搬这条分工。
//!
//! 参数来源：`app/src/main/java/com/mt/pronto/ui/motion/MotionSpec.kt`
//! （IOS_DAMPING_RATIO = 0.8f、IOS_STIFFNESS = 200f、FADE_IN_MS = 260、FADE_OUT_MS = 200）。
//!
//! 独立成 crate 的原因：`pronto-ui` 的 test harness 在 Windows 上启动即
//! STATUS_ACCESS_VIOLATION（dioxus/wry 链接产物问题），纯数学与字符串生成放在这里
//! 才能被 `cargo test -p pronto-motion` 真正跑到。
//!
//! 逐帧成本说明：WebView 侧动效由合成器/主线程 CSS 动画驱动，没有 Kotlin 那边
//! 「每帧重建 outline」的热点；唯一要守住的是**不要给 `position: fixed` 的祖先加
//! transform**（会让底栏/弹层改用它的包含块），所以页面进场只给 `.content` /
//! `.topbar` 加位移，整页只做透明度。

/// 阻尼比（= SwiftUI `dampingFraction`，Kotlin `IOS_DAMPING_RATIO`）。
pub const DAMPING_RATIO: f64 = 0.8;
/// 刚度（Compose 把它当 k/m 用，等价 iOS mass = 1；Kotlin `IOS_STIFFNESS`）。
pub const STIFFNESS: f64 = 200.0;
/// 弹簧「落地」容差：|x - 1| 连续小于它就认为到位（Kotlin 用 0.0005，
/// WebView 侧采样点有限，取 0.5% 与视觉不可辨，且能把时长压在 ~0.51s；
/// 真机实测 `--sg-spring-ms` = 512ms）。
const REST_TOLERANCE: f64 = 0.005;
/// 淡入时长（Kotlin `FADE_IN_MS`）。
pub const FADE_IN_MS: u32 = 260;
/// 淡出时长（Kotlin `FADE_OUT_MS`）。
pub const FADE_OUT_MS: u32 = 200;
/// 删除记忆的横向收起时长（Kotlin `DeleteCollapseSpec.DURATION_MS`）。
/// 收起结束、真正删数据前再多等一帧，避免列表重排与动画尾帧抢同一帧。
pub const DELETE_COLLAPSE_MS: u32 = 240;
/// `linear()` 的采样点数（每个点一段折线，32 点在 512ms 上约 16ms 一段，肉眼不可辨）。
const SAMPLES: usize = 32;

/// 阻尼振荡解析解：`x(t) = 1 - e^(-ζω₀t)(cos(ω_d t) + ζω₀/ω_d · sin(ω_d t))`。
///
/// `t` 单位秒，返回 0..≈1.015 的位移进度（`t = 0` 时恰为 0）。
pub fn spring_progress(t: f64) -> f64 {
    let z = DAMPING_RATIO;
    let w0 = STIFFNESS.sqrt();
    let wd = w0 * (1.0 - z * z).sqrt();
    let decay = (-z * w0 * t).exp();
    1.0 - decay * ((wd * t).cos() + (z * w0 / wd) * (wd * t).sin())
}

/// 过冲峰值：`1 + e^(-πζ/√(1-ζ²))`，ζ=0.8 时约 1.0152。
pub fn overshoot_peak() -> f64 {
    let z = DAMPING_RATIO;
    1.0 + (-std::f64::consts::PI * z / (1.0 - z * z).sqrt()).exp()
}

/// 弹簧落地时刻（秒）：此后 `|x - 1|` 一直小于 [`REST_TOLERANCE`]。
pub fn spring_settle_seconds() -> f64 {
    let step = 0.001;
    let mut t = 0.0;
    let mut last_out = 0.0;
    while t <= 2.0 {
        if (spring_progress(t) - 1.0).abs() > REST_TOLERANCE {
            last_out = t;
        }
        t += step;
    }
    last_out + step
}

/// 页面/弹层转场时长（毫秒），由弹簧物理量推出来，不是拍的。
pub fn spring_ms() -> u32 {
    (spring_settle_seconds() * 1000.0).ceil() as u32
}

/// 生成 CSS `linear()` 缓动串。
///
/// 末尾强制取精确 1.0（采样点落在容差内，最多 0.5% 的收尾差，不可见），
/// 否则 CSS 缓动终点不是 1 会让元素停在离落点差一点的位置。
pub fn linear_easing(samples: usize) -> String {
    let samples = samples.max(2);
    let settle = spring_settle_seconds();
    let mut out = String::from("linear(0");
    for i in 1..=samples {
        let t = settle * i as f64 / samples as f64;
        let v = if i == samples {
            1.0
        } else {
            spring_progress(t)
        };
        let pct = i as f64 * 100.0 / samples as f64;
        out.push_str(&format!(", {v:.4} {pct:.2}%"));
    }
    out.push(')');
    out
}

/// 动效样式片段：拼在 `theme::global_css()` 之后（后写覆盖前写）。
pub fn css() -> String {
    let spring_ms = spring_ms();
    let spring = linear_easing(SAMPLES);
    let fade_in = FADE_IN_MS;
    let fade_out = FADE_OUT_MS;
    let collapse_ms = DELETE_COLLAPSE_MS;
    format!(
        r#"
  /* ================= P5 动效层（Kotlin MotionSpec / HyperosMotion 的 WebView 等价物） =================
     ζ=0.8 / stiffness=200 的真弹簧：位移/缩放走 --sg-spring（允许 1.5% 过冲），
     透明度走 tween（260/200ms）——与 Kotlin「透明度不跟弹簧抖」的分工一致。 */
  :root {{
    --sg-spring: {spring};
    --sg-spring-ms: {spring_ms}ms;
    --sg-fade-in: {fade_in}ms;
    --sg-fade-out: {fade_out}ms;
    --sg-ease-out: cubic-bezier(.16, 1, .3, 1);
    --sg-ease-emph: cubic-bezier(.2, 0, 0, 1);
    --sg-ease-accel: cubic-bezier(.3, 0, .8, .15);
    --sg-press: 90ms;
  }}

  /* 页面进场：整页只做透明度（transform 会给 fixed 后代换包含块），
     位移/缩放落在顶栏与主内容上，二者都不是 fixed 祖先。 */
  .app, .paper, .editor-page, .options-page {{
    animation: sg-page-fade var(--sg-fade-in) var(--sg-ease-out) both;
  }}
  .app > .topbar, .paper > .topbar, .app > main, .paper > main,
  .editor-page > .editor-bar, .editor-page > .editor-scroll,
  .options-page > .options-list {{
    animation: sg-page-rise var(--sg-spring-ms) var(--sg-spring) both;
  }}
  @keyframes sg-page-fade {{ from {{ opacity: 0; }} to {{ opacity: 1; }} }}
  @keyframes sg-page-rise {{
    from {{ transform: translate3d(0, 14px, 0) scale(.994); }}
    to {{ transform: none; }}
  }}

  /* 弹层：遮罩走淡入，对话框/底部弹层走弹簧（与 Kotlin 底栏回弹同一曲线）。 */
  .sheet-scrim, .guard-scrim, .menu-scrim {{
    animation: sg-scrim-in var(--sg-fade-out) linear both;
  }}
  @keyframes sg-scrim-in {{ from {{ opacity: 0; }} to {{ opacity: 1; }} }}
  .confirm-dialog {{
    animation: sg-dialog-in var(--sg-spring-ms) var(--sg-spring) both;
  }}
  @keyframes sg-dialog-in {{
    from {{ opacity: .4; transform: translate(-50%, -47%) scale(.94); }}
    to {{ opacity: 1; transform: translate(-50%, -50%) scale(1); }}
  }}
  .bottom-sheet {{
    animation: sg-sheet-in var(--sg-spring-ms) var(--sg-spring) both;
  }}
  @keyframes sg-sheet-in {{
    from {{ opacity: .55; transform: translate3d(0, 34px, 0); }}
    to {{ opacity: 1; transform: none; }}
  }}
  .delete-bar {{ animation: sg-delete-in var(--sg-spring-ms) var(--sg-spring) both; }}
  @keyframes sg-delete-in {{
    from {{ opacity: 0; transform: translate3d(0, 18px, 0); }}
    to {{ opacity: 1; transform: none; }}
  }}

  /* 顶栏「更多」弹出菜单：Kotlin SgOverflowMenu 的 sgPopupEnter——
     遮罩淡入沿用上面的 sg-scrim-in，本体从右上角（锚点 (1,0)）0.90 倍弹簧放大。 */
  .detail-menu {{
    transform-origin: top right;
    animation:
      sg-popup-fade 200ms cubic-bezier(.05, .7, .1, 1) both,
      sg-popup-scale var(--sg-spring-ms) var(--sg-spring) both;
  }}
  @keyframes sg-popup-fade {{ from {{ opacity: 0; }} to {{ opacity: 1; }} }}
  @keyframes sg-popup-scale {{ from {{ transform: scale(.90); }} to {{ transform: none; }} }}
  /* 菜单退场：Kotlin sgPopupExit = fadeOut(200ms, EaseAccelerate) + scaleOut(.94, 弹簧)。
     调用方保留节点 200+16ms 后再卸载，退场期间加 .closing。 */
  .detail-menu.closing {{
    pointer-events: none;
    animation:
      sg-popup-fade-out {fade_out}ms var(--sg-ease-accel) both,
      sg-popup-scale-out var(--sg-spring-ms) var(--sg-spring) both;
  }}
  @keyframes sg-popup-fade-out {{ from {{ opacity: 1; }} to {{ opacity: 0; }} }}
  @keyframes sg-popup-scale-out {{ from {{ transform: none; }} to {{ transform: scale(.94); }} }}

  /* 删除记忆的横向收起：Kotlin deleteCollapse（锚点左下、tween EaseAccelerate，
     刻意不用弹簧——收起是一次性动作，回弹会读成「抖了一下」）。
     调用方等 240ms + 16ms 后再真正删除数据，收起期间卡片还在。 */
  .card.collapsing {{
    transform-origin: 0 100%;
    pointer-events: none;
    animation: sg-card-collapse {collapse_ms}ms var(--sg-ease-accel) both;
  }}
  @keyframes sg-card-collapse {{
    0%   {{ opacity: 1; transform: none; }}
    60%  {{ opacity: 1; transform: translateY(10.8%) scaleX(.424) scaleY(.808); }}
    80%  {{ opacity: .5; transform: translateY(14.4%) scaleX(.232) scaleY(.744); }}
    100% {{ opacity: 0; transform: translateY(18%) scaleX(.04) scaleY(.68); }}
  }}

  /* 按压反馈（Kotlin SgMotion：跟手、不用弹簧，回程给一点减速）。
     :active 里的 scale 值沿用各控件原有写法，这里只补回程过渡。 */
  .round-btn, .card, .btn, .cat-pill, .hist-card, .tab, .menu-row, .set-row, .chip {{
    transition:
      transform var(--sg-press) var(--sg-ease-out),
      background-color 140ms var(--sg-ease-out),
      opacity 140ms var(--sg-ease-out),
      filter 140ms var(--sg-ease-out);
  }}

  @media (prefers-reduced-motion: reduce) {{
    .app, .paper, .editor-page, .options-page,
    .app > .topbar, .paper > .topbar, .app > main, .paper > main,
    .editor-page > .editor-bar, .editor-page > .editor-scroll,
    .options-page > .options-list,
    .sheet-scrim, .guard-scrim, .menu-scrim,
    .confirm-dialog, .bottom-sheet, .delete-bar,
    .detail-menu, .detail-menu.closing, .card.collapsing,
    .round-btn, .card, .btn, .cat-pill, .hist-card,
    .tab, .menu-row, .set-row, .chip {{
      animation: none !important;
      transition: none !important;
    }}
  }}
"#
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn spring_starts_at_zero_and_overshoots_by_about_one_and_a_half_percent() {
        assert_eq!(spring_progress(0.0), 0.0);
        let mut peak = f64::MIN;
        let mut t = 0.0;
        while t < 1.0 {
            peak = peak.max(spring_progress(t));
            t += 0.0005;
        }
        assert!((peak - overshoot_peak()).abs() < 1e-3, "peak={peak}");
        assert!(peak > 1.010 && peak < 1.020, "过冲应约 1.5%，实际 {peak}");
    }

    #[test]
    fn spring_settles_inside_visual_window() {
        let settle = spring_settle_seconds();
        assert!(settle > 0.30 && settle < 0.70, "settle={settle}");
        // 落地后不再越出容差
        let mut t = settle + 0.05;
        while t < settle + 0.4 {
            assert!((spring_progress(t) - 1.0).abs() < REST_TOLERANCE, "t={t}");
            t += 0.005;
        }
        let ms = spring_ms();
        assert!(ms >= 350 && ms <= 700, "spring_ms={ms}");
    }

    #[test]
    fn linear_easing_is_well_formed() {
        for n in [8usize, 16, SAMPLES] {
            let s = linear_easing(n);
            assert!(s.starts_with("linear(0,"), "{s}");
            assert!(s.ends_with(", 1.0000 100.00%)"), "{s}");
            // 百分比严格递增，所有值都能解析
            let body = &s["linear(".len()..s.len() - 1];
            let mut last_pct = -1.0;
            for stop in body.split(',') {
                let stop = stop.trim();
                let mut it = stop.split_whitespace();
                let value: f64 = it.next().unwrap().parse().unwrap();
                assert!(value.is_finite(), "{stop}");
                if let Some(pct) = it.next() {
                    let pct: f64 = pct.trim_end_matches('%').parse().unwrap();
                    assert!(pct > last_pct, "{stop} 百分比未递增");
                    last_pct = pct;
                }
            }
            assert!((last_pct - 100.0).abs() < 1e-6);
        }
    }

    #[test]
    fn css_exposes_tokens_and_keyframes() {
        let css = css();
        assert!(css.contains("--sg-spring: linear(0,"), "缺少弹簧 token");
        assert!(css.contains("--sg-spring-ms:"), "缺少时长 token");
        assert!(css.contains("sg-page-rise") && css.contains("sg-sheet-in"));
        assert!(css.contains("sg-dialog-in") && css.contains("sg-delete-in"));
        assert!(css.contains("sg-popup-fade") && css.contains("sg-popup-scale"));
        assert!(
            css.contains("sg-popup-fade-out") && css.contains("sg-popup-scale-out"),
            "缺少菜单退场 keyframe"
        );
        assert!(css.contains("sg-card-collapse"), "缺少删除收起 keyframe");
        assert!(
            css.contains(".card.collapsing"),
            "缺少删除收起的选择器（锚点/指针屏蔽）"
        );
        assert!(css.contains("prefers-reduced-motion"));
        // 生成串里不能残留未转义的 format 花括号
        assert!(!css.contains("{{") && !css.contains("}}"));
    }
}
