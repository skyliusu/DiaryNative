package com.mt.pronto.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 容器变换的纯计算部分（不依赖 Android / 动画时钟）。
 *
 * 核心不变量：`progress = 0` 时，缩放后的整层必须和「被点击卡片」逐像素重合成同一个矩形。
 * 只有这样观感才是「我点的这张卡片自己撑开了」，而不是「另一个窗口从这里冒出来」。
 */
class HyperosMotionTest {

    @Test
    fun `start reach matches the card aspect instead of shrinking uniformly`() {
        // 卡片 850×300，屏幕 1000×2000：宽比 0.85、高比 0.15
        val reach = containerStartReach(
            origin = Rect(75f, 900f, 925f, 1200f),
            width = 1000f,
            height = 2000f
        )
        assertEquals(0.85f, reach.scaleX, 0.0001f)
        assertEquals(0.15f, reach.scaleY, 0.0001f)
    }

    @Test
    fun `tiny button never collapses below the minimum reach`() {
        val reach = containerStartReach(
            origin = Rect(0f, 0f, 10f, 10f),
            width = 1000f,
            height = 2000f
        )
        assertEquals(CONTAINER_MIN_REACH, reach.scaleX, 0.0001f)
        assertEquals(CONTAINER_MIN_REACH, reach.scaleY, 0.0001f)
    }

    @Test
    fun `full screen card is capped so the transition stays visible`() {
        val reach = containerStartReach(
            origin = Rect(0f, 0f, 1000f, 2000f),
            width = 1000f,
            height = 2000f
        )
        assertEquals(CONTAINER_MAX_REACH, reach.scaleX, 0.0001f)
        assertEquals(CONTAINER_MAX_REACH, reach.scaleY, 0.0001f)
    }

    @Test
    fun `invalid geometry falls back to a uniform zoom`() {
        val reach = containerStartReach(Rect.Zero, width = 1000f, height = 2000f)
        assertEquals(0.92f, reach.scaleX, 0.0001f)
        assertEquals(0.92f, reach.scaleY, 0.0001f)
    }

    @Test
    fun `anchor makes the scaled layer coincide with the card rect`() {
        // 卡片 (100,400)-(900,700)，整层 1000×2000，窗口原点在 (0,0)
        val card = Rect(100f, 400f, 900f, 700f)
        val anchor = containerAnchorFraction(
            origin = card,
            rootInWindow = Rect.Zero,
            width = 1000f,
            height = 2000f
        )
        val reach = containerStartReach(card, 1000f, 2000f)
        // 用锚点与 scale 反推缩放后矩形的左/上边，必须等于卡片左/上边
        val leftAfter = anchor.pivotFractionX * 1000f * (1f - reach.scaleX)
        val topAfter = anchor.pivotFractionY * 2000f * (1f - reach.scaleY)
        assertEquals(card.left, leftAfter, 0.01f)
        assertEquals(card.top, topAfter, 0.01f)
        // 尺寸也必须正好等于卡片
        assertEquals(card.width, 1000f * reach.scaleX, 0.01f)
        assertEquals(card.height, 2000f * reach.scaleY, 0.01f)
    }

    @Test
    fun `anchor subtracts the layer position in the window`() {
        // 分屏 / 桌面窗口：图层左上角在窗口 (100,200)
        val card = Rect(200f, 600f, 900f, 900f)
        val anchor = containerAnchorFraction(
            origin = card,
            rootInWindow = Rect(100f, 200f, 1100f, 2200f),
            width = 1000f,
            height = 2000f
        )
        val reach = containerStartReach(card, 1000f, 2000f)
        val leftAfter = anchor.pivotFractionX * 1000f * (1f - reach.scaleX)
        val topAfter = anchor.pivotFractionY * 2000f * (1f - reach.scaleY)
        // 换算到窗口坐标后仍等于卡片位置
        assertEquals(card.left, leftAfter + 100f, 0.01f)
        assertEquals(card.top, topAfter + 200f, 0.01f)
    }

    @Test
    fun `anchor for a card that fills the whole layer centers instead of dividing by zero`() {
        val anchor = containerAnchorFraction(
            origin = Rect(0f, 0f, 1000f, 2000f),
            rootInWindow = Rect.Zero,
            width = 1000f,
            height = 2000f
        )
        assertEquals(0.5f, anchor.pivotFractionX, 0.0001f)
        assertEquals(0.5f, anchor.pivotFractionY, 0.0001f)
    }

    @Test
    fun `content fades in while the card is still growing`() {
        // iOS zoom 的节奏：卡片一边长大、内容一边显影，两者重叠推进。
        // 旧实现把内容压到形变收完之后（0.44 起步）才出现，读起来是
        // 「一块色板先膨胀成屏幕，然后页面才啪地浮现」——那是弹窗节奏。
        assertEquals(0f, containerContentAlpha(0f), 0.0001f)
        assertEquals(0f, containerContentAlpha(0.06f), 0.0001f)
        // 卡片刚动起来内容就开始有了，而且此时几何还远没走完
        assertTrue(containerContentAlpha(0.20f) > 0f)
        assertTrue(0.20f < GEOM_SHARE)
        // 61% 时完全显影，此时几何已接近终点
        assertEquals(1f, containerContentAlpha(0.61f), 0.0001f)
        assertEquals(1f, containerContentAlpha(1f), 0.0001f)
        // 单调不减，不允许中途回退
        var prev = containerContentAlpha(0f)
        var i = 1
        while (i <= 100) {
            val cur = containerContentAlpha(i / 100f)
            assertTrue(cur >= prev)
            prev = cur
            i += 1
        }
    }

    @Test
    fun `geometry advances linearly so the spring owns the whole curve`() {
        // 几何映射不能再叠 smoothstep：spring 本身快起步缓收尾，
        // 再乘一条两端导数为 0 的曲线，起步会发黏、中段会突进。
        // 这里用间接方式守住：GEOM_SHARE 必须接近 1，且内容显影与之重叠。
        assertTrue(GEOM_SHARE >= 0.8f)
        assertTrue(containerContentAlpha(0.30f) > 0.3f)
    }

    @Test
    fun `backdrop appears slightly after the content but well before the end`() {
        // 整屏底色层不能等到最后一刻才铺（会读成「整窗打开」），
        // 但也要比内容晚一点：过早按整屏尺寸采样，玻璃会把周围糊成一片。
        assertEquals(0f, containerBackdropAlpha(0f), 0.0001f)
        assertEquals(0f, containerBackdropAlpha(CONTAINER_BACKDROP_START), 0.0001f)
        assertTrue(containerBackdropAlpha(CONTAINER_BACKDROP_START + 0.1f) > 0f)
        assertEquals(1f, containerBackdropAlpha(1f), 0.0001f)
        // 30% 起步，比内容（6%）晚一点点，但远早于形变结束（85%）
        assertTrue(CONTAINER_BACKDROP_START > 0.06f)
        assertTrue(CONTAINER_BACKDROP_START < GEOM_SHARE)
    }

    @Test
    fun `counter scale cancels the non-uniform squash of the container`() {
        // 外层为了起点与卡片逐像素重合必须非等比；内容跟着压会被拉成扁条，
        // 所以内层按 1/s 反向补偿，两层复合后应回到 1:1。
        //
        // 卡片 850×300 / 屏 1000×2000：宽比 0.85（补偿 1.18，在预算内），
        // 高比 0.15（理论上要补 6.7 倍，超出渲染预算，被夹到
        // CONTENT_COUNTER_SCALE_MAX）。所以宽方向必须精确抵消，
        // 高方向只能到预算上限。
        val card = Rect(75f, 900f, 925f, 1200f)
        val reach = containerStartReach(card, 1000f, 2000f)
        val counter = containerContentCounterScale(reach, geom = 0f)
        assertEquals(1f, reach.scaleX * counter.scaleX, 0.01f)
        assertEquals(CONTENT_COUNTER_SCALE_MAX, counter.scaleY, 0.0001f)
        // 形变结束时外层已经是 1:1，补偿必须跟着回到 1:1
        val settled = containerContentCounterScale(reach, geom = 1f)
        assertEquals(1f, settled.scaleX, 0.0001f)
        assertEquals(1f, settled.scaleY, 0.0001f)
    }

    @Test
    fun `counter scale stays under the render budget`() {
        // 极扁的卡片（高比 0.06）理论上要补 16 倍，离屏渲染扛不住，
        // 所以封顶在 CONTENT_COUNTER_SCALE_MAX。
        val reach = containerStartReach(Rect(0f, 0f, 60f, 60f), 1000f, 2000f)
        val counter = containerContentCounterScale(reach, geom = 0f)
        assertTrue(counter.scaleX <= CONTENT_COUNTER_SCALE_MAX + 0.0001f)
        assertTrue(counter.scaleY <= CONTENT_COUNTER_SCALE_MAX + 0.0001f)
    }

    @Test
    fun `tap point is converted to a rect centered on the finger`() {
        val tap = SgTapPoint(
            inWindow = androidx.compose.ui.geometry.Offset(500f, 600f),
            onScreen = androidx.compose.ui.geometry.Offset(500f, 600f),
            atMillis = 0L
        )
        val rect = tap.rectAround(size = androidx.compose.ui.unit.Dp(48f), density = Density(2f))
        assertEquals(500f, rect.center.x, 0.0001f)
        assertEquals(600f, rect.center.y, 0.0001f)
        assertEquals(48f * 2f, rect.width, 0.0001f)
        assertEquals(48f * 2f, rect.height, 0.0001f)
    }
}
