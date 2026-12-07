package com.mt.pronto.ui.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.mt.pronto.ui.rememberFrameRateBoost
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 跟手交互 + 速度交接（对齐 iOS 的 `continueAnimation(withTimingParameters:velocity:)`）。
 *
 * ## 为什么需要这一层
 *
 * Compose 的 `Animatable.animateTo(target, spec)` **默认初速度为 0**。这在
 * 「点一下就播」的流程里没问题，但在**拖到一半松手**时就是硬跳变：手指带着
 * 2000px/s 往下甩，动画却从静止重新起步，观感是「松手瞬间被拽住」。
 *
 * iOS 的 `UIPercentDrivenInteractiveTransition.continueAnimation(withTimingParameters:,
 * velocity:)` 干的就是这件事：把手势末帧速度交给弹簧当初始条件，弹簧接着
 * 这个速度走完剩下的路。Compose 的 `animateTo` 其实支持这个参数
 * （`animateTo(targetValue, animationSpec, initialVelocity)`），只是默认没人传。
 *
 * [settleTo] 就是那层封装：把末帧速度换进 progress 单位再交给弹簧，
 * 于是「用户甩得多快，动画就多快」——速度曲线没有断点。
 *
 * ## 三段式状态机
 *
 * ```
 *   静止(progress=1) --按下--> 跟手(直接 snapTo，与手指 1:1) --松手--> 弹簧收敛(带初速度)
 *        ^                                                              |
 *        +------------------------ 落定后回调 onDismiss ----------------+
 * ```
 *
 * 三段里只有最后一段是动画。**跟手期绝不能走 animateTo**——任何缓动都会
 * 让画面滞后于手指，用户第一反应是「卡」。
 */
object MotionSpring {

    /**
     * 松手判定：拖过 35% **或** 甩得够快，任一成立就收起。
     *
     * 单看进度会让「轻轻一甩」失效（甩到 30% 松手，用户明明想关）；
     * 单看速度会让「慢慢拖到底」失效。两个条件取并集才符合手感。
     */
    const val DISMISS_PROGRESS_THRESHOLD: Float = 0.35f

    /** 「甩得够快」的判定线（progress/秒）：约等于每秒推进 35% 行程。 */
    const val DISMISS_VELOCITY_THRESHOLD: Float = 1.6f

    /** 拖拽满 [DRAG_RANGE_FRACTION] × 屏高时进度走完 0→1。0.42 = 拖 42% 屏高就关到底。 */
    const val DRAG_RANGE_FRACTION: Float = 0.42f

    /** 跟手期的进度下限：不允许把页面拖成负进度（会露出背后空白）。 */
    const val DRAG_PROGRESS_MIN: Float = 0f

    /** 把手指竖直位移换算成进度增量（向下 = 收起 = 进度减小）。 */
    fun dragToProgress(deltaPx: Float, rangePx: Float): Float =
        if (rangePx <= 0f) 0f else -deltaPx / rangePx

    /** 拖拽总行程（px）：屏幕高度 × [DRAG_RANGE_FRACTION]。 */
    fun dragRangePx(screenHeightPx: Float): Float =
        screenHeightPx * DRAG_RANGE_FRACTION

    /**
     * 把末帧像素速度换算成进度速度。
     *
     * 例：屏高 2400px、range ≈ 1008px、手指速度 -3000px/s（向下甩）
     * → progress 速度 ≈ +2.98/s，弹簧按这个速度继续往 0 收。
     */
    fun velocityToProgress(velocityPxPerSec: Float, rangePx: Float): Float =
        if (rangePx <= 0f) 0f else -velocityPxPerSec / rangePx

    /**
     * 松手后是否应该真的收起（而不是弹回原位）。
     *
     * 三条规则按优先级：
     * 1. 明显往回推（速度朝打开方向）→ 不关，尊重用户意图，哪怕进度已过半；
     * 2. 明显往外甩（速度朝关闭方向且够快）→ 关；
     * 3. 速度不够但进度已过半 → 关。
     */
    fun shouldDismiss(
        progress: Float,
        velocityProgress: Float,
        progressThreshold: Float = DISMISS_PROGRESS_THRESHOLD,
        velocityThreshold: Float = DISMISS_VELOCITY_THRESHOLD
    ): Boolean {
        if (velocityProgress >= velocityThreshold) return false
        if (velocityProgress <= -velocityThreshold) return true
        return progress < progressThreshold
    }

    /** 速度是否够得上「甩」（供 UI 做触觉反馈等辅助判断）。 */
    fun isFling(velocityProgress: Float): Boolean =
        abs(velocityProgress) >= DISMISS_VELOCITY_THRESHOLD
}

/**
 * 带初速度收敛到 [target]。
 *
 * @param velocity 初速度，单位与 progress 一致（progress/秒）。
 *   `animateTo` 会把首帧速度设成它，于是速度曲线在松手处连续。
 *
 * 放在顶层而不是 [MotionSpring] 里：成员扩展函数在 object 外部调用需要额外
 * 导入 dispatch receiver，容易踩坑；顶层扩展在任何位置都能直接 `progress.settleTo(...)`。
 */
suspend fun Animatable<Float, AnimationVector1D>.settleTo(
    target: Float,
    velocity: Float = 0f,
    animationSpec: FiniteAnimationSpec<Float> = MotionSpec.iosSpring()
) {
    animateTo(targetValue = target, animationSpec = animationSpec, initialVelocity = velocity)
}

/**
 * 跟手中：把手指位移直接写进 progress（不走动画）。
 *
 * 必须是 `snapTo`——跟手期任何缓动都会与手指脱节。
 * 与 `PredictiveBackMotion` 的处理一致。
 */
suspend fun Animatable<Float, AnimationVector1D>.dragBy(
    deltaPx: Float,
    rangePx: Float,
    min: Float = MotionSpring.DRAG_PROGRESS_MIN,
    max: Float = 1f
) {
    val next = (value + MotionSpring.dragToProgress(deltaPx, rangePx)).coerceIn(min, max)
    snapTo(next)
}

/**
 * 竖直下拉收起：跟手驱动 + 松手速度交接，返回可直接挂到容器上的 Modifier。
 *
 * 行为：
 * 1. [onDragStartAllowed] 返回 false 时不接管（典型用法：动画还没播完、或者
 *    内容没滚到顶——后者是下拉关闭最常见的 bug，会和列表滚动抢手势）；
 * 2. 只接管**从顶部区域开始**的拖拽（[startZoneFraction]）。浮层顶部是固定头部、
 *    没有可滚动内容，从这里下拉不会与任何滚动容器冲突；
 * 3. 拖动期直接改 [progress]（`snapTo`，与手指 1:1），无缓动；
 * 4. 松手时按 [MotionSpring.shouldDismiss] 决定「收起」还是「弹回」，
 *    两种都用同一颗 iOS 弹簧（damping 0.8 / stiffness 200）**从当前速度接着走**；
 * 5. 收起动画落定后（progress 触底）才回调 [onDismiss]，此时父级再移除浮层，
 *    不会出现「动画没播完就被拆掉」的闪断。
 *
 * 只接管「向下拉」：手指向上推时立即放行，避免与内容滚动打架。
 */
@Composable
fun rememberDragDismissModifier(
    progress: Animatable<Float, AnimationVector1D>,
    onDismiss: () -> Unit,
    enabled: Boolean = true,
    onDragStartAllowed: () -> Boolean = { true },
    rangePx: Float? = null,
    startZoneFraction: Float = 0.28f
): Modifier {
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    // 行程按屏高算，不按控件高度：浮层是全屏的，用户期待「拖掉小半屏才算关」
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.toPx() }
    val resolvedRange = rangePx ?: MotionSpring.dragRangePx(screenHeightPx)

    val scope = rememberCoroutineScope()
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val currentAllowed by rememberUpdatedState(onDragStartAllowed)
    val currentEnabled by rememberUpdatedState(enabled)
    val currentZone by rememberUpdatedState(startZoneFraction)
    // 跟手期间同样要抬帧：手指驱动的重绘如果被 LTPO 判成低负载降到 60Hz，
    // 拖拽的跟手度会明显变差（这一步和动画期的抬帧是两件事）。
    val frameBoost = rememberFrameRateBoost()

    return remember(resolvedRange, startZoneFraction) {
        Modifier.pointerInput(resolvedRange, startZoneFraction) {
            val tracker = VelocityTracker()
            var dragging = false
            var totalDown = 0f

            detectVerticalDragGestures(
                onDragStart = { offset ->
                    // 只在顶部区域内起手：那里是固定头部，没有可滚动内容
                    val inStartZone = offset.y <= size.height * currentZone
                    dragging = currentEnabled && inStartZone && currentAllowed()
                    totalDown = 0f
                    tracker.resetTracking()
                    if (dragging) {
                        // 必须用真实时间戳：VelocityTracker 按时间窗口做最小二乘拟合，
                        // 传 0L 会让首个采样点与后续采样点的时间差变成天文数字，
                        // 短促拖拽时算出来的速度会被压成 0，抛甩判定随之失效。
                        tracker.addPosition(android.os.SystemClock.uptimeMillis(), offset)
                        frameBoost.request()
                    }
                },
                onVerticalDrag = { change, dragAmount ->
                    if (!dragging) return@detectVerticalDragGestures
                    // 先向上推 → 立刻放行，交给内容滚动
                    if (totalDown <= 0f && dragAmount < 0f) {
                        dragging = false
                        frameBoost.release()
                        return@detectVerticalDragGestures
                    }
                    totalDown += dragAmount
                    tracker.addPosition(change.uptimeMillis, change.position)
                    // 跟手：直接写进度，零延迟
                    scope.launch { progress.dragBy(dragAmount, resolvedRange) }
                },
                onDragEnd = {
                    if (!dragging) return@detectVerticalDragGestures
                    dragging = false
                    val velocityPx = tracker.calculateVelocity().y
                    val velocityProgress = MotionSpring.velocityToProgress(velocityPx, resolvedRange)
                    val dismiss = MotionSpring.shouldDismiss(progress.value, velocityProgress)
                    scope.launch {
                        // onDragStart 已经 request 过一次（计数 0→1），这里不能再用
                        // whileAnimating（会二次 request 且只 release 一次，导致计数永远停在 1，
                        // 高刷再也降不回去）。直接 settleTo，落定后 release 抵消起手的那次请求。
                        try {
                            if (dismiss) {
                                // 收起：从当前速度接着走，落定后才通知父级移除
                                progress.settleTo(0f, velocityProgress)
                            } else {
                                // 弹回原位：同样带速度，避免「往回弹时被拽一下」
                                progress.settleTo(1f, velocityProgress)
                            }
                        } finally {
                            frameBoost.release()
                        }
                        if (dismiss) currentOnDismiss()
                    }
                },
                onDragCancel = {
                    if (!dragging) return@detectVerticalDragGestures
                    dragging = false
                    scope.launch {
                        // 同 onDragEnd：抵消 onDragStart 的那次 request，避免计数泄漏
                        try {
                            progress.settleTo(1f, 0f)
                        } finally {
                            frameBoost.release()
                        }
                    }
                }
            )
        }
    }
}
