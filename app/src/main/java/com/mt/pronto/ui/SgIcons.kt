package com.mt.pronto.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * 拾光自绘图标库（HyperOS / MIUI 风格）。
 *
 * 统一规格：
 * - 24×24 网格，主体收在 4–20 的视觉盒内；
 * - 1.8px 描边、圆角端点 / 圆角连接，无填充（`MoreHoriz` 等点状图标除外）；
 * - 只用单色黑绘制，最终由 [SgIcon] 的 `ColorFilter.tint` 着色；
 * - 语义与 Material Icons 一一对应，便于全应用替换。
 */
object SgIcons {

    /* ── 基础操作 ── */

    val Add: ImageVector = lineIcon("SgAdd") {
        moveTo(12f, 5f); lineTo(12f, 19f)
        moveTo(5f, 12f); lineTo(19f, 12f)
    }

    val Close: ImageVector = lineIcon("SgClose") {
        moveTo(6.5f, 6.5f); lineTo(17.5f, 17.5f)
        moveTo(17.5f, 6.5f); lineTo(6.5f, 17.5f)
    }

    /** 生日蛋糕：底座 + 三根蜡烛 + 火苗。 */
    val Cake: ImageVector = lineIcon("SgCake") {
        // 蛋糕主体
        roundRect(4.5f, 11f, 19.5f, 18.5f, 1.6f)
        // 分层奶油线
        moveTo(4.5f, 14.6f); lineTo(19.5f, 14.6f)
        // 底托盘
        moveTo(3f, 20f); lineTo(21f, 20f)
        // 三根蜡烛
        moveTo(8.5f, 7.2f); lineTo(8.5f, 11f)
        moveTo(12f, 6.4f); lineTo(12f, 11f)
        moveTo(15.5f, 7.2f); lineTo(15.5f, 11f)
        // 火苗（三簇水滴形）
        moveTo(8.5f, 4.1f); quadTo(10f, 5.6f, 8.5f, 7.1f); quadTo(7f, 5.6f, 8.5f, 4.1f)
        moveTo(12f, 3.3f); quadTo(13.5f, 4.8f, 12f, 6.3f); quadTo(10.5f, 4.8f, 12f, 3.3f)
        moveTo(15.5f, 4.1f); quadTo(17f, 5.6f, 15.5f, 7.1f); quadTo(14f, 5.6f, 15.5f, 4.1f)
    }

    val Check: ImageVector = lineIcon("SgCheck") {
        moveTo(4.5f, 12.5f); lineTo(9f, 17f); lineTo(19.5f, 6.5f)
    }

    val DoneAll: ImageVector = lineIcon("SgDoneAll") {
        moveTo(2.8f, 12.5f); lineTo(6.6f, 16.3f); lineTo(13.3f, 9.5f)
        moveTo(9.3f, 16.8f); lineTo(10.8f, 18.3f); lineTo(20.3f, 8.8f)
    }

    val Search: ImageVector = lineIcon("SgSearch") {
        circle(10.8f, 10.8f, 6.3f)
        moveTo(15.4f, 15.4f); lineTo(20f, 20f)
    }

    val MoreHoriz: ImageVector = filledIcon("SgMoreHoriz") {
        circle(5.5f, 12f, 1.7f)
        circle(12f, 12f, 1.7f)
        circle(18.5f, 12f, 1.7f)
    }

    val ChevronRight: ImageVector = lineIcon("SgChevronRight") {
        moveTo(9.5f, 5.5f); lineTo(16f, 12f); lineTo(9.5f, 18.5f)
    }

    val ChevronDown: ImageVector = lineIcon("SgChevronDown") {
        moveTo(5.5f, 9.5f); lineTo(12f, 16f); lineTo(18.5f, 9.5f)
    }

    val ArrowBack: ImageVector = lineIcon("SgArrowBack") {
        moveTo(19.5f, 12f); lineTo(4.5f, 12f)
        moveTo(10.5f, 6f); lineTo(4.5f, 12f); lineTo(10.5f, 18f)
    }

    val ArrowDownward: ImageVector = lineIcon("SgArrowDownward") {
        moveTo(12f, 4.5f); lineTo(12f, 19.5f)
        moveTo(6.5f, 14f); lineTo(12f, 19.5f); lineTo(17.5f, 14f)
    }

    val ArrowUpward: ImageVector = lineIcon("SgArrowUpward") {
        moveTo(12f, 19.5f); lineTo(12f, 4.5f)
        moveTo(6.5f, 10f); lineTo(12f, 4.5f); lineTo(17.5f, 10f)
    }

    /** 相机：机身 + 顶部取景凸起 + 镜头。 */
    val Camera: ImageVector = lineIcon("SgCamera") {
        moveTo(3.5f, 8.6f)
        quadTo(3.5f, 6.6f, 5.5f, 6.6f)
        lineTo(7.6f, 6.6f)
        lineTo(8.9f, 4.6f)
        lineTo(15.1f, 4.6f)
        lineTo(16.4f, 6.6f)
        lineTo(18.5f, 6.6f)
        quadTo(20.5f, 6.6f, 20.5f, 8.6f)
        lineTo(20.5f, 17.4f)
        quadTo(20.5f, 19.4f, 18.5f, 19.4f)
        lineTo(5.5f, 19.4f)
        quadTo(3.5f, 19.4f, 3.5f, 17.4f)
        close()
        circle(12f, 13f, 3.4f)
    }

    val Send: ImageVector = lineIcon("SgSend") {
        moveTo(21f, 3f)
        lineTo(3f, 10.4f)
        lineTo(9.8f, 13f)
        lineTo(12.8f, 21f)
        close()
        moveTo(9.8f, 13f); lineTo(21f, 3f)
    }

    /* ── 内容 / 记忆 ── */

    val Description: ImageVector = lineIcon("SgDescription") {
        moveTo(6.5f, 3.5f); lineTo(13.5f, 3.5f); lineTo(19f, 9f); lineTo(19f, 19.5f)
        quadTo(19f, 21.2f, 17.3f, 21.2f)
        lineTo(6.7f, 21.2f)
        quadTo(5f, 21.2f, 5f, 19.5f)
        lineTo(5f, 5.2f)
        quadTo(5f, 3.5f, 6.5f, 3.5f)
        moveTo(13.5f, 3.5f); lineTo(13.5f, 9f); lineTo(19f, 9f)
        moveTo(8.5f, 13f); lineTo(14.5f, 13f)
        moveTo(8.5f, 16.5f); lineTo(12.5f, 16.5f)
    }

    val Folder: ImageVector = lineIcon("SgFolder") {
        moveTo(3.5f, 7.5f)
        quadTo(3.5f, 4.5f, 6.5f, 4.5f)
        lineTo(9.7f, 4.5f)
        lineTo(11.7f, 7f)
        lineTo(17.5f, 7f)
        quadTo(20.5f, 7f, 20.5f, 10f)
        lineTo(20.5f, 17f)
        quadTo(20.5f, 20f, 17.5f, 20f)
        lineTo(6.5f, 20f)
        quadTo(3.5f, 20f, 3.5f, 17f)
        close()
    }

    val Label: ImageVector = lineIcon("SgLabel") {
        moveTo(4f, 6.2f)
        quadTo(4f, 4f, 6.2f, 4f)
        lineTo(11.5f, 4f)
        lineTo(20.5f, 12f)
        lineTo(12f, 20.5f)
        lineTo(3.5f, 12f)
        close()
        circle(7.6f, 7.8f, 1f)
    }

    val ContentPaste: ImageVector = lineIcon("SgContentPaste") {
        roundRect(5f, 4.5f, 19f, 20.5f, 3f)
        moveTo(9f, 4.5f); lineTo(9f, 2.8f); lineTo(15f, 2.8f); lineTo(15f, 4.5f)
        moveTo(8.5f, 10.5f); lineTo(15.5f, 10.5f)
        moveTo(8.5f, 14f); lineTo(15.5f, 14f)
        moveTo(8.5f, 17.5f); lineTo(13f, 17.5f)
    }

    val Edit: ImageVector = lineIcon("SgEdit") {
        moveTo(4.5f, 19.5f)
        lineTo(5.5f, 15.5f)
        lineTo(16f, 5f)
        quadTo(17.1f, 3.9f, 18.2f, 5f)
        quadTo(19.3f, 6.1f, 18.2f, 7.2f)
        lineTo(7.7f, 17.7f)
        close()
        moveTo(14f, 7.5f); lineTo(17f, 10.5f)
    }

    val Share: ImageVector = lineIcon("SgShare") {
        moveTo(12f, 15.5f); lineTo(12f, 4.5f)
        moveTo(8f, 8.5f); lineTo(12f, 4.5f); lineTo(16f, 8.5f)
        moveTo(5f, 13.5f); lineTo(5f, 18.5f)
        quadTo(5f, 20f, 6.5f, 20f)
        lineTo(17.5f, 20f)
        quadTo(19f, 20f, 19f, 18.5f)
        lineTo(19f, 13.5f)
    }

    val DeleteOutline: ImageVector = lineIcon("SgDeleteOutline") {
        moveTo(4.5f, 6.5f); lineTo(19.5f, 6.5f)
        moveTo(9.5f, 6.5f); lineTo(9.5f, 4.2f); lineTo(14.5f, 4.2f); lineTo(14.5f, 6.5f)
        moveTo(6.5f, 6.5f); lineTo(7.4f, 18.8f)
        quadTo(7.5f, 20.5f, 9.2f, 20.5f)
        lineTo(14.8f, 20.5f)
        quadTo(16.5f, 20.5f, 16.6f, 18.8f)
        lineTo(17.5f, 6.5f)
        moveTo(10f, 10.5f); lineTo(10f, 16.5f)
        moveTo(14f, 10.5f); lineTo(14f, 16.5f)
    }

    val Archive: ImageVector = lineIcon("SgArchive") {
        roundRect(3.5f, 4.5f, 20.5f, 9.5f, 2f)
        moveTo(5.5f, 9.5f); lineTo(5.5f, 18.2f)
        quadTo(5.5f, 20.5f, 7.8f, 20.5f)
        lineTo(16.2f, 20.5f)
        quadTo(18.5f, 20.5f, 18.5f, 18.2f)
        lineTo(18.5f, 9.5f)
        moveTo(9.5f, 13f); lineTo(14.5f, 13f)
    }

    val Lock: ImageVector = lineIcon("SgLock") {
        roundRect(4.8f, 10f, 19.2f, 20.2f, 3.2f)
        moveTo(8.2f, 10f); lineTo(8.2f, 7.4f)
        quadTo(8.2f, 3.6f, 12f, 3.6f)
        quadTo(15.8f, 3.6f, 15.8f, 7.4f)
        lineTo(15.8f, 10f)
        circle(12f, 14.2f, 1.1f)
        moveTo(12f, 15.3f); lineTo(12f, 17f)
    }

    /* ── 提醒 / 时间 ── */

    val Alarm: ImageVector = lineIcon("SgAlarm") {
        circle(12f, 13f, 6.4f)
        moveTo(12f, 9.6f); lineTo(12f, 13.2f); lineTo(14.8f, 15f)
        moveTo(5.4f, 6.2f); lineTo(3.9f, 4.7f)
        moveTo(18.6f, 6.2f); lineTo(20.1f, 4.7f)
        moveTo(8.8f, 20.4f); lineTo(7.3f, 21.9f)
        moveTo(15.2f, 20.4f); lineTo(16.7f, 21.9f)
    }

    val NotificationsActive: ImageVector = lineIcon("SgNotificationsActive") {
        moveTo(12f, 3.8f)
        quadTo(6.8f, 3.8f, 6.8f, 9f)
        lineTo(6.8f, 12.6f)
        lineTo(5f, 16.2f)
        lineTo(19f, 16.2f)
        lineTo(17.2f, 12.6f)
        lineTo(17.2f, 9f)
        quadTo(17.2f, 3.8f, 12f, 3.8f)
        close()
        moveTo(9.6f, 19f)
        quadTo(10.2f, 20.6f, 12f, 20.6f)
        quadTo(13.8f, 20.6f, 14.4f, 19f)
        moveTo(3.8f, 8.2f)
        quadTo(4.4f, 5.6f, 6.2f, 3.8f)
        moveTo(20.2f, 8.2f)
        quadTo(19.6f, 5.6f, 17.8f, 3.8f)
    }

    val History: ImageVector = lineIcon("SgHistory") {
        circle(12f, 12.5f, 7.6f)
        moveTo(12f, 8.5f); lineTo(12f, 12.7f); lineTo(15f, 14.5f)
    }

    val Today: ImageVector = lineIcon("SgToday") {
        roundRect(3.5f, 5.5f, 20.5f, 20f, 3f)
        moveTo(3.5f, 9.5f); lineTo(20.5f, 9.5f)
        moveTo(8f, 3f); lineTo(8f, 7.5f)
        moveTo(16f, 3f); lineTo(16f, 7.5f)
        circle(12f, 14.8f, 2.1f)
    }

    val EventNote: ImageVector = lineIcon("SgEventNote") {
        roundRect(3.5f, 5.5f, 20.5f, 20f, 3f)
        moveTo(3.5f, 9.5f); lineTo(20.5f, 9.5f)
        moveTo(8f, 3f); lineTo(8f, 7.5f)
        moveTo(16f, 3f); lineTo(16f, 7.5f)
        moveTo(7.5f, 13.5f); lineTo(11.5f, 13.5f)
        moveTo(7.5f, 17f); lineTo(13.5f, 17f)
    }

    val Refresh: ImageVector = lineIcon("SgRefresh") {
        circle(12f, 12f, 7.4f)
        moveTo(15.2f, 4.8f); lineTo(19.2f, 6.4f); lineTo(17.6f, 10.4f)
    }

    /* ── 视觉 / 状态 ── */

    val AutoAwesome: ImageVector = lineIcon("SgAutoAwesome") {
        moveTo(11f, 3.5f)
        curveTo(11.7f, 7.2f, 14.3f, 9.8f, 18f, 10.5f)
        curveTo(14.3f, 11.2f, 11.7f, 13.8f, 11f, 17.5f)
        curveTo(10.3f, 13.8f, 7.7f, 11.2f, 4f, 10.5f)
        curveTo(7.7f, 9.8f, 10.3f, 7.2f, 11f, 3.5f)
        close()
        moveTo(17.6f, 14.6f)
        curveTo(17.9f, 16.2f, 18.8f, 17.1f, 20.4f, 17.4f)
        curveTo(18.8f, 17.7f, 17.9f, 18.6f, 17.6f, 20.2f)
        curveTo(17.3f, 18.6f, 16.4f, 17.7f, 14.8f, 17.4f)
        curveTo(16.4f, 17.1f, 17.3f, 16.2f, 17.6f, 14.6f)
        close()
    }

    val Bolt: ImageVector = lineIcon("SgBolt") {
        moveTo(13.2f, 3f)
        lineTo(5.5f, 13.2f)
        lineTo(10.9f, 13.2f)
        lineTo(10.8f, 21f)
        lineTo(18.5f, 10.8f)
        lineTo(13.1f, 10.8f)
        close()
    }

    val Visibility: ImageVector = lineIcon("SgVisibility") {
        moveTo(2.8f, 12f)
        curveTo(5.1f, 8.4f, 8.3f, 6.6f, 12f, 6.6f)
        curveTo(15.7f, 6.6f, 18.9f, 8.4f, 21.2f, 12f)
        curveTo(18.9f, 15.6f, 15.7f, 17.4f, 12f, 17.4f)
        curveTo(8.3f, 17.4f, 5.1f, 15.6f, 2.8f, 12f)
        close()
        circle(12f, 12f, 2.7f)
    }

    val VisibilityOff: ImageVector = lineIcon("SgVisibilityOff") {
        moveTo(2.8f, 12f)
        curveTo(5.1f, 8.4f, 8.3f, 6.6f, 12f, 6.6f)
        curveTo(15.7f, 6.6f, 18.9f, 8.4f, 21.2f, 12f)
        curveTo(18.9f, 15.6f, 15.7f, 17.4f, 12f, 17.4f)
        curveTo(8.3f, 17.4f, 5.1f, 15.6f, 2.8f, 12f)
        close()
        circle(12f, 12f, 2.7f)
        moveTo(4f, 4f); lineTo(20f, 20f)
    }

    val AddPhotoAlternate: ImageVector = lineIcon("SgAddPhotoAlternate") {
        roundRect(3.5f, 4.5f, 16.5f, 19.5f, 3f)
        moveTo(5.5f, 16.5f)
        lineTo(9.5f, 12.5f)
        lineTo(12f, 15f)
        lineTo(14.5f, 12.5f)
        lineTo(18f, 16f)
        circle(8.2f, 8.6f, 1.4f)
        moveTo(19.5f, 3f); lineTo(19.5f, 9f)
        moveTo(16.5f, 6f); lineTo(22.5f, 6f)
    }

    val Image: ImageVector = lineIcon("SgImage") {
        roundRect(3.5f, 4.5f, 20.5f, 19.5f, 3f)
        moveTo(5.5f, 16.5f)
        lineTo(9.5f, 12.5f)
        lineTo(12f, 15f)
        lineTo(14.5f, 12.5f)
        lineTo(18.5f, 16.5f)
        circle(8.2f, 8.6f, 1.4f)
    }

    /* ── 设置 / 布局 ── */

    val Settings: ImageVector = lineIcon("SgSettings") {
        circle(12f, 12f, 6.3f)
        circle(12f, 12f, 2.6f)
        moveTo(12f, 2.8f); lineTo(12f, 5.5f)
        moveTo(12f, 18.5f); lineTo(12f, 21.2f)
        moveTo(2.8f, 12f); lineTo(5.5f, 12f)
        moveTo(18.5f, 12f); lineTo(21.2f, 12f)
        // 对角线上的 4 个齿也从外圈向外，避免看起来像太阳
        moveTo(7.55f, 7.55f); lineTo(6.1f, 6.1f)
        moveTo(16.45f, 16.45f); lineTo(17.9f, 17.9f)
        moveTo(16.45f, 7.55f); lineTo(17.9f, 6.1f)
        moveTo(7.55f, 16.45f); lineTo(6.1f, 17.9f)
    }

    val Tune: ImageVector = lineIcon("SgTune") {
        moveTo(4f, 7f); lineTo(12.5f, 7f)
        moveTo(15.5f, 7f); lineTo(20f, 7f)
        circle(14f, 7f, 1.8f)
        moveTo(4f, 12f); lineTo(6.5f, 12f)
        moveTo(9.5f, 12f); lineTo(20f, 12f)
        circle(8f, 12f, 1.8f)
        moveTo(4f, 17f); lineTo(12.5f, 17f)
        moveTo(15.5f, 17f); lineTo(20f, 17f)
        circle(14f, 17f, 1.8f)
    }

    val GridView: ImageVector = lineIcon("SgGridView") {
        roundRect(4f, 4f, 10.5f, 10.5f, 2f)
        roundRect(13.5f, 4f, 20f, 10.5f, 2f)
        roundRect(4f, 13.5f, 10.5f, 20f, 2f)
        roundRect(13.5f, 13.5f, 20f, 20f, 2f)
    }

    val ViewAgenda: ImageVector = lineIcon("SgViewAgenda") {
        roundRect(4f, 5f, 20f, 9f, 2f)
        roundRect(4f, 10.5f, 20f, 14.5f, 2f)
        roundRect(4f, 16f, 20f, 20f, 2f)
    }

    val CheckCircle: ImageVector = lineIcon("SgCheckCircle") {
        circle(12f, 12f, 8.2f)
        moveTo(8f, 12.2f); lineTo(10.8f, 15f); lineTo(16f, 9.5f)
    }

    val Circle: ImageVector = lineIcon("SgCircle") {
        circle(12f, 12f, 8.2f)
    }

    val Info: ImageVector = lineIcon("SgInfo") {
        circle(12f, 12f, 8.2f)
        moveTo(12f, 11f); lineTo(12f, 16.5f)
        moveTo(12f, 7.5f); lineTo(12f, 7.51f)
    }

    val ErrorOutline: ImageVector = lineIcon("SgErrorOutline") {
        circle(12f, 12f, 8.2f)
        moveTo(12f, 7.5f); lineTo(12f, 13f)
        moveTo(12f, 16.5f); lineTo(12f, 16.51f)
    }
}

/* ================================================================== */
/* 绘制工具                                                            */
/* ================================================================== */

/** 1.8px 描边、圆角端点与连接的单色图标。 */
private fun lineIcon(name: String, block: PathBuilder.() -> Unit): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block
        )
    }.build()

/** 点状图标（MoreHoriz 等）。 */
private fun filledIcon(name: String, block: PathBuilder.() -> Unit): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = SolidColor(Color.Black),
            pathBuilder = block
        )
    }.build()

/** 四次贝塞尔逼近正圆。 */
private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
    val k = r * 0.5522848f
    moveTo(cx, cy - r)
    curveTo(cx + k, cy - r, cx + r, cy - k, cx + r, cy)
    curveTo(cx + r, cy + k, cx + k, cy + r, cx, cy + r)
    curveTo(cx - k, cy + r, cx - r, cy + k, cx - r, cy)
    curveTo(cx - r, cy - k, cx - k, cy - r, cx, cy - r)
    close()
}

/** 圆角矩形。 */
private fun PathBuilder.roundRect(left: Float, top: Float, right: Float, bottom: Float, radius: Float) {
    val r = radius.coerceAtMost(minOf(right - left, bottom - top) / 2f)
    moveTo(left + r, top)
    lineTo(right - r, top)
    quadTo(right, top, right, top + r)
    lineTo(right, bottom - r)
    quadTo(right, bottom, right - r, bottom)
    lineTo(left + r, bottom)
    quadTo(left, bottom, left, bottom - r)
    lineTo(left, top + r)
    quadTo(left, top, left + r, top)
    close()
}
