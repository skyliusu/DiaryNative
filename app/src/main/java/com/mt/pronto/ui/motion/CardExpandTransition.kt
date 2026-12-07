package com.mt.pronto.ui.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * 卡片展开 + 背景下沉（对齐大狗记 3.0.3「卡片展开动效重构 / 背后下沉效果」）。
 *
 * 与旧的 [com.mt.pronto.ui.sgContainerTransform] 的差别：
 * - 旧实现只有「前景卡片长大」一层，背景完全不动，观感是「贴纸放大」；
 * - 这里做成**两层分离**：前景卡片用弹簧展开，背景同时被推远
 *   （缩小 + 上移 + 圆角 + 压暗），形成明确的深度层次。
 *
 * 关键实现约束（都是踩过的坑）：
 * 1. 背景层只动 `graphicsLayer`（scale / translation / alpha），不改布局，
 *    不重建 outline——圆角是一个**固定**的常量形状（早期版本按进度查
 *    `rememberCornerLadder` 阶梯，半径仍然每帧变、outline 每帧重建，
 *    弹层转场时白白吃掉整屏裁剪的预算，已改回常量）。
 * 2. 压暗用 `drawBehind { drawRect(alpha=) }` 的 alpha 参数，不 `copy(color)`，
 *    避免每帧分配一个 Color 对象。
 * 3. 进度只在绘制阶段读取，动画全程不触发重组。
 * 4. 背景层的缩放任点必须在**屏幕中心**，而不是图层中心偏移——否则会看到
 *    背景一边缩一边往角落跑。
 */
@Composable
fun BackdropSink(
    /** 0 = 背景在原位，1 = 背景完全下沉。 */
    progress: () -> Float,
    modifier: Modifier = Modifier,
    /** 下沉终态的压暗强度，默认取 MotionSpec 的 0.32。 */
    dim: Float = MotionSpec.BACKDROP_SINK_DIM,
    content: @Composable () -> Unit
) {
    // 下沉圆角固定成一个常量形状，不再随进度逐帧变化。
    // 旧实现每帧 `cornerLadder.at(p)`：半径逐帧变 → 整页图层的 outline 每帧重建，
    // 而且是「整屏圆角裁剪」，成本随屏幕面积走。弹层展开/收起的 300~450ms 里
    // 这一层每帧都要重建一次裁剪路径——它叠在顶栏实时模糊之上，就是「动画变卡」
    // 里最贵的一笔。圆角在这里只是「下沉页面的边角」，边角外是同色窗口底，
    // 视觉上本来就看不出差别，没有任何理由为它每帧重建裁剪。
    val sinkShape = remember { RoundedCornerShape(MotionSpec.BackdropSinkCorner) }
    Box(
        modifier
            .fillMaxSize()
            .graphicsLayer {
                val p = progress().coerceIn(0f, 1f)
                val s = 1f - (1f - MotionSpec.BACKDROP_SINK_SCALE) * p
                scaleX = s
                scaleY = s
                translationY = MotionSpec.BACKDROP_SINK_TRANSLATE_Y * size.height * p
                translationX = MotionSpec.BACKDROP_SINK_TRANSLATE_X * size.width * p
                // 常量形状：Compose 只在引用变化时才把 outline 写进图层，
                // 因此动画期间这一句是空操作，裁剪路径只建一次。
                shape = sinkShape
                clip = true
            }
            .drawBehind {
                if (dim > 0f) {
                    drawRect(color = Color.Black, alpha = dim * progress().coerceIn(0f, 1f))
                }
            }
    ) {
        content()
    }
}

/**
 * 容器变换进度驱动器：把「打开 / 关闭」两个布尔意图翻译成一条弹簧进度曲线。
 *
 * 为什么单独抽出来：旧的实现里每个弹层都自带一份 `Animatable` + `LaunchedEffect`
 * + 手写的 `snapTo(0f)` / `animateTo(1f)`，退场还要额外维护 `closing` 标志，
 * 五六个弹层就是五套重复逻辑，改一处动效要改五遍，还容易漏。
 *
 * 这里把「进 / 出用不同弹簧」和「减少动态效果时 snap」两件事封进一个类，
 * 调用方只需要关心 [progress] 和 [close]。
 */
class ContainerTransitionScope(
    private val reducedMotion: Boolean,
    initial: Float = 0f
) {
    val progress: Animatable<Float, AnimationVector1D> = Animatable(initial)

    val value: Float get() = progress.value

    /** 展开：弹簧（阻尼 0.82、刚度 520），带轻微过冲。 */
    suspend fun expand() {
        if (reducedMotion) {
            progress.snapTo(1f)
            return
        }
        progress.animateTo(1f, MotionSpec.cardExpandSpring())
    }

    /** 收回：更硬的弹簧（阻尼 0.92、刚度 640），回程干脆不拖。 */
    suspend fun collapse() {
        if (reducedMotion) {
            progress.snapTo(0f)
            return
        }
        progress.animateTo(0f, MotionSpec.cardExitSpring())
    }
}

/**
 * 创建并记住一个容器变换进度驱动器。
 *
 * [visible] 变化时自动展开 / 收回；收回动画结束后才回调 [onHidden]，
 * 让调用方在那一刻真正移除内容（否则会看到内容瞬间消失而不是缩回去）。
 */
@Composable
fun rememberContainerTransition(
    visible: Boolean,
    reducedMotion: Boolean,
    onHidden: () -> Unit = {}
): ContainerTransitionScope {
    val scope = rememberCoroutineScope()
    val transition = remember { ContainerTransitionScope(reducedMotion, if (visible) 1f else 0f) }
    LaunchedEffect(visible) {
        if (visible) {
            transition.expand()
        } else {
            transition.collapse()
            onHidden()
        }
    }
    return transition
}

/**
 * 卡片展开的几何：由被点卡片的窗口矩形推出起始缩放与位移。
 *
 * 起点取「卡片宽高相对屏幕」的较大者，并夹到 [MotionSpec.CARD_MIN_START_SCALE] ~
 * [MotionSpec.CARD_MAX_START_SCALE]：太小会像从远处飞来的小方块，太大则看不出
 * 「同一个东西长大」的连续感。
 */
internal fun cardExpandStartScale(
    originWidth: Float,
    originHeight: Float,
    targetWidth: Float,
    targetHeight: Float
): Float {
    if (originWidth <= 0f || originHeight <= 0f ||
        targetWidth <= 0f || targetHeight <= 0f
    ) {
        return 0.86f
    }
    val byWidth = originWidth / targetWidth
    val byHeight = originHeight / targetHeight
    return maxOf(byWidth, byHeight).coerceIn(
        MotionSpec.CARD_MIN_START_SCALE,
        MotionSpec.CARD_MAX_START_SCALE
    )
}

/**
 * 卡片展开的抛物线弧高。
 *
 * 物理动效与纯缩放的差别就在这一项：卡片不是直线长大，而是沿一条向上凸的弧线
 * 「抛」向屏幕中心。弧高与目标高度成正比（0.10），屏幕越大越明显。
 */
internal fun cardArc(progress: Float, targetHeight: Float): Float {
    val p = progress.coerceIn(0f, 1f)
    // 4p(1-p) 在 p=0.5 时取最大值 1，两端为 0：起终点都不偏移，只有中段上抛
    return targetHeight * MotionSpec.CARD_ARC_RATIO * 4f * p * (1f - p)
}

/** 页面级 fade 转场的 tween（系统转场开关打开时，应用内自绘转场退化成这个）。 */
fun <T> windowFadeSpec(): androidx.compose.animation.core.FiniteAnimationSpec<T> =
    tween(MotionSpec.WINDOW_FADE_MS, easing = FastOutSlowInEasing)

/** 供调用方在协程里手动驱动一次展开（例如打开详情前先预热图片）。 */
suspend fun ContainerTransitionScope.expandAfter(prewarm: suspend () -> Unit) {
    prewarm()
    expand()
}

/** 便捷：在 [scope] 里启动展开且忽略取消。 */
fun ContainerTransitionScope.launchExpand(scope: kotlinx.coroutines.CoroutineScope) {
    scope.launch { expand() }
}
