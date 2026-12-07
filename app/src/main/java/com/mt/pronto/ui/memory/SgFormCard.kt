package com.mt.pronto.ui.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.SgShape
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.SuperellipseShape
import com.mt.pronto.ui.sgInteractive

/**
 * HyperOS 风格表单卡：实心 surface + 24dp 超椭圆，外面一圈发丝描边把它「框」起来，
 * 卡内用 [SgFormSeparator] 分段、[SgFormBlock] 起小标题。
 *
 * 这套语言先在「记生日」弹层里定下来，AI 助手页与检索范围弹层复用同一套，
 * 保证跨页面的卡片粗细、圆角、描边完全一致。
 */
@Composable
fun SgFormCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalSgColors.current
    val shape = SuperellipseShape(28.dp)
    Column(
        modifier
            .fillMaxWidth()
            .background(colors.cardSurface, shape)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) { content() }
}

/** 卡片里的一段：小标题 + 内容，标题随卡片一起缩进。 */
@Composable
fun SgFormBlock(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalSgColors.current
    Column(Modifier.fillMaxWidth()) {
        SgText(title, role = SgTextRole.Label, color = colors.onSurfaceTertiary)
        Spacer(Modifier.height(10.dp))
        content()
    }
}

/** 段与段之间的发丝分隔线，上下各留 14dp 呼吸。 */
@Composable
fun SgFormSeparator() {
    val colors = LocalSgColors.current
    Spacer(Modifier.height(14.dp))
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(colors.hairline.copy(alpha = 0.6f))
    )
    Spacer(Modifier.height(14.dp))
}

/** 卡内两行之间的细分隔线（比 [SgFormSeparator] 更轻、更贴行）。 */
@Composable
fun SgFormRowDivider() {
    val colors = LocalSgColors.current
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(colors.hairline.copy(alpha = 0.5f))
    )
}

/** HyperOS 分段控件：胶囊容器 + 选中段强调色。 */
@Composable
fun SgFormSegmented(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    val colors = LocalSgColors.current
    val segmentShape = SuperellipseShape(16.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceVariant, SuperellipseShape(22.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .then(if (selected) Modifier.background(colors.cardSurface, segmentShape) else Modifier)
                    .sgInteractive(
                        shape = segmentShape,
                        semanticRole = null,
                        onClick = { onSelect(index) }
                    ),
                contentAlignment = Alignment.Center
            ) {
                SgText(
                    label,
                    role = SgTextRole.BodyLarge,
                    color = if (selected) colors.onSurface else colors.onSurfaceSecondary,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1
                )
            }
        }
    }
}
