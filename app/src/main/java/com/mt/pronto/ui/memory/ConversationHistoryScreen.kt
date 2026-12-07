package com.mt.pronto.ui.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mt.pronto.data.db.MessageEntity
import com.mt.pronto.data.db.SessionEntity
import com.mt.pronto.ui.DeleteConfirmDialog
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.PrimaryButton
import com.mt.pronto.ui.SgCard
import com.mt.pronto.ui.SgHeaderActionButton
import com.mt.pronto.ui.SgIcon
import com.mt.pronto.ui.SgPageHeader
import com.mt.pronto.ui.SgShape
import com.mt.pronto.ui.SgSpinner
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.sgPageContainer
import com.mt.pronto.viewmodel.ConversationCard
import com.mt.pronto.viewmodel.ConversationHistoryViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.mt.pronto.ui.SgIcons

/**
 * 历史对话页：列出 Room 中已保存的会话，支持查看消息、删除、继续对话。
 *
 * 数据来源：`sessions` / `messages`（见 `ConversationHistoryViewModel`）。
 * 入口：对话页顶栏「历史」按钮。
 * 「继续此对话」会把消息载入 `ChatViewModel`，后续消息仍追加到同一会话。
 */
@Composable
fun ConversationHistoryScreen(
    viewModel: ConversationHistoryViewModel,
    onBack: () -> Unit,
    onContinue: (SessionEntity, List<MessageEntity>) -> Unit
) {
    val colors = LocalSgColors.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val detail = state.selected
    var confirmDelete by remember { mutableStateOf(false) }

    Box(
        Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(Modifier.sgPageContainer()) {
            // ── 顶栏：返回（详情时回列表）/ 标题 / 删除（HyperOS 排版骨架）──
            SgPageHeader(
                title = detail?.title?.takeIf { it.isNotBlank() } ?: "历史对话",
                onBack = { if (detail != null) viewModel.closeDetail() else onBack() },
                actions = if (detail == null) null else {
                    {
                        SgHeaderActionButton(
                            icon = SgIcons.DeleteOutline,
                            contentDescription = "删除对话",
                            onClick = { confirmDelete = true },
                            tint = colors.danger
                        )
                    }
                }
            )

            if (detail == null) {
                // ── 列表 ──
                when {
                    state.loading -> Box(Modifier.fillMaxWidth().weight(1f)) { LoadingBlock() }
                    state.cards.isEmpty() -> Box(Modifier.fillMaxWidth().weight(1f)) {
                        CheckEmptyState(
                            title = "暂无历史对话",
                            subtitle = "在对话页点击「保存对话」，会话就会出现在这里"
                        )
                    }
                    else -> LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentPadding = PaddingValues(
                            start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(state.cards, key = { it.session.id }) { card ->
                            SessionCard(card = card) { viewModel.open(card.session) }
                        }
                    }
                }
            } else {
                // ── 详情 ──
                if (state.detailLoading) {
                    Box(Modifier.fillMaxWidth().weight(1f)) { LoadingBlock() }
                } else {
                    if (state.messages.isEmpty()) {
                        Box(Modifier.fillMaxWidth().weight(1f)) {
                            CheckEmptyState(
                                title = "这条对话没有内容",
                                subtitle = "消息可能在保存前就被清理了"
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            contentPadding = PaddingValues(
                                start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(state.messages, key = { it.id }) { message ->
                                HistoryBubble(message)
                            }
                        }
                    }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 12.dp)
                    ) {
                        PrimaryButton(
                            text = "继续此对话",
                            onClick = { onContinue(detail, state.messages) },
                            enabled = state.messages.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }

    // visible 驱动进出场：退场动画期间 detail 可能已清空，文案由 SgDialog 锁定
    DeleteConfirmDialog(
        visible = confirmDelete && detail != null,
        title = "删除对话",
        message = "将删除「${detail?.let { it.title.ifBlank { "对话 #${it.id}" } } ?: ""}」及其全部消息，无法恢复。",
        onConfirm = {
            detail?.let { viewModel.delete(it.id) }
            confirmDelete = false
        },
        onDismiss = { confirmDelete = false }
    )
}

@Composable
private fun LoadingBlock() {
    val colors = LocalSgColors.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        SgSpinner(size = 22.dp, color = colors.onSurfaceSecondary)
    }
}

/** 会话卡片：标题 / 最后一条摘要 / 时间 + 消息数。 */
@Composable
private fun SessionCard(card: ConversationCard, onClick: () -> Unit) {
    val colors = LocalSgColors.current
    val fmt = remember { SimpleDateFormat("M月d日 HH:mm", Locale.getDefault()) }
    SgCard(onClick = onClick, contentPadding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                SgText(
                    text = card.session.title.ifBlank { "对话 #${card.session.id}" },
                    role = SgTextRole.BodyLarge,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (card.preview.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    SgText(
                        text = card.preview,
                        role = SgTextRole.BodySmall,
                        color = colors.onSurfaceSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(8.dp))
                SgText(
                    text = fmt.format(Date(card.session.updatedAt)) + " · " + card.messageCount + " 条消息",
                    role = SgTextRole.Label,
                    color = colors.onSurfaceTertiary
                )
            }
            Spacer(Modifier.width(8.dp))
            SgIcon(
                SgIcons.ChevronRight,
                null,
                tint = colors.onSurfaceTertiary,
                size = 20.dp
            )
        }
    }
}

/** 历史消息气泡：用户靠右浅橙底，助手靠左白卡。 */
@Composable
private fun HistoryBubble(message: MessageEntity) {
    val colors = LocalSgColors.current
    val isUser = message.role == "user"
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 320.dp)
                .background(if (isUser) colors.surfaceVariant else colors.cardSurface, SgShape.large)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Column {
                if (message.content.isNotBlank()) {
                    SgText(
                        text = message.content,
                        role = SgTextRole.Body,
                        color = colors.onSurface
                    )
                }
                if (message.images.isNotEmpty()) {
                    if (message.content.isNotBlank()) Spacer(Modifier.height(4.dp))
                    SgText(
                        text = "🖼 ${message.images.size} 张图片",
                        role = SgTextRole.Label,
                        color = colors.onSurfaceTertiary
                    )
                }
            }
        }
        Spacer(Modifier.height(3.dp))
        SgText(
            text = (if (isUser) "我" else "拾光") + " · " + fmt.format(Date(message.createdAt)),
            role = SgTextRole.Label,
            color = colors.onSurfaceTertiary
        )
    }
}
