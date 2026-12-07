package com.mt.pronto.ui.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 跟手下拉关闭的纯逻辑测试。
 *
 * 这层最容易出错的地方不是动画，而是**判定**：
 * 松手时到底该收起还是弹回、拖多少像素算走完全程、甩多快算「够意图」。
 * 这些都可以脱离 Compose 运行时验证，所以放在纯 JVM 测试里。
 */
class MotionSpringTest {

    // ---------------------------------------------------------------- 位移换算

    @Test
    fun draggingDownReducesProgress() {
        // 进度语义：1 = 完全展开，0 = 收起到底。
        // 手指向下拖（dragAmount 为正）→ 进度减小，所以换算结果带负号。
        assertEquals(-0.5f, MotionSpring.dragToProgress(deltaPx = 500f, rangePx = 1000f), 0.0001f)
    }

    @Test
    fun draggingUpIncreasesProgressButIsClampedByDragBy() {
        // 向上拖（dragAmount 为负）→ 换算成正向增量；dragBy 再把结果夹在 0..1，
        // 所以过冲不会把页面推到 1 以上（那会露出背后的空白）。
        assertEquals(0.4f, MotionSpring.dragToProgress(deltaPx = -400f, rangePx = 1000f), 0.0001f)
    }

    @Test
    fun zeroRangeNeverDividesByZero() {
        assertEquals(0f, MotionSpring.dragToProgress(deltaPx = -400f, rangePx = 0f), 0.0001f)
        assertEquals(0f, MotionSpring.velocityToProgress(velocityPxPerSec = -2000f, rangePx = 0f), 0.0001f)
    }

    @Test
    fun dragRangeIsAFractionOfTheScreen() {
        // 行程按屏高比例算：全屏浮层「拖掉小半屏」才算关，比按面板高度更符合直觉
        assertEquals(420f, MotionSpring.dragRangePx(screenHeightPx = 1000f), 0.0001f)
    }

    @Test
    fun velocityIsConvertedIntoProgressPerSecond() {
        // 2000px/s 向下甩，行程 1000px → 1s 走完 2 个全程（即 2.0 progress/s）
        assertEquals(2.0f, MotionSpring.velocityToProgress(velocityPxPerSec = -2000f, rangePx = 1000f), 0.0001f)
    }

    // ---------------------------------------------------------------- 松手判定
    //
    // 进度语义：1 = 完全展开，0 = 收起到底。所以「拖过半」= 进度**小于**阈值。

    @Test
    fun draggingMostOfTheWayDownDismisses() {
        // 拖到只剩 20% 展开度、松手时几乎没速度 → 应该收起
        assertTrue(MotionSpring.shouldDismiss(progress = 0.2f, velocityProgress = 0f))
    }

    @Test
    fun smallSlowDragSpringsBack() {
        // 只拖掉 10%、松手没速度 → 弹回原位，不该关
        assertFalse(MotionSpring.shouldDismiss(progress = 0.9f, velocityProgress = 0f))
    }

    @Test
    fun aQuickFlingDismissesEvenWhenBarelyMoved() {
        // 只拖了 8%，但甩得很快：用户意图明确，应该关
        assertTrue(
            MotionSpring.shouldDismiss(
                progress = 0.08f,
                velocityProgress = -MotionSpring.DISMISS_VELOCITY_THRESHOLD * 1.5f
            )
        )
    }

    @Test
    fun flickingBackwardsKeepsThePanelEvenPastTheThreshold() {
        // 拖过了 35% 但往回甩：尊重用户「我改主意了」的意图，不关。
        // 这条是最容易被漏掉的边界——只看进度会导致明明往回收却被关掉。
        assertFalse(
            MotionSpring.shouldDismiss(
                progress = 0.8f,
                velocityProgress = MotionSpring.DISMISS_VELOCITY_THRESHOLD * 1.5f
            )
        )
    }

    @Test
    fun flingDetectionMatchesTheThreshold() {
        assertTrue(MotionSpring.isFling(MotionSpring.DISMISS_VELOCITY_THRESHOLD))
        assertTrue(MotionSpring.isFling(-MotionSpring.DISMISS_VELOCITY_THRESHOLD))
        assertFalse(MotionSpring.isFling(MotionSpring.DISMISS_VELOCITY_THRESHOLD * 0.9f))
    }

    // ---------------------------------------------------------------- 弹簧规格

    @Test
    fun iosSpringMatchesTheIOSCalibration() {
        // 与 ios/DiaryMotion/Sources/DiaryMotion/MotionSpec.swift 保持同一组数值
        assertEquals(0.8f, MotionSpec.IOS_DAMPING_RATIO, 0.0001f)
        assertEquals(200f, MotionSpec.IOS_STIFFNESS, 0.0001f)
    }

    @Test
    fun floatSpringEndsWellBeforeTheComposeDefaultThreshold() {
        // Compose 默认 Float 阈值 0.01 → 全屏位移约 10~20px 的落点残留；
        // 收紧到 0.0005 后残留 < 1px，落地不跳。这条断言锁住这个意图。
        assertTrue(
            "阈值必须小于 Compose 默认 0.01",
            MotionSpec.FLOAT_VISIBILITY_THRESHOLD < 0.01f
        )
        val spec = MotionSpec.iosSpring<Float>()
        assertTrue(spec is androidx.compose.animation.core.SpringSpec)
        assertEquals(
            MotionSpec.FLOAT_VISIBILITY_THRESHOLD,
            (spec as androidx.compose.animation.core.SpringSpec).visibilityThreshold as Float,
            0.00001f
        )
    }

    @Test
    fun allTransitionsShareTheSameSpring() {
        // 场景差异靠进度区间与阈值表达，不靠换弹簧参数——
        // 否则每个页面的手感都会微妙地不一样。
        val spec = MotionSpec.iosSpring<Float>()
        assertEquals(spec, MotionSpec.pageSpring<Float>())
        assertEquals(spec, MotionSpec.cardExpandSpring<Float>())
        assertEquals(spec, MotionSpec.cardExitSpring<Float>())
        assertEquals(spec, MotionSpec.backdropSinkSpring<Float>())
        assertEquals(spec, MotionSpec.bottomBarSpring<Float>())
        assertEquals(spec, MotionSpec.predictiveCancelSpring<Float>())
    }
}
