package com.mt.pronto.ui.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mt.pronto.data.db.MemoryEntity
import com.mt.pronto.ui.DangerButton
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.SecondaryButton
import com.mt.pronto.ui.SgIcon
import com.mt.pronto.ui.SgIcons
import com.mt.pronto.ui.SgShape
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextRole

/**
 * 长按记忆卡片后的删除确认：与应用内其他弹层一致的底部圆角面板。
 * 删除只移入回收站，保留 30 天；首页删除后仍会出现 5 秒撤销条。
 */
@Composable
fun MemoryDeleteSheet(
    memory: MemoryEntity?,
    onDismiss: () -> Unit,
    onDelete: (MemoryEntity) -> Unit
) {
    val target = memory ?: return
    val colors = LocalSgColors.current
    val title = target.title.ifBlank {
        target.content.lineSequence().firstOrNull { it.isNotBlank() } ?: "这条记忆"
    }

    SgBottomSheet(onDismiss = onDismiss) { dismiss ->
        SheetHeader("删除这条记忆", onClose = dismiss)
        Column(Modifier.padding(horizontal = 20.dp)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceVariant, SgShape.large)
                    .padding(14.dp)
            ) {
                SgText(
                    title,
                    role = SgTextRole.BodyLarge,
                    color = colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (target.content.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    SgText(
                        target.content,
                        role = SgTextRole.Body,
                        color = colors.onSurfaceSecondary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (target.tags.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    SgText(
                        target.tags.joinToString(" · "),
                        role = SgTextRole.Label,
                        color = colors.onSurfaceSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                SgIcon(
                    SgIcons.History,
                    null,
                    tint = colors.onSurfaceTertiary,
                    size = 15.dp
                )
                Spacer(Modifier.width(6.dp))
                SgText(
                    "删除后会进入回收站，30 天内可恢复",
                    role = SgTextRole.Label,
                    color = colors.onSurfaceTertiary
                )
            }

            Spacer(Modifier.height(16.dp))
            DangerButton(
                text = "删除到回收站",
                onClick = { onDelete(target) },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            SecondaryButton(
                text = "取消",
                onClick = dismiss,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}
