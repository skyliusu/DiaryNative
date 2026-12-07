package com.mt.pronto.ui.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer

/**
 * 删除记忆时的横向收起动画。
 *
 * 参照录屏（Screenrecorder-2026-11-26-21-52-03-856）逐帧量出来的形态：
 *
 * 1. 卡片**底边不动**，顶边往下掉：高度 424px → 288px（≈0.68 倍），
 *    说明缩放锚点在底边中点偏左，而不是卡片中心；
 * 2. 宽度同时从整行收到一条细竖线：1056px → 528px → 约 60px → 消失，
 *    且左边始终贴住原来的 54px，所以锚点横向在左边缘；
 * 3. 收到接近 0 之后整块再向下滑一小段并淡出。
 *
 * 因此这里用 `TransformOrigin(0f, 1f)`（左下角）配 `scaleX/scaleY`，
 * 而不是常见的居中缩小 —— 居中缩小会读成「卡片浮起来」，和录屏不是一回事。
 *
 * 动画只用 tween 加速曲线：收起是一次性动作，弹簧的回弹会让卡面在
 * 消失前反向外扩一帧，看起来像「抖了一下」。
 */
internal object DeleteCollapseSpec {
    /** 收起总时长。录屏里 2.43 → 2.73 共约 0.30s，去掉末尾淡出取 240ms。 */
    const val DURATION_MS: Int = 240

    /** 结束时宽度残留比例。真正收成 0 会让左右描边互相重叠出现一条脏边。 */
    const val END_SCALE_X: Float = 0.04f

    /** 结束时高度残留比例，对应录屏的 288/424。 */
    const val END_SCALE_Y: Float = 0.68f

    /** 末尾额外向下滑出的距离（卡片高度的比例）。 */
    const val DRIFT_FRACTION: Float = 0.18f
}

/**
 * 让当前元素在 [deleting] 变 true 时横向收起并淡出。
 *
 * 元素本身不会被移除：调用方负责在 [DeleteCollapseSpec.DURATION_MS] 之后再真正删除数据，
 * 这样收起过程里卡片还在，收完数据才消失，中间不会闪一帧空白。
 */
fun Modifier.deleteCollapse(deleting: Boolean): Modifier = composed {
    val progress = remember { Animatable(0f) }

    LaunchedEffect(deleting) {
        if (deleting) {
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = DeleteCollapseSpec.DURATION_MS,
                    easing = MotionSpec.EaseAccelerate
                )
            )
        } else if (progress.value > 0f) {
            // 撤销删除 / 复用时要把卡片恢复原样，直接吸附回起点而不是倒放
            progress.snapTo(0f)
        }
    }

    graphicsLayer {
        val p = progress.value
        transformOrigin = TransformOrigin(0f, 1f)
        scaleX = 1f - (1f - DeleteCollapseSpec.END_SCALE_X) * p
        scaleY = 1f - (1f - DeleteCollapseSpec.END_SCALE_Y) * p
        translationY = size.height * DeleteCollapseSpec.DRIFT_FRACTION * p
        // 前 60% 保持不透明，收成细线之后才开始淡，避免中途出现半透明卡面
        alpha = ((1f - p) / 0.4f).coerceIn(0f, 1f)
    }
}
