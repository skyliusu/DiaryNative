package com.mt.pronto.ui

import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/* ================================================================== */
/* 间距 / 圆角                                                         */
/* ================================================================== */

/** 间距刻度：4dp 基准，全应用只允许使用该档位。 */
object SgSpacing {
    val xs: Dp = 4.dp
    val sm: Dp = 8.dp
    val md: Dp = 12.dp
    val lg: Dp = 16.dp
    val xl: Dp = 20.dp
    val xxl: Dp = 24.dp
    val xxxl: Dp = 32.dp

    /** 页面左右边距 */
    val screenHorizontal: Dp = 20.dp
    /** 卡片内边距 */
    val cardPadding: Dp = 16.dp
    /** 弹窗内边距 */
    val dialogPadding: Dp = 24.dp
    /** 卡片纵向间距 */
    val cardGap: Dp = 12.dp
    /** 分区间距 */
    val sectionGap: Dp = 24.dp
    /** 最小触控目标（MIUI 规范 ≥ 48dp） */
    val touchTarget: Dp = 48.dp

    /* ---- HyperOS 页面骨架排版 ---- */

    /** 顶栏垂直留白：40dp 圆钮上下各 8dp = 56dp 工具栏节奏 */
    val headerVertical: Dp = 8.dp
    /** 顶栏圆钮直径（返回 / 动作统一） */
    val headerButton: Dp = 40.dp
    /** 顶栏返回钮与标题的水平间距 */
    val headerGap: Dp = 12.dp
    /** 标题区与右侧动作区的间距 */
    val headerActionGap: Dp = 8.dp
    /** 列表首项距顶栏的留白 */
    val listTop: Dp = 8.dp
}

/**
 * 圆角刻度（MIUI 超椭圆）：控件 12–16、卡片 20、分组容器 24、弹层 32、按钮与胶囊全圆角。
 * 底形统一走 [SuperellipseShape]，与澎湃 OS 的卡片/胶囊观感一致。
 */
object SgShape {
    val small: Shape = SuperellipseShape(12.dp)
    val medium: Shape = SuperellipseShape(16.dp)
    val large: Shape = SuperellipseShape(24.dp)
    val xLarge: Shape = SuperellipseShape(28.dp)
    /** 弹层统一圆角：25px（对话框 / 菜单 / 气泡弹层 / 聊天检索范围）。 */
    val popup: Shape = SuperellipseShape(25.dp)
    val full: Shape = CircleShape
    /** 超全圆角（胶囊 / 搜索框 / 底部条），任意高度都能保持满圆。 */
    val pill: Shape = SuperellipseShape(999.dp)
    /** 底部弹层上翻盖但不是 customIcon 之前的那条 before bridging=1：28dp 顶圆角容器。 */
    val sheet: Shape = SuperellipseShape(32.dp)
}

/* ------------------------------------------------------------------ */
/* MIUI 超椭圆形状                                                     */
/* ------------------------------------------------------------------ */

/** 澎湃 OS 默认搓圆力度（0 = 圆弧，1 = 四次超椭圆）。 */
const val SQUIRCLE_SMOOTHNESS: Float = 0.72f

/** 控制点相对端点的偏移比例：0.5523 为圆弧，0.909 逼近四次超椭圆。 */
private fun squircleControlRatio(smoothness: Float): Float = 0.5523f + 0.3567f * smoothness

/**
 * 超椭圆（Superellipse / Squircle）—— MIUI 的标志性圆角。
 *
 * 系统 [RoundedCornerShape] 用的是圆弧，接近直边时曲率突变、看着「圆得发钝」；
 * 超椭圆在直边方向收敛更快、拐角更饱满（方中带圆），正是澎湃 OS 卡片、
 * 胶囊、对话框与图标容器的底形。此处用三次贝塞尔逼近，四角共用同一控制点偏移。
 *
 * @param radius 圆角半径
 * @param smoothness 0f = 圆弧；1f = 四次超椭圆（更「方」）
 */
class SuperellipseShape(
    private val radius: Dp,
    private val smoothness: Float = SQUIRCLE_SMOOTHNESS
) : Shape {
    /** 圆角半径——玻璃引擎据此映射成 Shapes 的连续曲率圆角，让 backdrop 原生 lens() 生效。 */
    val cornerRadius: Dp get() = radius

    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val r = with(density) { radius.toPx() }
            .coerceIn(0f, minOf(size.width, size.height) / 2f)
        if (r <= 0f) return Outline.Rectangle(Rect(0f, 0f, size.width, size.height))
        return Outline.Generic(superellipsePath(size.width, size.height, r, smoothness))
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is SuperellipseShape &&
            radius == other.radius && smoothness == other.smoothness)

    override fun hashCode(): Int = 31 * radius.hashCode() + smoothness.hashCode()

    override fun toString(): String = "SuperellipseShape($radius, smoothness=$smoothness)"
}

/** 顺时针构造超椭圆路径。 */
private fun superellipsePath(
    w: Float,
    h: Float,
    r: Float,
    smoothness: Float
): Path = Path().apply {
    val d = r * squircleControlRatio(smoothness.coerceIn(0f, 1f))
    moveTo(r, 0f)
    lineTo(w - r, 0f)
    cubicTo(w - r + d, 0f, w, r - d, w, r)              // 右上
    lineTo(w, h - r)
    cubicTo(w, h - r + d, w - r + d, h, w - r, h)       // 右下
    lineTo(r, h)
    cubicTo(r - d, h, 0f, h - r + d, 0f, h - r)         // 左下
    lineTo(0f, r)
    cubicTo(0f, r - d, r - d, 0f, r, 0f)                // 左上
    close()
}

/* ================================================================== */
/* 状态 / 动效                                                         */
/* ================================================================== */

/** 交互状态令牌：hover / focus / disabled / loading 的数值统一定义。 */
object SgState {
    /** hover 叠加的墨色透明度 */
    val hoverAlpha: Float = 0.04f
    /** 禁用态透明度 */
    val disabledAlpha: Float = 0.4f
    /** 键盘焦点环宽度 */
    val focusWidth: Dp = 2.dp
}

/**
 * 动效令牌。两层：
 * - **微交互层**（按压、开关、边框、颜色）：轻快跟手，时长 0.2s 档。
 * - **转场层**（弹窗 / 弹层 / 页面 / 卡片展开）：HyperOS（澎湃 OS）样式，
 *   强调减速缓动（快出慢停）+ 限时 tween（只减速、不过冲、无回弹）。
 * 全应用动画一律从这里取值。
 */
object SgMotion {
    /**
     * 微交互（开关、按压、边框、颜色）。
     *
     * 注意：微交互**不放慢**。按压反馈、开关滑动这类「手指直接驱动」的反馈一旦
     * 变慢就会显得黏手、廉价；本轮只放慢转场层（页面 / 浮层 / 弹窗 / 卡片），
     * 保持微反馈的跟手感。
     */
    val durationFast: Int = 220

    /** 按压/开关等高频微反馈：取自动画规则「按钮按压 100–160ms」，取中值 140ms。 */
    val durationPress: Int = 140

    /**
     * 常规转场（弹层展开 / 收回、页签切换、面板展开）。
     *
     * 320 → 420：转场层时长整体拉长 ~1.4 倍（用户要求「调慢一点」）。
     * 120Hz 下这不会增加每帧成本，只是帧数更多。
     */
    val durationNormal: Int = 420

    /** 大转场（全屏卡片展开、共享元素一镜到底）。450 → 600。 */
    val durationSlow: Int = 600

    /** iOS ease-in-out（对称三次贝塞尔），UIKit 默认动画曲线。保留兼容，不再作为默认微交互曲线。 */
    val easingStandard: Easing = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)

    /**
     * 强 ease-out（Emil Kowalski 动画规则首选）：起步快、收尾稳。
     * 进场与状态反馈一律用它，而不是对称的 ease-in-out——
     * 同样时长下 ease-out 体感明显比 ease-in-out 更跟手。
     */
    val easingOut: Easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

    /** 仅保留兼容旧签名；微交互已统一走 tween，不再有弹簧过冲。 */
    val springDamping: Float = 1f
    val springStiffness: Float = 400f

    /** 按钮按下缩放：动画规则建议 0.95–0.98，取 0.97，轻微而明确。 */
    val pressScale: Float = 0.97f

    /** 按压反馈：140ms 强 ease-out，收放干脆、不回弹。 */
    fun <T> pressSpring() = tween<T>(durationPress, easing = easingOut)

    /* ---------------- HyperOS 转场层 ---------------- */

    /** HyperOS 强调减速：快出慢停（cubic-bezier 0.2, 0, 0, 1）。 */
    val easingEmphasized: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** 进场曲线（HyperOS decelerate）：起步快、收尾稳，用于淡入 / 推入。 */
    val easingDecelerate: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

    /** 退场曲线（HyperOS accelerate）：先慢后快，让旧内容「让位」得利落。 */
    val easingAccelerate: Easing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    /** 转场 tween 默认时长（页签 fade-through、弹窗淡入淡出）。280 → 380。 */
    val durationEmphasized: Int = 380

    /* ---------------- 整页浮层（设置 / 对话 / 历史） ---------------- */

    /*
     * 全屏浮层的时长常量（durationPage / durationPageExit / durationPageFadeIn）
     * 已随「统一 iOS 弹簧」删除：浮层的空间量现在由 MotionSpec.cardExpandSpring() /
     * cardExitSpring()（damping 0.8 / stiffness 200）驱动，时长是物理量的结果，
     * 不再是可调参数。保留旧常量只会让人以为还能单独调。
     */

    /**
     * 全屏浮层进场起始缩放。
     *
     * 0.94 → 0.88：0.94 的位移量只有 6%，在 120Hz 上几乎看不出来，
     * 观感更接近「整页淡入」。真正让人读出「从下面一层长出来」的，
     * 是 12% 的缩放差 + 侧向位移一起给出的透视感。
     */
    val pageScaleIn: Float = 0.88f

    /* ---------------- 弹出菜单 ---------------- */

    /*
     * 菜单展开 / 收起时长（durationPopup / durationPopupExit）同样已删除：
     * 缩放缓动走 MotionSpec.cardExpandSpring() / cardExitSpring()，
     * 只有遮罩淡入淡出还留一个 tween 时长。
     */

    /** 菜单遮罩淡入淡出时长。140 → 200。 */
    val durationScrim: Int = 200

    /* ---------------- 容器变换（卡片 / 按钮 → 弹层） ---------------- */

    /*
     * 起始缩放已不再用「单一 scale 的上下限」表达：
     * 等比缩放的起点矩形永远对不上卡片（宽比 / 高比只能取一个），
     * 观感就是「另一个窗口冒出来」。现在改为 X / Y 分别取卡片相对整层的比例
     * （见 com.mt.pronto.ui.containerStartReach），起点与卡片逐像素重合。
     */

    /** 容器变换过程中的视觉圆角（随展开收拢到 0）：与所有弹层统一 25px。 */
    val containerCornerRadius: Dp = 25.dp

    /** 进场弹簧：临界阻尼，无回弹（只减速收敛，不过冲）。 */
    val transitionDamping: Float = 1f
    val transitionStiffness: Float = 420f

    /** 退场弹簧：临界阻尼，无回弹。 */
    val exitDamping: Float = 1f
    val exitStiffness: Float = 550f

    /**
     * 容器变换 / 弹层的进场规格。
     *
     * **不再用裸 spring**：临界阻尼弹簧的尾部是无限渐近的，
     * `animateTo` 会一直等到速度低于阈值才算结束，真实体验是
     * 「快速冲到 95%，然后最后 5% 磨很久」——这正是用户反馈的收尾卡顿。
     * 改成限时 tween + 强 ease-out 曲线（动画规则首选 ease-out）：
 * 起步快、收尾稳，速度单调整减，不再有强调曲线的长尾慢挪。
     */
    val containerEnterDuration: Int = 400

    /** 容器变换 / 弹层的退场规格：比进场快，回程更跟手。180 → 260。 */
    val containerExitDuration: Int = 260

    /** 弹窗进场起始缩放：遵守 0.9–0.97 的进场缩放下限，不从过小尺寸弹出。 */
    val dialogScaleFrom: Float = 0.90f

    /** 弹窗退场终了缩放。 */
    val dialogScaleTo: Float = 0.92f

    /** Tab 切换进场起始缩放。 */
    val pageScaleFrom: Float = 0.96f
}

/**
 * 系统「减少动态效果」偏好：开发者选项将动画时长缩放设为 0 时视为关闭动画。
 * Compose 动画不自动响应该设置，需要显式检查；返回 true 时所有装饰性动效应
 * 直接就位（snap），仅保留功能性指示（如加载旋转）。
 */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    val systemReduced = remember("reduced-motion") {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }
    // App 内「减少动态效果」开关（对齐大狗记 reduced_motion_enabled）：
    // 与系统级设置取并集——只要有一处要求减少，就一律 snap 就位。
    // 用 collectAsState 订阅，改完设置无需重启页面即刻生效。
    val motion by com.mt.pronto.core.motion.MotionPrefs.state.collectAsState()
    return systemReduced || motion.reducedMotion
}

/**
 * 统一 tween 规格：默认强 ease-out 缓动 + 指定时长；
 * 「减少动态效果」开启时退化为 snap（瞬时切换，无动画）。
 */
@Composable
fun <T> rememberSgTween(duration: Int = SgMotion.durationNormal): FiniteAnimationSpec<T> {
    val reduced = rememberReducedMotion()
    return remember(reduced, duration) {
        if (reduced) snap<T>() else tween(duration, easing = SgMotion.easingOut)
    }
}

/** 非装饰性微反馈（开关 / 边框 / 颜色切换）用：不跟随「减少动态效果」快速失效。 */
fun <T> sgTweenFast(): FiniteAnimationSpec<T> = tween(SgMotion.durationPress, easing = SgMotion.easingOut)

/**
 * 统一「无回弹」微交互规格：一律限时 tween（快出慢停、不过冲、不回弹）。
 * dampingRatio / stiffness 参数仅保留以兼容旧调用点，不再参与计算。
 * 「减少动态效果」开启时退化为 snap。
 */
@Composable
fun <T> rememberSgSpring(
    dampingRatio: Float = SgMotion.springDamping,
    stiffness: Float = SgMotion.springStiffness
): FiniteAnimationSpec<T> {
    val reduced = rememberReducedMotion()
    return remember(reduced, dampingRatio, stiffness) {
        if (reduced) snap<T>() else tween(SgMotion.durationPress, easing = SgMotion.easingOut)
    }
}

/**
 * HyperOS 转场 tween：强调减速（快出慢停）+ 指定时长；
 * 「减少动态效果」开启时退化为 snap。
 *
 * 注意：**转场已不再用 tween**（空间量统一走 [com.mt.pronto.ui.motion.MotionSpec]
 * 的 iOS 弹簧）。这个函数只留给「明确需要固定时长」的场景使用，
 * 目前全仓已无调用方——如果以后想加回 tween 曲线，先想清楚它是否又会让
 * 收尾像「被掐断」。
 */
@Composable
fun <T> rememberSgTransitionTween(duration: Int = SgMotion.durationEmphasized): FiniteAnimationSpec<T> {
    val reduced = rememberReducedMotion()
    return remember(reduced, duration) {
        if (reduced) snap<T>() else tween(duration, easing = SgMotion.easingEmphasized)
    }
}

/**
 * 容器变换进场规格：**iOS 弹簧**（damping 0.8 / stiffness 200，约 1.5% 过冲）。
 *
 * 为什么不是 tween（对齐大狗记 3.0.3「卡片展开动效重构 → 升级为物理动效」）：
 * - 时长固定的 tween 无论手感如何，收尾都像「被掐断」，尤其是用户手指刚离开屏幕那一刻；
 * - 弹簧的过冲与回弹给了明确的「落点确认」感，卡片长大到底时是「落稳」而不是「停住」。
 *
 * 旧注释里说的「弹簧尾巴无限渐近导致收尾卡顿」问题，靠两点解决：
 * 1. [MotionSpec] 里每个弹簧都显式传 `visibilityThreshold`，到可见精度就结束；
 * 2. 不透明度不走弹簧（见 [MotionSpec] 注释），只有空间量（scale/位移/圆角）过冲。
 *
 * 参数与 ios/DiaryMotion/Sources/DiaryMotion/MotionSpec.swift 完全一致，
 * 两端改一端必须同步另一端。
 */
fun <T> transitionEnter(): FiniteAnimationSpec<T> =
    com.mt.pronto.ui.motion.MotionSpec.cardExpandSpring()

/** 容器变换退场规格：同一组 iOS 参数（全站一致），靠进度区间表达「回程更干脆」。 */
fun <T> transitionExit(): FiniteAnimationSpec<T> =
    com.mt.pronto.ui.motion.MotionSpec.cardExitSpring()

/* ================================================================== */
/* 排印                                                                */
/* ================================================================== */

/**
 * 字阶（MIUIx）：标题更重更大（MiSans Bold 观感），正文保持易读行高。
 * 8 个角色，绑定字号 / 行高 / 字重；禁止直接写 sp。
 */
enum class SgTextRole(val fontSize: TextUnit, val lineHeight: TextUnit, val fontWeight: FontWeight) {
    Hero(30.sp, 38.sp, FontWeight.Bold),
    TitleXLarge(23.sp, 30.sp, FontWeight.Bold),
    TitleLarge(19.sp, 27.sp, FontWeight.Bold),
    TitleMedium(16.sp, 24.sp, FontWeight.SemiBold),
    BodyLarge(15.sp, 23.sp, FontWeight.Medium),
    Body(14.sp, 22.sp, FontWeight.Normal),
    BodySmall(13.sp, 19.sp, FontWeight.Normal),
    Label(12.sp, 16.sp, FontWeight.Medium)
}

/** 统一文本组件：全应用唯一文字渲染入口。 */
@Composable
fun SgText(
    text: String,
    role: SgTextRole,
    color: Color = LocalSgColors.current.onSurface,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    fontWeight: FontWeight? = null
) {
    Text(
        text = text,
        modifier = modifier,
        style = TextStyle(
            color = color,
            fontSize = role.fontSize,
            lineHeight = role.lineHeight,
            fontWeight = fontWeight ?: role.fontWeight,
            textAlign = textAlign
        ),
        maxLines = maxLines,
        overflow = overflow
    )
}

/** 富文本重载（支持行内加粗）。 */
@Composable
fun SgText(
    text: AnnotatedString,
    role: SgTextRole,
    color: Color = LocalSgColors.current.onSurface,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.Unspecified
) {
    Text(
        text = text,
        modifier = modifier,
        style = TextStyle(
            color = color,
            fontSize = role.fontSize,
            lineHeight = role.lineHeight,
            fontWeight = role.fontWeight,
            textAlign = textAlign
        )
    )
}

/** 统一图标组件：矢量图标 + 单色着色。 */
@Composable
fun SgIcon(
    imageVector: ImageVector,
    contentDescription: String?,
    tint: Color = LocalSgColors.current.onSurfaceSecondary,
    size: Dp = 24.dp,
    modifier: Modifier = Modifier
) {
    Image(
        imageVector = imageVector,
        contentDescription = contentDescription,
        modifier = modifier.size(size),
        colorFilter = ColorFilter.tint(tint)
    )
}

/* ================================================================== */
/* 统一交互修饰符（hover / focus / press / disabled / 语义角色）        */
/* ================================================================== */

/**
 * 全应用统一交互入口：
 * - 桌面端 hover 叠加 4% 墨色
 * - 键盘 focus 显示 2dp 强调色焦点环（可点击元素均可 Tab 到达）
 * - 按压弹性缩放 0.97
 * - 禁用时不可点
 * - 统一语义角色（Button / Tab / Switch …），供无障碍与键盘使用
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.sgInteractive(
    enabled: Boolean = true,
    shape: Shape = SgShape.large,
    semanticRole: Role? = Role.Button,
    showHover: Boolean = true,
    pressedScale: Float = SgMotion.pressScale,
    onLongClick: (() -> Unit)? = null,
    onPressStart: (() -> Unit)? = null,
    onClick: () -> Unit
): Modifier = composed {
    val colors = LocalSgColors.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val hovered by interaction.collectIsHoveredAsState()
    // 按下即起步：combinedClickable 的 onClick 要等 UP 才回调，DOWN 到 UP 这段
    // 空窗可以用来预热（解码首图 / 加载背景场景）。等 UP 时详情页第一帧就能跑，
    // 而不是「抬起 → 开始解码 → 几十毫秒后弹簧才起步」。
    // 只有传了 onPressStart 的调用点才挂 LaunchedEffect，其它交互不付这笔开销。
    if (onPressStart != null) {
        LaunchedEffect(pressed) {
            if (pressed && enabled) onPressStart.invoke()
        }
    }
    val focused by interaction.collectIsFocusedAsState()
    // 不在组合阶段读动画值：按压缩放只更新绘制层，避免 120Hz 下每帧重组 + 重排
    val pressScaleState = animateFloatAsState(
        targetValue = if (pressed && enabled) pressedScale else 1f,
        animationSpec = rememberSgSpring(
            dampingRatio = 1f,
            stiffness = SgMotion.springStiffness
        ),
        label = "sgPress"
    )
    this
        .focusable(enabled = enabled, interactionSource = interaction)
        .hoverable(interactionSource = interaction, enabled = enabled)
        .then(
            if (showHover && hovered && enabled) {
                Modifier.drawBehind { drawRect(color = colors.onSurface.copy(alpha = SgState.hoverAlpha)) }
            } else {
                Modifier
            }
        )
        .then(
            if (focused && enabled) {
                Modifier.border(SgState.focusWidth, colors.onSurface, shape)
            } else {
                Modifier
            }
        )
        .graphicsLayer {
            val s = pressScaleState.value
            scaleX = s
            scaleY = s
        }
        .combinedClickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            onLongClick = onLongClick,
            onClick = onClick
        )
        .then(
            if (semanticRole != null) {
                val roleValue = semanticRole
                Modifier.semantics(mergeDescendants = true) { this.role = roleValue }
            } else {
                Modifier
            }
        )
}

/** 加载态指示器：16dp 旋转弧，用于按钮内 loading。 */
@Composable
fun SgSpinner(size: Dp = 16.dp, color: Color = LocalSgColors.current.onAccent) {
    val transition = rememberInfiniteTransition(label = "spinner")
    // 角度只在 Canvas 的绘制阶段读取，旋转期间不重组
    val angle = transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = LinearEasing)
        ),
        label = "spinnerAngle"
    )
    Canvas(modifier = Modifier.size(size)) {
        drawArc(
            color = color,
            startAngle = angle.value,
            sweepAngle = 300f,
            useCenter = false,
            style = Stroke(width = 2.dp.toPx())
        )
    }
}

/** 输入框光标颜色。 */
@Composable
fun sgCursorBrush(): SolidColor = SolidColor(LocalSgColors.current.accentText)

/* ================================================================== */
/* 动态渐变                                                            */
/* ================================================================== */

/**
 * 平滑流动的动态渐变：色带沿对角线缓慢平移（模仿 CSS background-position 动画）。
 *
 * 性能约定（120Hz 关键）：
 * - 进度只在 **绘制阶段** 读取（derivedState + drawBehind），动画帧不引起 recomposition；
 * - 装饰性渐变按 [GRADIENT_FPS] 量化，避免全屏 / 大面积渐变跟着 120Hz 逐帧重绘。
 *   色带 6–12s 才走完一轮，30fps 的步进肉眼不可见。
 *
 * @param colors 渐变色（各主题已保证前景文字对比度）
 * @param durationMs 单程时长，越大越平缓
 * @param travel 色带平移幅度（相对尺寸比例）
 */
@Composable
fun Modifier.sgAnimatedGradient(
    colors: List<Color>,
    durationMs: Int = 12000,
    travel: Float = 0.35f
): Modifier {
    // 「减少动态效果」：装饰性流动渐变静止为固定角度
    val reduced = rememberReducedMotion()
    val transition = rememberInfiniteTransition(label = "sgGradient")
    val rawProgress = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMs, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "sgGradientProgress"
    )
    // 量化到 ~30fps：只有步进值变化时才让绘制失效
    val progress = remember(rawProgress) {
        derivedStateOf {
            if (reduced) 0f else (rawProgress.value * GRADIENT_FPS).toInt() / GRADIENT_FPS
        }
    }
    // 说明：本修饰符应挂在 clip(shape) 之后，由 clip 保证形状，此处直接绘制矩形。
    return this.drawBehind {
        val p = progress.value
        val w = size.width
        val h = size.height
        val s = p * travel
        val start = Offset(-w * s, h * (1f + s))
        val end = Offset(w * (1f + s), -h * s)
        drawRect(brush = Brush.linearGradient(colors = colors, start = start, end = end))
    }
}

/** 装饰性渐变的刷新上限：120Hz 下只需视觉上连续，不必逐帧重绘。 */
private const val GRADIENT_FPS: Float = 30f

/** 静态渐变（用于不需要动效的场景，如小面积装饰）。 */
fun sgGradientBrush(colors: List<Color>): Brush = Brush.linearGradient(colors)

/* ================================================================== */
/* 结构线 / 选中态                                                      */
/* ================================================================== */

/**
 * 顶部 1dp 发丝线：贴边容器（底部导航）与内容之间的结构分隔。
 * 修饰符顺序：须挂在背景 / sgAnimatedGradient 之后（后绘制才在线稿上层）。
 */
@Composable
fun Modifier.sgHairlineTop(thickness: Dp = 1.dp): Modifier {
    val color = LocalSgColors.current.hairline
    return drawBehind {
        val t = thickness.toPx()
        drawRect(color = color, size = androidx.compose.ui.geometry.Size(size.width, t))
    }
}

/** 右侧 1dp 发丝线：侧边导航与内容之间的结构分隔（LTR 下即右缘，贯通全高）。 */
@Composable
fun Modifier.sgHairlineEnd(thickness: Dp = 1.dp): Modifier {
    val color = LocalSgColors.current.hairline
    return drawBehind {
        val t = thickness.toPx()
        drawRect(
            color = color,
            topLeft = androidx.compose.ui.geometry.Offset(size.width - t, 0f),
            size = androidx.compose.ui.geometry.Size(t, size.height)
        )
    }
}

/**
 * 选中态胶囊：clip(full) → 中性深色实底（无投影，扁平）；前景配 surface。
 */
@Composable
fun Modifier.sgAccentPill(): Modifier {
    val colors = LocalSgColors.current
    return this
        .clip(SgShape.full)
        .background(colors.onSurface)
}
