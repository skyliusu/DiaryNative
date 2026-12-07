package com.mt.pronto.ui.motion

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 圆角阶梯：把「随进度变化的圆角」从每帧构造改成查表。
 *
 * ## 为什么需要它（120 帧的硬约束）
 *
 * 圆角动画最直觉的写法是：
 * ```
 * graphicsLayer {
 *     shape = RoundedCornerShape(maxCornerPx * progress())   // ❌ 每帧一次分配 + outline 重建
 * }
 * ```
 * 这在 60Hz 下勉强能用，120Hz 下是灾难——1 秒 120 次对象分配，同时每次
 * `shape` 变化都会让 RenderNode 的 outline 失效并重新裁剪整页图层。
 * 掉帧不是因为「动画太长」，而是因为「每帧干了不该在绘制期干的事」。
 *
 * ## 做法
 *
 * 预先把 0 → max 的圆角切成 [steps] 档（默认 48 档，最大 36dp 时每档 0.75dp），
 * 每档预先构造好 [RoundedCornerShape] 并缓存。绘制期只做：
 * ```
 * graphicsLayer { shape = ladder.at(progress()) }   // ✅ 一次数组下标 + 一次赋值
 * ```
 * 判据是「视觉上分辨不出档位跳变」：0.75dp 的圆角差在任何屏幕上都不足一个
 * 物理像素，而省下的是每帧一次分配与一次 shape 比较。
 *
 * 阶梯对象必须在组合期用 [rememberCornerLadder] 创建（依赖 density 与 dp 值），
 * 不能放进绘制期 lambda，否则等于没优化。
 */
class CornerLadder(
    private val maxCornerPx: Float,
    steps: Int = DEFAULT_STEPS
) {
    private val count: Int = steps.coerceAtLeast(2)

    /** 预建的圆角形状：索引 0 是直角，最后一个是最大圆角。 */
    private val shapes: Array<RoundedCornerShape> = Array(count) { index ->
        RoundedCornerShape(maxCornerPx * index / (count - 1))
    }

    /** 进度 → 形状。进度会被夹到 0..1，非法值（NaN）退化为直角。 */
    fun at(progress: Float): RoundedCornerShape {
        if (progress.isNaN()) return shapes[0]
        val p = progress.coerceIn(0f, 1f)
        if (p <= 0f) return shapes[0]
        if (p >= 1f) return shapes[count - 1]
        val index = (p * (count - 1)).toInt()
        return shapes[index]
    }

    companion object {
        /**
         * 档位数。48 档在 36dp 最大圆角下每档 0.77dp；
         * 再密就是拿内存换不可见的精度，再疏则能在长动画里看出台阶。
         */
        const val DEFAULT_STEPS: Int = 48
    }
}

/**
 * 记住一个不超过 [maxCorner] 的圆角阶梯。
 *
 * 用 [remember] 绑定 (density, maxCorner) 两个键：换屏幕密度或改设计稿圆角时
 * 自动重建，其余时候整个动画期间复用同一批形状对象。
 */
@androidx.compose.runtime.Composable
fun rememberCornerLadder(
    maxCorner: Dp,
    steps: Int = CornerLadder.DEFAULT_STEPS
): CornerLadder {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val maxPx = with(density) { maxCorner.toPx() }
    return androidx.compose.runtime.remember(maxPx, steps) {
        CornerLadder(maxPx, steps)
    }
}

/** 常用：一个 0 → [maxCorner] 的 ladder，供没有 dp 依赖的调用方直接取。 */
fun cornerLadderOfPx(maxCornerPx: Float, steps: Int = CornerLadder.DEFAULT_STEPS): CornerLadder =
    CornerLadder(maxCornerPx, steps)

/** 便捷：0..[maxCorner] 之间，[progress] 处的圆角形状。 */
fun CornerLadder.cornerAt(progress: Float, @Suppress("UNUSED_PARAMETER") maxCorner: Dp = 0.dp) =
    at(progress)
