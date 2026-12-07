package com.mt.pronto.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/* ================================================================== */
/* 页面顶栏（HyperOS 排版骨架）                                         */
/* ================================================================== */

/**
 * 统一页面顶栏：返回圆钮 + 大标题 / 副标题 + 右侧动作。
 *
 * HyperOS 排版约定（全应用唯一顶栏入口，替代各页手写的 Row）：
 * - 水平留白 = [SgSpacing.screenHorizontal]（20dp），标题与页面内容同一条网格线；
 * - 垂直留白 = [SgSpacing.headerVertical]（8dp），40dp 圆钮合成 56dp 工具栏节奏；
 * - 返回钮与标题间距 [SgSpacing.headerGap]（12dp），标题与动作间距 [SgSpacing.headerActionGap]（8dp）；
 * - 子页标题 [SgTextRole.TitleLarge] + [SgTextRole.Label] 副标题（三级色），
 *   根页面（记忆 / 分组 / 提醒）传 [SgTextRole.TitleXLarge] 走大标题。
 *
 * 表面样式由本文件的两个圆钮负责：40dp 圆形玻璃（真实采样 + 折射 + 顶部内高光），
 * 采样源走 [LocalSgPageBackdrop]（由页面提供真实背景层），无背景层的页面回落到合成底色。
 *
 * @param title 顶栏标题
 * @param subtitle 副标题，null 不占行
 * @param onBack 传入则左侧渲染 40dp 返回圆钮；根页面传 null
 * @param titleIcon 标题左侧的小图标（如隐私页锁标），null 不渲染
 * @param actions 右侧动作区，null 时不占位
 */
@Composable
fun SgPageHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    titleRole: SgTextRole = SgTextRole.TitleLarge,
    titleIcon: ImageVector? = null,
    actions: (@Composable RowScope.() -> Unit)? = null
) {
    val colors = LocalSgColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = SgSpacing.screenHorizontal,
                vertical = SgSpacing.headerVertical
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            SgPageBackButton(onClick = onBack)
            Spacer(Modifier.width(SgSpacing.headerGap))
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (titleIcon != null) {
                    SgIcon(titleIcon, null, tint = colors.onSurface, size = 18.dp)
                    Spacer(Modifier.width(SgSpacing.sm))
                }
                SgText(
                    text = title,
                    role = titleRole,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (subtitle != null) {
                SgText(
                    text = subtitle,
                    role = SgTextRole.Label,
                    color = colors.onSurfaceTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (actions != null) {
            Spacer(Modifier.width(SgSpacing.headerActionGap))
            Row(
                horizontalArrangement = Arrangement.spacedBy(SgSpacing.headerActionGap),
                verticalAlignment = Alignment.CenterVertically
            ) {
                actions()
            }
        }
    }
}

/**
 * 顶栏返回圆钮：40dp 圆形玻璃 + 20dp 图标。
 * 全应用返回入口统一走这里，替代各页手写的 40dp Box。
 *
 * 玻璃而不是实色底：顶栏常常压在壁纸 / 滚动内容上，实色圆片会读成一块灰饼；
 * 玻璃采样背后真实像素，滚动时圆钮里的背景跟着动，才有悬浮感。
 */
@Composable
fun SgPageBackButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "返回"
) {
    val colors = LocalSgColors.current
    Box(
        modifier = modifier
            .size(SgSpacing.headerButton)
            .glassConvex(shape = SgShape.full, elevation = 6.dp)
            .sgInteractive(shape = SgShape.full, semanticRole = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        SgIcon(SgIcons.ArrowBack, contentDescription, tint = colors.onSurface, size = 20.dp)
    }
}

/**
 * 顶栏动作圆钮：与 [SgPageBackButton] 同尺寸同玻璃表面，仅图标不同。
 * 各页顶栏右侧的搜索 / 历史 / 更多等入口统一走这里。
 * [tint] 默认主文字色；破坏性入口可传 danger。
 */
@Composable
fun SgHeaderActionButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color? = null
) {
    val colors = LocalSgColors.current
    Box(
        modifier = modifier
            .size(SgSpacing.headerButton)
            .glassConvex(shape = SgShape.full, elevation = 6.dp)
            .sgInteractive(shape = SgShape.full, semanticRole = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        SgIcon(icon, contentDescription, tint = tint ?: colors.onSurface, size = 20.dp)
    }
}
