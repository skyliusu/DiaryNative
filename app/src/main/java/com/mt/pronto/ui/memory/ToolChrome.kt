package com.mt.pronto.ui.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mt.pronto.ui.LocalSgColors
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.CardColors
import com.mt.pronto.ui.SgIcon
import com.mt.pronto.ui.SgIcons
import com.mt.pronto.ui.SgShape
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.SuperellipseShape
import com.mt.pronto.ui.glassConvex
import com.mt.pronto.ui.glassConcave
import com.mt.pronto.ui.sgInteractive
import com.mt.pronto.ui.sgSkeuSurface
import com.mt.pronto.ui.sgSurface

/* ================================================================== */
/* 工具箱公共骨架与组件（6 个子页共用，与记忆页同一套视觉语言）          */
/* ================================================================== */

/** 工具箱卡片：比设置卡更圆（24dp 超椭圆），与新建记忆 / 详情弹层同源。 */
internal val ToolCardShape: Shape = SuperellipseShape(24.dp)

/** 卡片内的小图标容器（40dp 圆角方块）。 */
internal val ToolBadgeShape: Shape = SuperellipseShape(13.dp)

/** 工具箱卡片容器：玻璃底 + 发丝描边，可按需整卡点击。 */
@Composable
internal fun ToolCard(
    modifier: Modifier = Modifier,
    padding: Dp = 16.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalSgColors.current
    MiuixCard(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier.sgInteractive(
                        shape = ToolCardShape,
                        semanticRole = Role.Button,
                        onClick = onClick
                    )
                } else {
                    Modifier
                }
            ),
        cornerRadius = 24.dp,
        colors = remember(colors) {
            CardColors(color = colors.surface, contentColor = colors.onSurface)
        },
        insideMargin = PaddingValues(padding),
        content = content,
    )
}

/** 卡片内图标容器：悬浮拟物（白面 + 柔和外投影 + 顶部高光）。 */
@Composable
internal fun ToolIconBadge(
    icon: ImageVector,
    contentDescription: String? = null,
    size: Dp = 40.dp,
    iconSize: Dp = 20.dp,
    background: Color? = null,
    tint: Color? = null
) {
    val colors = LocalSgColors.current
    val shape = SuperellipseShape(size / 2.6f)
    Box(
        Modifier
            .size(size)
            .then(
                if (background != null) {
                    Modifier.clip(shape).glassConvex(shape = shape, elevation = 4.dp, bgColor = background)
                } else {
                    Modifier.sgSkeuSurface(shape = shape, elevation = 4.dp)
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        SgIcon(icon, contentDescription, tint = tint ?: colors.onSurface, size = iconSize)
    }
}

/** 小节标题：卡片外的灰色小字。 */
@Composable
internal fun ToolSectionLabel(text: String, modifier: Modifier = Modifier) {
    val colors = LocalSgColors.current
    SgText(
        text,
        role = SgTextRole.Label,
        color = colors.onSurfaceTertiary,
        modifier = modifier.padding(start = 4.dp, bottom = 8.dp)
    )
}

/** 卡片内分隔线（左侧让出图标宽度）。 */
@Composable
internal fun ToolDivider(startPadding: Dp = 16.dp) {
    val colors = LocalSgColors.current
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = startPadding)
            .height(1.dp)
            .background(colors.hairline)
    )
}

/** 两列网格里的功能磁贴：图标 + 标题 + 两行说明。 */
@Composable
internal fun ToolTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = LocalSgColors.current
    Column(
        modifier = modifier
            .height(152.dp)
            .glassConvex(shape = ToolCardShape)
            .sgInteractive(shape = ToolCardShape, semanticRole = Role.Button, onClick = onClick)
            .padding(14.dp)
    ) {
        ToolIconBadge(icon)
        Spacer(Modifier.weight(1f))
        SgText(
            title,
            role = SgTextRole.BodyLarge,
            color = colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(3.dp))
        SgText(
            subtitle,
            role = SgTextRole.Label,
            color = colors.onSurfaceSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 说明卡：图标 + 标题 + 说明，用于工具页顶部的使用提示。 */
@Composable
internal fun ToolInfoCard(
    title: String,
    description: String,
    icon: ImageVector = SgIcons.Info
) {
    val colors = LocalSgColors.current
    ToolCard(padding = 14.dp) {
        Row(verticalAlignment = Alignment.Top) {
            ToolIconBadge(icon, size = 34.dp, iconSize = 17.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                SgText(title, role = SgTextRole.Body, color = colors.onSurface)
                Spacer(Modifier.height(3.dp))
                SgText(
                    description,
                    role = SgTextRole.Label,
                    color = colors.onSurfaceSecondary
                )
            }
        }
    }
}

/** 选择胶囊：选中 = 深色实底 + 反白文字。 */
@Composable
internal fun ToolChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true
) {
    val colors = LocalSgColors.current
    val fg = when {
        selected -> colors.surface
        enabled -> colors.onSurfaceSecondary
        else -> colors.onSurfaceTertiary
    }
    Row(
        modifier = modifier
            .heightIn(min = 38.dp)
            .clip(SgShape.pill)
            .then(
                if (selected) {
                    Modifier.glassConcave(
                        shape = SgShape.pill,
                        elevation = 3.dp,
                        bgColor = colors.onSurface
                    )
                } else {
                    Modifier.sgSurface(shape = SgShape.pill, elevation = 3.dp)
                }
            )
            .border(1.dp, if (selected) Color.Transparent else colors.hairline, SgShape.pill)
            .sgInteractive(
                enabled = enabled,
                shape = SgShape.pill,
                semanticRole = null,
                onClick = onClick
            )
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            SgIcon(icon, null, tint = if (selected) fg else colors.onSurfaceSecondary, size = 15.dp)
            Spacer(Modifier.width(5.dp))
        }
        SgText(text, role = SgTextRole.Label, color = fg)
    }
}

/** 数据指标：大号强调数字 + 灰色说明。 */
@Composable
internal fun ToolMetric(value: String, label: String, modifier: Modifier = Modifier) {
    val colors = LocalSgColors.current
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        SgText(value, role = SgTextRole.TitleXLarge, color = colors.onSurface)
        Spacer(Modifier.height(2.dp))
        SgText(label, role = SgTextRole.Label, color = colors.onSurfaceTertiary)
    }
}
