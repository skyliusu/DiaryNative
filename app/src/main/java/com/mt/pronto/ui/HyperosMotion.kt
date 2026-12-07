package com.mt.pronto.ui

import android.os.SystemClock
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mt.pronto.ui.motion.MotionSpec
import com.mt.pronto.ui.motion.rememberCornerLadder

/* ================================================================== */
/* 点击原点：弹层 / 弹窗从「手指按下的地方」长出来                        */
/* ================================================================== */

/**
 * 一次按下的落点。
 *
 * - [inWindow]：Activity 窗口坐标（Compose `boundsInWindow` 同一坐标系），
 *   用于在 Activity 窗口内绘制的普通弹层（编辑弹层、菜单等）。
 * - [onScreen]：屏幕坐标，用于另一个 Window 里的内容（如 Compose `Dialog`）。
 * - [atMillis]：`uptimeMillis`，用来判断这次点击是否足够新，避免把很久以前的
 *   点击误当成当前弹层的起点。
 */
data class SgTapPoint(
    val inWindow: Offset,
    val onScreen: Offset,
    val atMillis: Long
)

/**
 * 全窗口最近一次按下的位置。
 *
 * 记录在 MainActivity 的根容器上（[Modifier.sgRecordTapOrigin]），
 * 弹层 / 菜单在展开时读取它，就能从点击处缩放展开，而不是从屏幕角落。
 */
@Stable
class SgTapOriginState internal constructor() {

    var last: SgTapPoint? by mutableStateOf(null)
        private set

    internal fun record(point: SgTapPoint) {
        last = point
    }

    /** 最近 [maxAgeMillis] 毫秒内的按下点；过期或没有点击时返回 null。 */
    fun recent(maxAgeMillis: Long = 1200L): SgTapPoint? {
        val point = last ?: return null
        return if (SystemClock.uptimeMillis() - point.atMillis <= maxAgeMillis) point else null
    }
}

/**
 * 当前窗口的点击原点状态（由 [SgTheme] 注入）。
 * 独立预览 / 无宿主时返回 null，调用方应自行降级（居中缩放）。
 */
val LocalSgTapOrigin = staticCompositionLocalOf<SgTapOriginState?> { null }

/**
 * 在祖先容器上记录最近一次按下的位置。
 *
 * 使用 `PointerEventPass.Initial`：事件先到根容器、再到具体按钮，
 * 因此按钮的 `onClick` 翻转状态时，原点已经被记录好了。
 * 只观察、不消费，不会影响任何子组件的点击。
 */
fun Modifier.sgRecordTapOrigin(state: SgTapOriginState): Modifier = composed {
    val view = LocalView.current
    // 本节点在窗口中的位置；根容器通常就是 (0,0)，但分屏 / 桌面窗口下不必假设
    var boundsInWindow by remember { mutableStateOf(Rect.Zero) }
    this
        .onGloballyPositioned { boundsInWindow = it.boundsInWindow() }
        .pointerInput(state, view) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    // 只取「未按下 → 按下」的那一帧，避免长按 / 拖动重复记录
                    val change = event.changes.firstOrNull { it.pressed && !it.previousPressed }
                        ?: continue
                    val inWindow = change.position + boundsInWindow.topLeft
                    val viewInWindow = IntArray(2).also(view::getLocationInWindow)
                    val viewOnScreen = IntArray(2).also(view::getLocationOnScreen)
                    val windowToScreen = Offset(
                        (viewOnScreen[0] - viewInWindow[0]).toFloat(),
                        (viewOnScreen[1] - viewInWindow[1]).toFloat()
                    )
                    state.record(
                        SgTapPoint(
                            inWindow = inWindow,
                            onScreen = inWindow + windowToScreen,
                            atMillis = SystemClock.uptimeMillis()
                        )
                    )
                }
            }
        }
}

/** 以点击点为中心、边长 [size] 的矩形（弹层用它算起始缩放，视觉上等于从手指处长出）。 */
fun SgTapPoint.rectAround(size: Dp, density: Density): Rect {
    val half = with(density) { size.toPx() } / 2f
    return Rect(
        left = inWindow.x - half,
        top = inWindow.y - half,
        right = inWindow.x + half,
        bottom = inWindow.y + half
    )
}

/* ================================================================== */
/* 容器变换：卡片 / 按钮 → 全屏弹层                                      */
/* ================================================================== */

/**
 * 容器变换的起始「覆盖面」：X / Y 两个方向**分别**等于点击元素相对整层尺寸的比例。
 *
 * 这是「卡片自己长大」的关键。等比缩放（只有一个 scale）无论取宽比还是高比，
 * 起始帧的矩形都跟卡片对不上：卡片是 0.85 屏宽 × 0.15 屏高，
 * 取宽比 → 起点是一整条几乎满宽的窄带；取高比 → 起点比卡片窄得多。
 * 两种都读作「另一个窗口从某处冒出来」，而不是「我点的这张卡片撑开了」。
 *
 * 非等比缩放会把内容拉变形，所以几何形变（0 → [GEOM_SHARE]）阶段内容 alpha 为 0，
 * 等形变收完、矩形已经等于整屏，内容才淡入（见 [sgContainerTransform]）。
 */
internal data class ContainerReach(val scaleX: Float, val scaleY: Float)

/** 非等比缩放的下限：再小就成了一条线，看不出是「卡片」。 */
internal const val CONTAINER_MIN_REACH = 0.06f

/** 非等比缩放的上限：几乎贴满屏的卡片也要留一点形变余量，否则动画读不出来。 */
internal const val CONTAINER_MAX_REACH = 0.96f

internal fun containerStartReach(origin: Rect, width: Float, height: Float): ContainerReach {
    if (width <= 0f || height <= 0f || origin.width <= 0f || origin.height <= 0f) {
        return ContainerReach(0.92f, 0.92f)
    }
    return ContainerReach(
        scaleX = (origin.width / width).coerceIn(CONTAINER_MIN_REACH, CONTAINER_MAX_REACH),
        scaleY = (origin.height / height).coerceIn(CONTAINER_MIN_REACH, CONTAINER_MAX_REACH)
    )
}

/**
 * 几何形变阶段在总进度里的占比：1.0 = 几何占满整段弹簧。
 *
 * iOS 的 zoom 转场里几何推进与内容显影是**重叠**的：卡片一边长大，
 * 里面的内容一边就看得见（见 [containerContentAlpha]，0.06 就起步）。
 *
 * 为什么必须是 1.0：spring 走到 0.85 时速度还没降下来。旧值 0.85 意味着
 * 几何在 p=0.85 处被 clamp 到底 —— 位置速度从约 0.5/s 瞬间掉到 0，
 * 观感是「弹一下突然刹住」，剩下的收敛段全浪费在看不见的地方。
 * 取 1.0 后几何进度 == 弹簧进度，减速完全由弹簧自己的速度曲线表达，
 * 落点在 visibilityThreshold 处速度趋零，收尾连续无跳变。
 */
internal const val GEOM_SHARE = 1.0f

/**
 * 几何进度：**线性**映射，缓动全部交给 spring。
 *
 * 旧实现在这里套了一层 smoothstep（t²(3-2t)），它两端导数为 0——
 * 动画刚上手几乎不动、中段猛地加速，正是「发黏」感的来源。
 * spring 曲线本身就是快起步缓收尾，再叠一层缓动只会让起步更迟、收尾更急。
 */
private fun geomProgress(p: Float): Float = (p / GEOM_SHARE).coerceIn(0f, 1f)

/**
 * 让「缩放后的整层」极精确地等于被点卡片的那个锚点。
 *
 * 推导：图层以锚点 (ux, uy) 缩放 sx 后，左边缘落在 `ux*w*(1-sx)`。
 * 要让它等于卡片左边缘在图层内的坐标 `left`，且宽度正好是 `o.width`
 * （即 `sx = o.width / w`），解得
 *
 *     ux = left / (w - o.width)
 *
 * 也就是说：**锚点不是卡片中心，而是「卡片外那块剩余区域」的比例**。
 * 这样 p=0 时缩放出来的矩形与卡片逐像素重合，不需要任何 translation 补偿，
 * 也就不会出现「从屏幕某个角落飘来」的偏移感。
 */
internal fun containerAnchorFraction(
    origin: Rect,
    rootInWindow: Rect,
    width: Float,
    height: Float
): TransformOrigin {
    val spanX = width - origin.width
    val spanY = height - origin.height
    val left = origin.left - rootInWindow.left
    val top = origin.top - rootInWindow.top
    return TransformOrigin(
        if (spanX <= 1f) 0.5f else (left / spanX).coerceIn(-0.5f, 1.5f),
        if (spanY <= 1f) 0.5f else (top / spanY).coerceIn(-0.5f, 1.5f)
    )
}

/**
 * 内容显影进度：卡片刚一动（6% 进度）内容就跟着出现，61% 时完全显影。
 *
 * 旧值是 0.44 起步、0.76 满 —— 卡片撑开的整段路上内容是纯色块，
 * 撑完才「啪」地浮现一整页。那是弹窗的节奏，不是 iOS zoom 的节奏：
 * iOS 里卡片长大和内容浮现是同一件事的两面。
 */
internal fun containerContentAlpha(progress: Float): Float =
    ((progress.coerceIn(0f, 1f) - 0.06f) / 0.55f).coerceIn(0f, 1f)

/**
 * 容器之外那层「整屏真实背景」（给玻璃采样用的）的显影进度。
 * 仍略晚于内容：底色铺得太早，玻璃会先按整屏尺寸采样，
 * 卡片还小的时候就把周围糊成一片。
 */
internal fun containerBackdropAlpha(progress: Float): Float =
    ((progress.coerceIn(0f, 1f) - CONTAINER_BACKDROP_START) / 0.55f).coerceIn(0f, 1f)

/** 整屏真实背景层的显影起点：容器已经长过卡片、接近半屏之后。 */
internal const val CONTAINER_BACKDROP_START = 0.30f

/**
 * 内容层反向缩放的上限。
 *
 * 外层为了「起点与卡片逐像素重合」用了非等比缩放（卡片 ≈ 0.85 屏宽 × 0.15 屏高），
 * 内容若跟着它压，会被拉成六倍宽的扁条。所以内层把 1/s 反向缩放回去，
 * 让内容始终接近 1:1 —— 视觉上等于「裁剪窗口在变大」，而不是「整页被压扁」。
 * 上限 2.2 是渲染成本与补偿精度的折中：再大就要按 4~6 倍尺寸离屏渲染。
 */
internal const val CONTENT_COUNTER_SCALE_MAX = 2.2f

/**
 * 内容层反向缩放：逐方向取 1/s 抵消外层压缩，各自夹到 [CONTENT_COUNTER_SCALE_MAX]。
 *
 * 逐方向而不是统一取一个系数：卡片宽扁、页面竖长，统一系数会把内容整体
 * 拉成另一个方向的扁条，只剩「窗口在长大」这一点是对的。逐方向补偿后，
 * 屏幕上的内容在两个方向都尽量接近原始比例。
 * 几何收完（geom = 1）时两个系数都回到 1f。
 */
internal fun containerContentCounterScale(reach: ContainerReach, geom: Float): ContainerReach {
    val sx = reach.scaleX + (1f - reach.scaleX) * geom
    val sy = reach.scaleY + (1f - reach.scaleY) * geom
    return ContainerReach(scaleX = inverseScale(sx), scaleY = inverseScale(sy))
}

private fun inverseScale(scale: Float): Float =
    if (scale <= 0.001f) CONTENT_COUNTER_SCALE_MAX else (1f / scale).coerceAtMost(CONTENT_COUNTER_SCALE_MAX)

/**
 * 容器变换：把整层从「被点卡片的矩形」撑开到整屏，[progress] 0→1。
 *
 * - 几何走 `0 → GEOM_SHARE`（1.0，与弹簧同进度），直接驱动、不再叠缓动。
 *   起点与卡片逐像素重合（锚点推导见 [containerAnchorFraction]）。
 * - 内容显影由 [containerContentAlpha] 管（0.06 起步、0.61 满），
 *   与几何**重叠**推进 —— iOS zoom 的观感就是「边长大边看清」，
 *   而不是「先摊开一块色板、再浮现内容」。
 * - 内容层必须配 [sgContainerContent] 做反向缩放，否则非等比形变会把
 *   文字拉成扁条。
 *
 * 进度只在绘制阶段读取，动画期间不触发重组。
 */
fun Modifier.sgContainerTransform(
    progress: () -> Float,
    origin: () -> Rect?,
    rootInWindow: () -> Rect,
    cornerRadius: Dp = SgMotion.containerCornerRadius,
    restingCornerRadius: Dp = 30.dp
): Modifier = composed {
    // 圆角要从「卡片圆角」一路收到「全屏直角」，且是每帧都变的量 ——
    // 必须用预建阶梯查表，不能在绘制期构造 RoundedCornerShape（见 CornerLadder 注释）。
    //
    // graphicsLayer 的 shape 半径是**图层空间**量、会跟着 scale 一起缩，
    // 所以图层半径 = 目标屏幕半径 / 当前 scale。起点 scale 可低至 CONTAINER_MIN_REACH，
    // 阶梯上界取 cornerRadius / 该下限，保证任何时刻都查得到。
    val maxCorner = cornerRadius / CONTAINER_MIN_REACH
    val ladder = rememberCornerLadder(maxCorner, steps = 160)
    val density = androidx.compose.ui.platform.LocalDensity.current
    val maxCornerPx = with(density) { maxCorner.toPx() }
    val cardCornerPx = with(density) { cornerRadius.toPx() }
    val restingCornerPx = with(density) { restingCornerRadius.toPx() }
    this.graphicsLayer {
        val p = progress().coerceIn(0f, 1f)
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@graphicsLayer

        val o = origin()
        if (o == null) {
            // 没有点击锚点（如「编辑」按钮或深链直开）：均匀放大 + 收圆角。
            val geom = geomProgress(p)
            val start = 0.82f
            val scale = start + (1f - start) * geom
            scaleX = scale
            scaleY = scale
            transformOrigin = TransformOrigin.Center
            translationX = 0f
            translationY = 0f
            val screenCornerPx = restingCornerPx * (1f - geom)
            val layerCornerPx = screenCornerPx / scale
            shape = ladder.at(if (maxCornerPx <= 0f) 0f else layerCornerPx / maxCornerPx)
            clip = true
            return@graphicsLayer
        }

        // 几何进度：线性映射到 0 → GEOM_SHARE，缓动交给 spring 本身（见 geomProgress）。
        val geom = geomProgress(p)
        val reach = containerStartReach(o, w, h)
        val sx = reach.scaleX + (1f - reach.scaleX) * geom
        val sy = reach.scaleY + (1f - reach.scaleY) * geom
        scaleX = sx
        scaleY = sy
        // 锚点让缩放矩形在 geom=0 时与卡片逐像素重合、geom=1 时铺满整层，
        // 中间每一帧都是「边线性收缩到 0、尺寸线性长到整屏」——
        // 不需要 translation 补偿，也就不会有「从屏幕角落飘来」的偏移。
        transformOrigin = containerAnchorFraction(o, rootInWindow(), w, h)
        translationX = 0f
        translationY = 0f

        // 圆角：屏幕上看是「卡片圆角」随形变收成直角。
        // 非等比时取两个方向的平均值换算图层半径，误差在 1dp 量级，肉眼不可见。
        val avgScale = (sx + sy) * 0.5f
        val screenCornerPx = cardCornerPx * (1f - geom)
        val layerCornerPx = if (avgScale <= 0.001f) 0f else screenCornerPx / avgScale
        shape = ladder.at(if (maxCornerPx <= 0f) 0f else layerCornerPx / maxCornerPx)
        clip = true
    }
}

/**
 * 容器**内容层**的变换：与 [sgContainerTransform] 配套使用，挂在容器里那一层内容上。
 *
 * 为什么不直接把内容交给外层缩放：
 * 外层为了保证「起点与卡片逐像素重合」必须非等比缩放（卡片宽扁、页面竖长），
 * 内容跟着压就会被拉成扁条。这里做**反向缩放**——按每个方向把 1/s 补回去
 * （各自夹到 [CONTENT_COUNTER_SCALE_MAX]），再以同一个锚点缩放，
 * 于是屏幕上的内容比例接近 1:1：视觉上是「裁剪窗口在长大」，不是「整页被压扁」。
 *
 * 锚点必须与外层完全一致（同一个归一化位置 + 同样的图层尺寸），
 * 数学上 `外层 S · 内层 1/S = 单位矩阵`，内容不会漂移、不需要 translation 补偿。
 *
 * 同时把内容显影 alpha 一并写进这一层，避免多叠一个 RenderNode。
 */
fun Modifier.sgContainerContent(
    progress: () -> Float,
    origin: () -> Rect?,
    rootInWindow: () -> Rect
): Modifier = composed {
    this.graphicsLayer {
        val p = progress().coerceIn(0f, 1f)
        alpha = containerContentAlpha(p)

        val o = origin()
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@graphicsLayer

        val geom = geomProgress(p)
        if (o == null) {
            // 与容器的无锚点分支保持一致：均匀放大，内容按倒数补回。
            val start = 0.82f
            val s = start + (1f - start) * geom
            val k = inverseScale(s)
            scaleX = k
            scaleY = k
            transformOrigin = TransformOrigin.Center
            return@graphicsLayer
        }

        val reach = containerStartReach(o, w, h)
        val counter = containerContentCounterScale(reach, geom)
        scaleX = counter.scaleX
        scaleY = counter.scaleY
        transformOrigin = containerAnchorFraction(o, rootInWindow(), w, h)
    }
}

/* ================================================================== */
/* 整页转场：设置 / 对话 / 历史等全屏浮层                                */
/* ================================================================== */

/**
 * 全屏浮层（设置 / 对话 / 历史）的进出场。
 *
 * 和 `AnimatedVisibility + fadeIn + slideIn + scaleIn` 的区别：
 * - 淡入、位移、缩放合并到**同一个 graphicsLayer**，整页只多一层 RenderNode
 *   （那套写法会叠 3 个全屏图层，120Hz 下合成带宽吃紧）；
 * - 动画进度只在绘制阶段读取，页面内容全程不重组；
 * - 进场前等两帧，先把页面组合 / 测量 / 首帧绘制做完再启动动画，
 *   避免首次打开（冷组合）和动画抢同一帧。
 */
@Composable
fun SgAnimatedPage(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val reduced = rememberReducedMotion()
    var present by remember { mutableStateOf(visible) }
    val progress = remember { Animatable(if (visible) 1f else 0f) }
    // 整页浮层是最重的一次转场（全屏内容 + 玻璃采样），动画期间明确请求高刷，
    // 避免 LTPO 认为「只是淡入」而停在 60Hz。
    val frameBoost = rememberFrameRateBoost()

    LaunchedEffect(visible) {
        if (visible) {
            present = true
            // 等两帧：首帧完成组合 / 测量 / 记录显示列表，第二帧起再动，动画本身不掉帧
            withFrameNanos { }
            withFrameNanos { }
            if (reduced) {
                progress.snapTo(1f)
            } else {
                frameBoost.whileAnimating {
                    // 与 iOS 同一颗弹簧（damping 0.8 / stiffness 200）：
                    // 全站所有空间量共用一组参数，手感才一致。
                    progress.animateTo(
                        targetValue = 1f,
                        animationSpec = MotionSpec.cardExpandSpring()
                    )
                }
            }
        } else {
            if (reduced) {
                progress.snapTo(0f)
            } else {
                frameBoost.whileAnimating {
                    progress.animateTo(
                        targetValue = 0f,
                        animationSpec = MotionSpec.cardExitSpring()
                    )
                }
            }
            present = false
        }
    }

    if (present) {
        // 圆角从「转场圆角」收到直角：查表，不逐帧构造 shape。
        val ladder = rememberCornerLadder(MotionSpec.TransitionCorner)
        Box(
            modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = progress.value.coerceIn(0f, 1f)
                    alpha = p
                    // 进场从下方 6% 屏高推上来 + 从 88% 放大到 100%：
                    // 只做淡入会让全屏浮层像「直接出现」，位移与缩放要给出一致的
                    // 「从下面一层长出来」的透视。退场原路返回。
                    translationY = size.height * 0.06f * (1f - p)
                    translationX = size.width / 12f * (1f - p)
                    val s = SgMotion.pageScaleIn + (1f - SgMotion.pageScaleIn) * p
                    scaleX = s
                    scaleY = s
                    // 转场期间保留大圆角，p=1 时收成直角（「全局转场圆角效果」）。
                    shape = ladder.at(1f - p)
                    clip = true
                }
        ) {
            // 浮层页面必须拦截空白区域的触摸：否则点击会穿透到下层首页卡片，
            // 出现「关系图谱空页面点空白却打开记忆」这类点击穿透 bug。
            // 放在 content 下方，内容自己的可点击区域 / 滚动区域仍然优先命中。
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
            )
            content()
        }
    }
}

/**
 * 浮层菜单 / 弹出面板的进场：从右上角（触发按钮处）小幅放大 + 淡入。
 *
 * 空间量与透明度**分开标定**：缩放走 iOS 弹簧（damping 0.8 / stiffness 200），
 * 透明度走短 tween。原因是透明度没有惯性概念——把它也交给弹簧，弹簧的
 * 过冲会让 alpha 在收尾处抖一下，观感就是「闪」。
 */
@Composable
fun sgPopupEnter(transformOrigin: TransformOrigin = TransformOrigin(1f, 0.18f)): EnterTransition {
    if (rememberReducedMotion()) return EnterTransition.None
    return fadeIn(
        animationSpec = tween(
            durationMillis = SgMotion.durationScrim,
            easing = SgMotion.easingDecelerate
        )
    ) + scaleIn(
        initialScale = 0.90f,
        animationSpec = MotionSpec.cardExpandSpring(),
        transformOrigin = transformOrigin
    )
}

@Composable
fun sgPopupExit(transformOrigin: TransformOrigin = TransformOrigin(1f, 0.18f)): ExitTransition {
    if (rememberReducedMotion()) return ExitTransition.None
    return fadeOut(
        animationSpec = tween(
            durationMillis = SgMotion.durationScrim,
            easing = SgMotion.easingAccelerate
        )
    ) + scaleOut(
        targetScale = 0.94f,
        animationSpec = MotionSpec.cardExitSpring(),
        transformOrigin = transformOrigin
    )
}
