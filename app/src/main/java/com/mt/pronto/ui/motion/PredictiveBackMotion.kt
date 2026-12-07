package com.mt.pronto.ui.motion

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.util.VelocityTracker
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 预测性返回手势动效（对齐大狗记 3.0.3「支持预测性返回跟手动效」）。
 *
 * 行为：
 * - 手指从屏幕边缘往回划 → 页面按划动比例**跟手**缩小、右移、圆角变大、背景压暗；
 * - 松手（取消）→ 弹簧回到原位，进度归零，页面留在原处；
 * - 划到底提交返回 → 由调用方的 [onBack] 决定真正做什么。
 *
 * 三个必须注意的点：
 * 1. **进度必须线性**。任何缓动都会让页面与手指脱节，看起来「黏不住」。
 *    系统给的 [PredictiveBackHandler] 回调里 progress 已经是手势的线性映射，
 *    这里直接用，不再套 Easing。
 * 2. **动画状态要跨手势保留**。`progress` 用 `mutableFloatStateOf` + `Animatable`
 *    两层：手势期间直接写 float（每帧一次赋值，不启动协程），松手后才启动
 *    弹簧把 float 收回去。全程走绘制阶段读取，不触发重组。
 * 3. **必须在 reducedMotion / 开关关闭时完全让位**。直接不注册
 *    [PredictiveBackHandler]，退回系统默认返回，否则会出现「滑动没反应，
 *    但页面确实被缩了一下」的错乱。
 */
@Stable
class PredictiveBackState {
    /** 当前进度 0..1，供绘制阶段读取。 */
    var progress by mutableFloatStateOf(0f)
        internal set

    /** 是否正在手势中（决定要不要吃返回键）。 */
    var inGesture by mutableFloatStateOf(0f)
        internal set
}

/** 记住一个预测性返回状态。 */
@Composable
fun rememberPredictiveBackState(): PredictiveBackState = remember { PredictiveBackState() }

/**
 * 挂上预测性返回：把系统手势进度写进 [state]，并由 [modifier] 渲染跟手动效。
 *
 * 用法：
 * ```
 * val backState = rememberPredictiveBackState()
 * Box(Modifier.predictiveBackTransform(backState)) {
 *     // 页面内容
 * }
 * PredictiveBackEffect(backState, enabled = true) { /* 真正返回 */ }
 * ```
 */
@Composable
fun PredictiveBackEffect(
    state: PredictiveBackState,
    enabled: Boolean,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val spring = remember { Animatable(0f) }

    if (!enabled) {
        // 让位：清掉残留进度，不注册手势回调
        state.progress = 0f
        return
    }

    PredictiveBackHandler(enabled = true) { progressFlow ->
        // 手势期间记速度：取消时弹簧要接着手指的速度回弹，而不是从静止起步。
        // 这是「无硬跳变」的关键——松手那一刻速度曲线必须是连续的。
        val tracker = VelocityTracker()
        try {
            progressFlow.collect { backEvent ->
                // 手势进行中：直接写 float，不启动协程、不重组
                state.inGesture = 1f
                state.progress = backEvent.progress.coerceIn(0f, 1f)
                spring.snapTo(state.progress)
                // 进度直接当坐标喂给 tracker，算出来的就是 progress/秒
                tracker.addPosition(
                    SystemClock.uptimeMillis(),
                    Offset(0f, state.progress)
                )
            }
            // 流正常结束 = 用户完成了返回手势
            onBack()
            state.progress = 0f
            state.inGesture = 0f
        } catch (e: CancellationException) {
            // 用户松手取消：弹簧带着末帧速度回原位
            state.inGesture = 0f
            val velocity = tracker.calculateVelocity().y
            scope.launch {
                spring.animateTo(
                    targetValue = 0f,
                    animationSpec = MotionSpec.predictiveCancelSpring(),
                    initialVelocity = velocity
                )
                state.progress = spring.value
            }
            throw e
        }
    }
}

/**
 * 把手势进度渲染成「页面被推远」的变换。
 *
 * 只动 graphicsLayer：scale / translationX / 圆角 / 压暗，
 * 布局与内容全程不重组、不重测。
 *
 * 圆角走 [rememberCornerLadder] 的预建阶梯：跟手手势是**每帧都变**的场景，
 * 这里如果每帧 `RoundedCornerShape(px * p)`，手指移动 1 秒就是 120 次分配 +
 * 120 次 outline 重建，恰好在最需要跟手的时刻掉帧。
 */
@Composable
fun rememberPredictiveBackTransform(
    state: PredictiveBackState,
    enabled: Boolean = true
): Modifier {
    val cornerLadder = rememberCornerLadder(MotionSpec.PredictiveCorner)
    return remember(state, enabled, cornerLadder) {
        Modifier
            .graphicsLayer {
                if (!enabled) return@graphicsLayer
                val p = state.progress.coerceIn(0f, 1f)
                if (p <= 0f) {
                    shape = cornerLadder.at(0f)
                    clip = false
                    return@graphicsLayer
                }
                val s = 1f - (1f - MotionSpec.PREDICTIVE_SCALE_TO) * p
                scaleX = s
                scaleY = s
                translationX = MotionSpec.PREDICTIVE_TRANSLATE_X * size.width * p
                shape = cornerLadder.at(p)
                clip = true
            }
            .drawBehind {
                if (!enabled) return@drawBehind
                val p = state.progress.coerceIn(0f, 1f)
                if (p > 0f) {
                    drawRect(color = Color.Black, alpha = MotionSpec.PREDICTIVE_DIM_TO * p)
                }
            }
    }
}

/**
 * 无状态版本的变换修饰符：不带圆角阶梯，走每帧分配。
 *
 * **仅为兼容旧调用点保留**；新代码请用 [rememberPredictiveBackTransform]，
 * 否则在 120Hz 跟手时会每帧分配一次形状（见 [CornerLadder] 的说明）。
 */
fun Modifier.predictiveBackTransform(
    state: PredictiveBackState,
    enabled: Boolean = true
): Modifier = this
    .graphicsLayer {
        if (!enabled) return@graphicsLayer
        val p = state.progress.coerceIn(0f, 1f)
        if (p <= 0f) {
            shape = RoundedCornerShape(0f)
            clip = false
            return@graphicsLayer
        }
        val s = 1f - (1f - MotionSpec.PREDICTIVE_SCALE_TO) * p
        scaleX = s
        scaleY = s
        translationX = MotionSpec.PREDICTIVE_TRANSLATE_X * size.width * p
        shape = RoundedCornerShape(MotionSpec.PredictiveCorner.toPx() * p)
        clip = true
    }
    .drawBehind {
        if (!enabled) return@drawBehind
        val p = state.progress.coerceIn(0f, 1f)
        if (p > 0f) {
            drawRect(color = Color.Black, alpha = MotionSpec.PREDICTIVE_DIM_TO * p)
        }
    }

/**
 * 便捷包装：把内容包进一层预测性返回容器。
 *
 * [enabled] 由调用方按 MotionPrefs 的 `predictive_back_enabled` + 系统版本决定；
 * Android 14 以下没有系统预测性返回，传 false 即可。
 */
@Composable
fun PredictiveBackBox(
    state: PredictiveBackState,
    enabled: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Box(
        modifier
            .fillMaxSize()
            .then(rememberPredictiveBackTransform(state, enabled))
    ) {
        content()
    }
    PredictiveBackEffect(state, enabled, onBack)
}
