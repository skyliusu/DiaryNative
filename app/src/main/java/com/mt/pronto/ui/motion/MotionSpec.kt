package com.mt.pronto.ui.motion

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 物理动画规格层（对齐大狗记 3.0.3「全新物理动画架构」）。
 *
 * 与 [com.mt.pronto.ui.SgMotion] 的分工：
 * - `SgMotion` 保留给**手指驱动的微交互**（按压缩放、开关填充、悬停），
 *   那些量必须跟手即时响应，套弹簧会「黏手」；
 * - `MotionSpec` 负责**所有转场空间量**——页面切换 / 卡片展开 / 背景下沉 /
 *   预测性返回 / 底栏 / 整页浮层，用真弹簧表达「惯性 + 落地」。
 *   两者不是新旧关系，是按「谁驱动」划分的两套。
 *
 * 为什么这里敢用 spring：旧代码弃用弹簧是因为 **临界阻尼的尾部无限渐近**，
 * `animateTo` 要等速度衰减到阈值才结束，观感是「冲到位后最后几像素磨很久」。
 * 这里的做法是三点：
 * 1. 空间量（位移 / 缩放）用 `dampingRatio < 1`（ζ = 0.8 时约 1.5% 过冲），
 *    过冲本身给了「落点已到」的视觉确认，尾部不会被感知；
 * 2. 显式传 `visibilityThreshold`，让弹簧在实际可见精度处即判定结束，
 *    而不是等速度趋零；
 * 3. 不透明度**不走弹簧**，用短 tween 先完成——透明度没有惯性，跟弹簧一起抖
 *    就是「闪一下」的根源。
 *
 * ## 帧预算（60fps 是底线，120Hz 是自然结果）
 *
 * 弹簧本身跑屏幕刷新率：120Hz 设备上就是 120fps，不需要也不应该锁 60。
 * 真正决定掉不掉帧的是**每帧成本**，120Hz 下只有 8.33ms/帧，所以配套
 * 改了三处逐帧热点（均在 motion 包里）：
 * 1. 圆角不再每帧 `RoundedCornerShape(...)`——那样每帧一次分配 + 一次
 *    RenderNode outline 重建，1 秒 120 次，GC 与合成都会抖；改成
 *    [CornerLadder] 预建离散档位，绘制期只做一次数组下标；
 * 2. 转场期玻璃模糊降级（见 `SgGlass` 的 `LocalSgTransitioning`）；
 * 3. 列表 / 页面内容在动画期间不重组（进度只在绘制阶段读取）。
 *
 * 注意：弹簧时长由阻尼比与刚度唯一决定，**不是**可调参数。想要更慢/更快的
 * 观感，只能改 dampingRatio 与 stiffness 这两个物理量；把 spring 换成
 * 固定时长的 tween 会把速度曲线拉平，中段读作「匀速漂移」。
 */
object MotionSpec {

    /* ---------------- 曲线 ---------------- */

    /** 标准减速（进场）：快出慢停。 */
    val EaseOutStrong: Easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

    /** 强调减速：大元素入场。 */
    val EaseEmphasized: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** 加速（退场）：先慢后快，让旧内容让位利落。 */
    val EaseAccelerate: Easing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    /** 线性：只给「跟手」的预测性返回进度用，任何缓动都会让它与手指脱节。 */
    val EaseLinear: Easing = CubicBezierEasing(0f, 0f, 1f, 1f)

    /* ---------------- 时长（tween 用） ---------------- */

    /**
     * 淡入 / 淡出：透明度必须比位移先完成。
     *
     * 时长从 180/140 放宽到 260/200：透明度本身是最容易被感知为「闪」的量，
     * 放慢比加速更容易看出层次；且 tween 没有过冲，慢下来的代价只是多几帧，
     * 不像弹簧那样还会多出尾部渐近。
     */
    const val FADE_IN_MS: Int = 260
    const val FADE_OUT_MS: Int = 200

    /** 页面级 fade 转场（系统转场对齐目标 App 的 fade_in/fade_out）。 */
    const val WINDOW_FADE_MS: Int = 320

    /* ---------------- 弹簧：空间量 ---------------- */

    /*
     * iOS 标定：全站统一 dampingRatio = 0.80、stiffness = 200。
     *
     * 这两个数就是 UIKit `UISpringTimingParameters(damping: 0.8, stiffness: 200)`
     * 与 SwiftUI `.spring(response: 0.444, dampingFraction: 0.8)` 的同一组物理量，
     * 也与 ios/DiaryMotion/Sources/DiaryMotion/MotionSpec.swift 完全一致——
     * 改一端必须同步另一端。
     *
     * - 阻尼比 0.80 → 一次约 1.5% 的过冲（ζ=0.8 时 e^(-πζ/√(1-ζ²)) ≈ 1.5%）。
     *   iOS 那种「落点明确但不硬」的手感就来自这点过冲；阻尼拉到 ≥ 1
     *   （临界 / 过阻尼）会变成「被吸住」，是旧 Android 实现的问题。
     * - 刚度 200 → 固有角频率 ω₀ = √200 ≈ 14.14 rad/s；收敛到 1% 的时间
     *   ≈ ln(100) / (ζ·ω₀) ≈ 0.29s，算上过冲后的余振视觉上约 0.45s。
     * - Compose 的 spring 没有 mass 参数，它把 stiffness 直接当 k/m 用，
     *   所以与 iOS 端 mass = 1 等价。
     *
     * 为什么多个场景共用同一组参数而不是各调一套：手感一致性优先。
     * 差异化靠三件事表达，而不是改弹簧——
     * 1. 进度区间（谁先动、谁后动，见 GEOM_SHARE / containerContentAlpha）；
     * 2. visibilityThreshold（在可见精度处结束，不留长尾）；
     * 3. 是否接受初速度（只在跟手释放时传，走 MotionSpring.kt 的顶层扩展
     *    `Animatable<Float, AnimationVector1D>.settleTo`）。
     *
     * 反例（不要这样「调手感」）：把 spring 换成 duration 很长的 tween。
     * 那样速度曲线被拉平，中段会显得「匀速漂移」，反而更像卡住。
     */

    /** iOS 弹簧阻尼比（= SwiftUI 的 dampingFraction = 0.8）。 */
    const val IOS_DAMPING_RATIO: Float = 0.8f

    /** iOS 弹簧刚度（= 200；ω₀ = √200 ≈ 14.14 rad/s）。 */
    const val IOS_STIFFNESS: Float = 200f

    /**
     * 目标帧率下限：任何转场都不允许低于 60fps（单帧预算 16.6ms）。
     *
     * 注意这不是「锁 60」——Compose 的帧率跟随屏幕，120Hz 设备上弹簧会跑 120fps，
     * 更顺而不是更慢。60 是**底线**：一旦某帧超过 16.6ms 就会被判为掉帧，
     * 所以逐帧热点（圆角查表、无分配绘制、动画期不重组）都要守住。
     */
    const val TARGET_FPS: Int = 60

    /** 单帧预算（毫秒），60fps 对应 16.67ms。 */
    const val FRAME_BUDGET_MS: Float = 1000f / TARGET_FPS

    /**
     * Float 进度弹簧的结束阈值（单位就是动画值本身，不是像素）。
     *
     * Compose 默认的 Float 阈值是 0.01：进度 0→1 的转场会在离终点 1% 处判定结束，
     * 全屏 1000~2000px 的位移上就是 10~20px 的落点残留——观感是「最后顿一下再贴齐」，
     * 这是连续性的头号杀手。收紧到 0.0005 后残留 < 1px，落地无跳变。
     * 代价只是多跑几帧接近终点的动画，正好由转场期的高刷提升覆盖。
     */
    const val FLOAT_VISIBILITY_THRESHOLD: Float = 0.0005f

    /**
     * 通用 iOS 弹簧：所有转场共用这一条曲线。
     *
     * [visibilityThreshold] 让弹簧在可见精度处结束；Float 进度场景请务必传
     * [FLOAT_VISIBILITY_THRESHOLD]（留在 null 会退回 Compose 的 0.01，落地会跳）。
     * 跟手释放时不要直接调 `animateTo(target, spec)`（那个重载不接受初速度），
     * 改用 MotionSpring.kt 的顶层扩展 `settleTo(target, velocity, spec)`。
     */
    /*
     * 说明：本文件所有弹簧都驱动 0..1 的 Float 进度（Animatable<Float>），
     * 所以默认阈值用 [FLOAT_VISIBILITY_THRESHOLD]。泛型签名是为将来扩展保留的，
     * 若真要驱动 Offset/Dp，请显式传对应类型的阈值，不要依赖这个默认值。
     */
    @Suppress("UNCHECKED_CAST")
    fun <T> iosSpring(visibilityThreshold: T? = FLOAT_VISIBILITY_THRESHOLD as T): FiniteAnimationSpec<T> = spring(
        dampingRatio = IOS_DAMPING_RATIO,
        stiffness = IOS_STIFFNESS,
        visibilityThreshold = visibilityThreshold
    )

    /**
     * 进场弹簧的初速度（progress / 秒）。
     *
     * 所有 spring 都从「速度 0」起步——前两三帧位移只有百分之几，观感是
     * 「点下去要等一下才动」，这正是「不跟手」的来源。点击本身是个脉冲输入，
     * 给进场一个非零初速度，等于承认「手指已经把这张卡片推了一下」，第一帧
     * 就有位移。1.3/s 约等于 0.45s 行程的前 12%，起步立刻可见，又不会快到
     * 让弹簧的过冲消失（过冲由 dampingRatio 决定，初速度只改变相位）。
     */
    const val ENTER_INITIAL_VELOCITY: Float = 1.3f

    /** 页面级转场弹簧：位移 / 缩放（damping 0.8 / stiffness 200）。 */
    @Suppress("UNCHECKED_CAST")
    fun <T> pageSpring(visibilityThreshold: T? = FLOAT_VISIBILITY_THRESHOLD as T): FiniteAnimationSpec<T> =
        iosSpring(visibilityThreshold)

    /** 卡片展开弹簧（一镜到底的应用内版本），与页面级同一条曲线。 */
    @Suppress("UNCHECKED_CAST")
    fun <T> cardExpandSpring(visibilityThreshold: T? = FLOAT_VISIBILITY_THRESHOLD as T): FiniteAnimationSpec<T> =
        iosSpring(visibilityThreshold)

    /**
     * 卡片收回弹簧。
     *
     * 保留独立入口是为了将来能单独调收回，但**当前值与展开完全相同**——
     * iOS 进出场用同一组 spring 参数；旧 Android 实现让回程「更硬」是对
     * 展开太软的补偿，换成 0.8/200 之后不再需要。
     */
    @Suppress("UNCHECKED_CAST")
    fun <T> cardExitSpring(visibilityThreshold: T? = FLOAT_VISIBILITY_THRESHOLD as T): FiniteAnimationSpec<T> =
        iosSpring(visibilityThreshold)

    /** 背景下沉弹簧：同样 0.8/200，层次差由 BACKDROP_SINK_* 的几何量表达。 */
    @Suppress("UNCHECKED_CAST")
    fun <T> backdropSinkSpring(visibilityThreshold: T? = FLOAT_VISIBILITY_THRESHOLD as T): FiniteAnimationSpec<T> =
        iosSpring(visibilityThreshold)

    /** 底栏回弹：同样 0.8/200，底栏「快一档」靠 BOTTOM_BAR_SCALE_WINDOW 收缩进度窗口。 */
    @Suppress("UNCHECKED_CAST")
    fun <T> bottomBarSpring(visibilityThreshold: T? = FLOAT_VISIBILITY_THRESHOLD as T): FiniteAnimationSpec<T> =
        iosSpring(visibilityThreshold)

    /* ---------------- 弹簧：不透明度（必须跟弹簧分离） ---------------- */

    fun <T> fadeIn(): FiniteAnimationSpec<T> =
        tween(FADE_IN_MS, easing = EaseOutStrong)

    fun <T> fadeOut(): FiniteAnimationSpec<T> =
        tween(FADE_OUT_MS, easing = EaseAccelerate)

    /* ---------------- 卡片展开 / 背景下沉几何 ---------------- */

    /** 详情页展开终态的圆角：0（铺满全屏）。 */
    val DetailCornerTarget: Dp = 0.dp

    /** 卡片展开过程中的圆角起点（跟随卡片自身圆角）。 */
    val CardCorner: Dp = 26.dp

    /** 全屏浮层在转场过程中的圆角（「全局转场圆角效果」）。 */
    val TransitionCorner: Dp = 28.dp

    /** 背景在下沉终态的缩放（1 → 0.92）。 */
    const val BACKDROP_SINK_SCALE: Float = 0.92f

    /** 背景在下沉终态的垂直位移占屏高比例（略微上移，露出手势条一侧的层次）。 */
    const val BACKDROP_SINK_TRANSLATE_Y: Float = -0.018f

    /** 背景在下沉终态的左 / 右位移比例：让「背后那一层」偏向展示卡片的相反侧。 */
    const val BACKDROP_SINK_TRANSLATE_X: Float = -0.02f

    /** 背景在下沉终态的圆角。 */
    val BackdropSinkCorner: Dp = 24.dp

    /** 背景在下沉终态的压暗强度（叠在黑底上的 alpha）。 */
    const val BACKDROP_SINK_DIM: Float = 0.32f

    /** 卡片展开时的上抛弧高（占卡片高度比例）：物理动效的「抛物线」分量。 */
    const val CARD_ARC_RATIO: Float = 0.10f

    /** 卡片展开起始缩放下限 / 上限。 */
    const val CARD_MIN_START_SCALE: Float = 0.62f
    const val CARD_MAX_START_SCALE: Float = 0.86f

    /* ---------------- 预测性返回 ---------------- */

    /** 返回进度 0→1 时，页面被推远的缩放终值。 */
    const val PREDICTIVE_SCALE_TO: Float = 0.93f

    /** 返回进度 0→1 时，页面在 X 轴的位移比例（占宽度）。 */
    const val PREDICTIVE_TRANSLATE_X: Float = 0.12f

    /** 返回进度 0→1 时，页面圆角扩张到的值。 */
    val PredictiveCorner: Dp = 26.dp

    /** 返回进度 0→1 时，遮罩的最终 alpha。 */
    const val PREDICTIVE_DIM_TO: Float = 0.20f

    /**
     * 松手后回到原位的弹簧（取消手势）。
     *
     * 与全站同一条 0.8/200 曲线：取消手势时手指是「往回撤」的，起点速度由
     * MotionSpring.kt 的顶层扩展 `settleTo` 接管，所以光标定一条曲线就够，
     * 不需要另调软硬。
     */
    @Suppress("UNCHECKED_CAST")
    fun <T> predictiveCancelSpring(visibilityThreshold: T? = FLOAT_VISIBILITY_THRESHOLD as T): FiniteAnimationSpec<T> =
        iosSpring(visibilityThreshold)

    /* ---------------- 底栏 ---------------- */

    /** 底栏在转场期间的最小缩放（「底栏滑动时支持模糊缩放」）。 */
    const val BOTTOM_BAR_MIN_SCALE: Float = 0.94f

    /** 底栏在转场期间的最小不透明度：不完全消失，避免「闪烁」观感。 */
    const val BOTTOM_BAR_MIN_ALPHA: Float = 0.72f

    /** 底栏缩放跟随的转场进度区间：页面动到 55% 时底栏已缩到位，避免尾段抖动。 */
    const val BOTTOM_BAR_SCALE_WINDOW: Float = 0.55f

    /** 双击回顶：滚动弹簧的落地阈值（px），越小越精确但越晚结束。 */
    const val SCROLL_TO_TOP_THRESHOLD: Float = 1f
}
