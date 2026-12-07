package com.mt.pronto.ui.memory

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.mt.pronto.fairmemory.SceneStateRegistry
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.mt.pronto.ui.LocalSgPageBackdrop
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.PrimaryButton
import com.mt.pronto.MAX_CHAT_IMAGES
import com.mt.pronto.ui.SgIcon
import com.mt.pronto.ui.SgHeaderActionButton
import com.mt.pronto.ui.SgImageViewer
import com.mt.pronto.ui.SgMotion
import com.mt.pronto.ui.SgPageHeader
import com.mt.pronto.ui.SgShape
import com.mt.pronto.ui.SgSpinner
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextField
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.SuperellipseShape
import com.mt.pronto.ui.rememberReducedMotion
import com.mt.pronto.ui.rememberSgTween
import com.mt.pronto.ui.rememberThumbnail
import com.mt.pronto.ui.sgInteractive
import com.mt.pronto.ui.glassConcave
import com.mt.pronto.ui.glassConvex
import com.mt.pronto.ui.sgSurface
import com.mt.pronto.ui.sgPageContainer
import com.mt.pronto.ui.sgTweenFast
import com.mt.pronto.data.MemoryScope
import com.mt.pronto.data.db.GroupEntity
import com.mt.pronto.data.db.MemoryEntity
import com.mt.pronto.data.db.MemorySections
import com.mt.pronto.viewmodel.ChatMsg
import com.mt.pronto.viewmodel.ChatUiState
import com.mt.pronto.viewmodel.ChatViewModel
import com.mt.pronto.viewmodel.DraftImage
import com.mt.pronto.viewmodel.DraftImageStatus
import com.mt.pronto.viewmodel.MemoryViewModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.mt.pronto.ui.SgIcons
import com.mt.pronto.ui.sgSkeuSurface

/* ================================================================== */
/* 会话池                                                              */
/* ================================================================== */

private val SUGGESTION_POOL = listOf(
    "我记过哪些重要的账号信息？",
    "你能帮我做哪些事？",
    "长期没处理的事项有哪些？",
    "帮我整理最近的快递和取餐信息",
    "我最近记了哪些日程和待办？",
    "总结一下我上周记下的灵感",
    "哪些卡证和票券快到期了？",
    "帮我把最近的预约按时间排个序"
)

/**
 * 新的对话（记忆助手）：欢迎页 + 建议问题 + 快捷入口 + 悬浮输入条。
 * 底层对话能力复用 ChatViewModel（普通模式 / Agent 模式均可）。
 */
@Composable
fun MemoryChatScreen(
    viewModel: ChatViewModel,
    memoryViewModel: MemoryViewModel,
    onBack: () -> Unit,
    /** 回传顶栏「+」按钮在窗口中的位置，让新建记忆弹层从按钮处展开。 */
    onNewMemory: (androidx.compose.ui.geometry.Rect?) -> Unit,
    onOpenHistory: () -> Unit
) {
    val colors = LocalSgColors.current
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // 之前 ViewModel 的 toast（图片还在处理中 / 模型不支持图片 / 超出上限…）
    // 在新对话页没有收集者，等于静默丢弃——这里统一显示。
    LaunchedEffect(viewModel) {
        viewModel.toasts.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
    val groups by memoryViewModel.groups.collectAsStateWithLifecycle()
    val allMemories by memoryViewModel.activeMemories.collectAsStateWithLifecycle()
    var scopeSheetOpen by remember { mutableStateOf(false) }
    var suggestionSeed by remember { mutableIntStateOf(0) }
    var addButtonBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var viewerPath by remember { mutableStateOf<String?>(null) }

    // 「+ 添加图片」：系统相册多选，交给 ViewModel 校验格式/大小并异步导入
    val pickImages = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = MAX_CHAT_IMAGES)
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.attachImages(uris)
    }

    val listState = rememberLazyListState()
    // 是否停留在列表底部附近：只有这时才自动跟随新消息，避免打断向上翻看的用户
    val nearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible >= info.totalItemsCount - 2
        }
    }
    LaunchedEffect(uiState.chatMessages.size) {
        if (uiState.chatMessages.isNotEmpty() && nearBottom) {
            listState.animateScrollToItem(uiState.chatMessages.size - 1)
        }
    }

    // 离开对话页时静默落库，保证「历史对话」能覆盖本次会话（可在偏好中关闭）。
    DisposableEffect(Unit) {
        onDispose { viewModel.autoSaveChat() }
    }

    // 检索范围弹层打开时，返回键先关弹层，而不是退出对话
    BackHandler(enabled = scopeSheetOpen) {
        scopeSheetOpen = false
    }
    // 大图查看也先收浮层
    BackHandler(enabled = viewerPath != null) {
        viewerPath = null
    }

    // 素净纸面：不再铺品牌渐变，助手回答直接落在底色上，像一页文档而不是一堆气泡
    // 3.15.3 起与记忆页共用同一张壁纸：背景单独一层，内容压在它上面
    val pageBackdrop = rememberLayerBackdrop()
    Box(Modifier.fillMaxSize()) {
    SgPageBackgroundLayer(pageBackdrop)
    Box(
        Modifier
            .fillMaxSize()
            // 状态栏 / 刘海 / 导航栏 / 输入法统一处理，避免输入条被手势条或键盘遮挡
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.TopCenter
    ) {
        CompositionLocalProvider(LocalSgPageBackdrop provides pageBackdrop) {
        Column(Modifier.sgPageContainer()) {
        // ── 顶栏：返回 / 大标题 + 副标题 / 历史 / 新建（HyperOS 排版骨架）──
        SgPageHeader(
            title = uiState.sessionTitle ?: "记忆助手",
            subtitle = if (allMemories.isNotEmpty()) {
                "已接入 ${allMemories.size} 条记忆"
            } else {
                "还没有记忆，先去记一条"
            },
            onBack = onBack,
            actions = {
                // 历史对话入口（Room sessions/messages）
                SgHeaderActionButton(
                    icon = SgIcons.History,
                    contentDescription = "历史对话",
                    onClick = onOpenHistory
                )
                SgHeaderActionButton(
                    icon = SgIcons.Add,
                    contentDescription = "新建记忆",
                    // 容器变换需要新建钮在窗口里的位置
                    modifier = Modifier.onGloballyPositioned { addButtonBounds = it.boundsInWindow() },
                    onClick = { onNewMemory(addButtonBounds) }
                )
            }
        )

        // ── 内容区 ──
        if (uiState.chatMessages.isEmpty()) {
            BoxWithConstraints(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        // 内容不足一屏时垂直居中，长屏 / 桌面下不再顶在上方
                        .heightIn(min = maxHeight)
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.Center
                ) {
                    // 标题区：左对齐大标题 + 副标题，纸面风格不再放品牌徽标
                    SgText(
                        text = "Hi，我是你的记忆助手",
                        role = SgTextRole.TitleXLarge,
                        color = colors.onSurface
                    )
                    Spacer(Modifier.height(4.dp))
                    SgText(
                        text = "问问我关于你记忆的任何事",
                        role = SgTextRole.Label,
                        color = colors.onSurfaceTertiary
                    )

                    Spacer(Modifier.height(16.dp))

                    // 建议问题收进一张带描边的卡片，条目之间用发丝线分开
                    SgFormCard {
                        SgFormBlock("你可以这样问") {
                            Crossfade(
                                targetState = suggestionSeed,
                                animationSpec = rememberSgTween(SgMotion.durationNormal),
                                label = "suggestions"
                            ) { seed ->
                                val items = remember(seed) { SUGGESTION_POOL.shuffled().take(3) }
                                Column(Modifier.fillMaxWidth()) {
                                    items.forEachIndexed { index, suggestion ->
                                        if (index > 0) SgFormRowDivider()
                                        SuggestionRow(suggestion) {
                                            viewModel.setChatInput(suggestion)
                                            viewModel.sendMessage()
                                        }
                                    }
                                }
                            }
                            SgFormRowDivider()
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(SuperellipseShape(14.dp))
                                    .sgInteractive(
                                        shape = SuperellipseShape(14.dp),
                                        onClick = { suggestionSeed++ }
                                    )
                                    .padding(horizontal = 4.dp, vertical = 10.dp)
                            ) {
                                SgIcon(
                                    SgIcons.Refresh,
                                    null,
                                    tint = colors.onSurfaceTertiary,
                                    size = 16.dp
                                )
                                Spacer(Modifier.width(8.dp))
                                SgText(
                                    "换一换",
                                    role = SgTextRole.Label,
                                    color = colors.onSurfaceTertiary
                                )
                            }
                        }
                    }
                }
            }
        } else {
            val listScope = rememberCoroutineScope()
            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(uiState.chatMessages) { message ->
                        ChatBubble(
                            message = message,
                            onOpenImage = { viewerPath = it },
                            onRegenerate = { viewModel.regenerateLastReply() }
                        )
                    }
                    // Agent 运行 / 图片预识别期间也要有「思考中」反馈
                    if (uiState.isLoading || uiState.agent.isActive) {
                        item { TypingBubble() }
                    }
                }

                // 离开底部时提供回到最新消息的入口，避免打断向上阅读
                if (!nearBottom) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 20.dp, bottom = 10.dp)
                            .size(38.dp)
                            .sgSkeuSurface(shape = SgShape.full, elevation = 4.dp)
                            .sgInteractive(
                                shape = SgShape.full,
                                semanticRole = null,
                                onClick = {
                                    listScope.launch {
                                        val target = (uiState.chatMessages.size - 1).coerceAtLeast(0)
                                        listState.animateScrollToItem(target)
                                    }
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        SgIcon(
                            SgIcons.ArrowDownward,
                            "回到底部",
                            tint = colors.onSurface,
                            size = 18.dp
                        )
                    }
                }
            }
        }

        // ── 快捷入口 + 输入条 ──
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val scopeLabel = uiState.scope.label(
                groups.firstOrNull { it.id == uiState.scope.groupId }?.name
            )
            QuickChip(
                label = "检索范围 · $scopeLabel",
                icon = SgIcons.Tune,
                showChevron = true
            ) { scopeSheetOpen = true }
            // 当前模型：只读信息胶囊，和参考图底部的模型标一致
            if (uiState.modelName.isNotBlank()) {
                QuickChip(label = uiState.modelName)
            }
            QuickChip(label = "记忆洞察", icon = SgIcons.AutoAwesome) {
                viewModel.setChatInput("帮我做一次记忆洞察：总结我最近记忆里的要点")
                viewModel.sendMessage()
            }
            QuickChip(label = "提醒速览", icon = SgIcons.Alarm) {
                viewModel.setChatInput("快速列出我所有设置了提醒的事项")
                viewModel.sendMessage()
            }
            QuickChip(label = "今日回顾", icon = SgIcons.Today) {
                viewModel.setChatInput("帮我回顾一下今天记过的内容")
                viewModel.sendMessage()
            }
        }
        ChatInputBar(
            uiState = uiState,
            onInputChanged = viewModel::setChatInput,
            onAddImages = {
                pickImages.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onRemoveImage = viewModel::removeDraftImage,
            onRetryImage = viewModel::retryDraftImage,
            onSend = viewModel::sendMessage
        )
        }
        }
    }
    }

    if (scopeSheetOpen) {
        SearchScopeSheet(
            groups = groups,
            memories = allMemories,
            current = uiState.scope,
            onApply = { viewModel.setScope(it) },
            onClose = { scopeSheetOpen = false }
        )
    }

    val viewing = viewerPath
    if (viewing != null) {
        SgImageViewer(path = viewing, onDismiss = { viewerPath = null })
    }
}

/** 欢迎页建议问题行：图标 + 文案 + 箭头，点击直接提问（外层由 SgFormCard 统一描边）。 */
@Composable
private fun SuggestionRow(text: String, onClick: () -> Unit) {
    val colors = LocalSgColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SuperellipseShape(14.dp))
            .sgInteractive(shape = SuperellipseShape(14.dp), onClick = onClick)
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(30.dp)
                .sgSkeuSurface(shape = SgShape.medium, elevation = 3.dp),
            contentAlignment = Alignment.Center
        ) {
            SgIcon(SgIcons.AutoAwesome, null, tint = colors.onSurface, size = 15.dp)
        }
        Spacer(Modifier.width(11.dp))
        SgText(
            text = text,
            role = SgTextRole.BodyLarge,
            color = colors.onSurface,
            modifier = Modifier.weight(1f)
        )
        SgIcon(
            SgIcons.ChevronRight,
            null,
            tint = colors.onSurfaceTertiary,
            size = 18.dp
        )
    }
}

/**
 * 快捷入口胶囊：中性小胶囊，不带品牌橙。
 *
 * 参考图里底部是一排「上下文 / 模型 / 权限」小胶囊，全部走 `surfaceVariant`
 * 底色 + 三级色文字，只有检索范围这类可点的上下文入口需要 `showChevron` 提示可展开。
 */
@Composable
private fun QuickChip(
    label: String,
    icon: ImageVector? = null,
    showChevron: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val colors = LocalSgColors.current
    val fg = colors.onSurfaceSecondary
    Row(
        modifier = Modifier
            .sgSurface(shape = SgShape.full)
            .then(
                if (onClick != null) {
                    Modifier.sgInteractive(shape = SgShape.full, onClick = onClick)
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            SgIcon(icon, null, tint = fg, size = 15.dp)
            Spacer(Modifier.width(5.dp))
        }
        SgText(label, role = SgTextRole.BodySmall, color = fg)
        if (showChevron) {
            Spacer(Modifier.width(2.dp))
            SgIcon(SgIcons.ChevronRight, null, tint = fg, size = 15.dp)
        }
    }
}

/* ------------------------------------------------------------------ */
/* 消息：助手回答无气泡，用户消息灰色小气泡                              */
/* ------------------------------------------------------------------ */

/**
 * 一条消息。
 *
 * 助手侧：不再套气泡，正文直接落在纸面底色上（`Selectable` 可选词），
 * 支持轻度 markdown：粗体、行内代码、无序/有序列表、代码块。
 * 下方一行轻量操作（复制 / 重来）与时间，靠左对齐。
 *
 * 用户侧：浅灰圆角气泡、靠右、最大宽度收窄，不用品牌渐变。
 */
@Composable
private fun ChatBubble(
    message: ChatMsg,
    onOpenImage: (String) -> Unit,
    onRegenerate: () -> Unit
) {
    val colors = LocalSgColors.current
    if (message.role == "user") {
        UserMessage(message = message, onOpenImage = onOpenImage)
    } else {
        AssistantMessage(
            message = message,
            onOpenImage = onOpenImage,
            onRegenerate = onRegenerate
        )
    }
}

@Composable
private fun UserMessage(message: ChatMsg, onOpenImage: (String) -> Unit) {
    val colors = LocalSgColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End
    ) {
        Column(horizontalAlignment = Alignment.End) {
            if (message.images.isNotEmpty()) {
                MessageImages(paths = message.images, onOpenImage = onOpenImage)
                if (message.content.isNotBlank()) Spacer(Modifier.height(8.dp))
            }
            if (message.content.isNotBlank()) {
                Box(
                    modifier = Modifier
                        // 收窄到 300dp：短句是胶囊感，长句折行后仍像一条便签
                        .widthIn(max = 300.dp)
                        .sgSurface(shape = SuperellipseShape(18.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    SelectionContainer {
                        SgText(
                            text = message.content,
                            role = SgTextRole.BodyLarge,
                            color = colors.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AssistantMessage(
    message: ChatMsg,
    onOpenImage: (String) -> Unit,
    onRegenerate: () -> Unit
) {
    val colors = LocalSgColors.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    Column(Modifier.fillMaxWidth()) {
        if (message.images.isNotEmpty()) {
            MessageImages(paths = message.images, onOpenImage = onOpenImage)
            if (message.content.isNotBlank()) Spacer(Modifier.height(10.dp))
        }
        if (message.content.isNotBlank()) {
            // 无气泡：正文直接铺在底色上，可选词复制
            SelectionContainer { MarkdownBody(message.content) }
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            ReplyAction(SgIcons.ContentPaste, "复制") {
                clipboard.setText(AnnotatedString(message.content))
                Toast.makeText(context, "已复制回答", Toast.LENGTH_SHORT).show()
            }
            ReplyAction(SgIcons.Refresh, "重新生成", onRegenerate)
            Spacer(Modifier.weight(1f))
            SgText(
                text = timeFmt.format(Date(message.at)),
                role = SgTextRole.Label,
                color = colors.onSurfaceTertiary
            )
        }
    }
}

/** 回答下方的小操作：图标 + 文字，行内轻量按钮。 */
@Composable
private fun ReplyAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    val colors = LocalSgColors.current
    val shape = SuperellipseShape(10.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .sgInteractive(shape = shape, semanticRole = null, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SgIcon(icon, null, tint = colors.onSurfaceTertiary, size = 14.dp)
        Spacer(Modifier.width(5.dp))
        SgText(label, role = SgTextRole.Label, color = colors.onSurfaceTertiary)
    }
}

/** 消息附图：横排缩略图，点击看大图。纸面风格下统一用浅灰底，不做两侧差异。 */
@Composable
private fun MessageImages(paths: List<String>, onOpenImage: (String) -> Unit) {
    val colors = LocalSgColors.current
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        paths.distinct().forEach { path ->
            val bitmap = rememberThumbnail(path, maxSize = 480)
            Box(
                modifier = Modifier
                    .size(84.dp)
                    .sgSurface(shape = SuperellipseShape(14.dp))
                    .sgInteractive(
                        shape = SuperellipseShape(14.dp),
                        semanticRole = null,
                        onClick = { onOpenImage(path) }
                    )
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "查看图片",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}

/* ------------------------------------------------------------------ */
/* 轻度 markdown 排版                                                   */
/* ------------------------------------------------------------------ */

/** 一段已经渲染好行内样式的正文块。 */
private sealed interface MdBlock {
    data class Paragraph(val text: AnnotatedString) : MdBlock
    data class Bullet(val marker: String, val text: AnnotatedString) : MdBlock
    data class Code(val code: String) : MdBlock
}

/**
 * 把模型返回的 markdown 折成三种块。
 *
 * 只做「读起来舒服」所需的最小集合：代码块原样保留并等宽显示；
 * `-`/`*`/`1.` 起头的行变列表；其余按空行分段。
 * 不支持表格、引用、图片——它们退化成普通段落也不会读错。
 */
private fun parseMarkdown(raw: String): List<MdBlock> {
    val blocks = mutableListOf<MdBlock>()
    val paragraph = StringBuilder()
    val code = StringBuilder()
    var inCode = false

    fun flushParagraph() {
        val text = paragraph.toString().trim()
        paragraph.setLength(0)
        if (text.isNotEmpty()) blocks += MdBlock.Paragraph(inlineStyled(text))
    }

    for (line in raw.lines()) {
        val trimmed = line.trimEnd()
        if (trimmed.trimStart().startsWith("```")) {
            if (inCode) {
                blocks += MdBlock.Code(code.toString().trimEnd())
                code.setLength(0)
                inCode = false
            } else {
                flushParagraph()
                inCode = true
            }
            continue
        }
        if (inCode) {
            code.append(trimmed).append('\n')
            continue
        }
        if (trimmed.isBlank()) {
            flushParagraph()
            continue
        }
        val stripped = trimmed.trimStart()
        val bullet = when {
            stripped.startsWith("- ") -> "-" to stripped.removePrefix("- ")
            stripped.startsWith("* ") -> "-" to stripped.removePrefix("* ")
            stripped.startsWith("• ") -> "-" to stripped.removePrefix("• ")
            else -> null
        }
        if (bullet != null) {
            flushParagraph()
            blocks += MdBlock.Bullet(bullet.first, inlineStyled(bullet.second))
            continue
        }
        val numbered = Regex("^(\\d{1,2})[.)]\\s+(.*)$").find(stripped)
        if (numbered != null) {
            flushParagraph()
            blocks += MdBlock.Bullet(
                numbered.groupValues[1] + ".",
                inlineStyled(numbered.groupValues[2])
            )
            continue
        }
        if (stripped.startsWith("#")) {
            flushParagraph()
            paragraph.append(stripped.trimStart('#').trim())
            flushParagraph()
            continue
        }
        if (paragraph.isNotEmpty()) paragraph.append(' ')
        paragraph.append(stripped)
    }
    if (inCode && code.isNotEmpty()) blocks += MdBlock.Code(code.toString().trimEnd())
    flushParagraph()
    return blocks
}

/** 行内标记：`**粗体**` 与 `` `等宽` ``。其余原样保留。 */
private fun inlineStyled(text: String): AnnotatedString = buildAnnotatedString {
    var index = 0
    while (index < text.length) {
        val bold = text.indexOf("**", index)
        val codeStart = text.indexOf('`', index)
        val next = listOf(bold, codeStart).filter { it >= 0 }.minOrNull()
        if (next == null) {
            append(text.substring(index))
            break
        }
        if (next > index) append(text.substring(index, next))
        if (next == bold) {
            val end = text.indexOf("**", next + 2)
            if (end < 0) {
                append(text.substring(next))
                break
            }
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                append(text.substring(next + 2, end))
            }
            index = end + 2
        } else {
            val end = text.indexOf('`', next + 1)
            if (end < 0) {
                append(text.substring(next))
                break
            }
            withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) {
                append(text.substring(next + 1, end))
            }
            index = end + 1
        }
    }
}

/** 渲染 [parseMarkdown] 的结果：段落 → 列表 → 代码块，自上而下间距一致。 */
@Composable
private fun MarkdownBody(content: String) {
    val colors = LocalSgColors.current
    val blocks = remember(content) { parseMarkdown(content) }
    Column(Modifier.fillMaxWidth()) {
        blocks.forEachIndexed { index, block ->
            if (index > 0) Spacer(Modifier.height(blockGap(blocks[index - 1])))
            when (block) {
                is MdBlock.Paragraph -> SgText(
                    text = block.text,
                    role = SgTextRole.BodyLarge,
                    color = colors.onSurface
                )

                is MdBlock.Bullet -> Row(Modifier.padding(start = 2.dp)) {
                    SgText(
                        text = block.marker,
                        role = SgTextRole.BodyLarge,
                        color = colors.onSurfaceTertiary,
                        modifier = Modifier.width(18.dp)
                    )
                    SgText(
                        text = block.text,
                        role = SgTextRole.BodyLarge,
                        color = colors.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                }

                is MdBlock.Code -> Box(
                    Modifier
                        .fillMaxWidth()
                        .sgSurface(shape = SuperellipseShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    BasicText(
                        text = block.code,
                        style = TextStyle(
                            color = colors.onSurface,
                            fontSize = SgTextRole.Body.fontSize,
                            lineHeight = SgTextRole.Body.lineHeight,
                            fontFamily = FontFamily.Monospace
                        )
                    )
                }
            }
        }
    }
}

/** 块间距：代码块前后多留一点，列表之间紧一点。 */
private fun blockGap(previous: MdBlock): Dp = when (previous) {
    is MdBlock.Code -> 12.dp
    is MdBlock.Bullet -> 6.dp
    is MdBlock.Paragraph -> 10.dp
}

/** 「正在思考」：无气泡，只在正文位置显示粒子与一行小字。 */
@Composable
private fun TypingBubble() {
    val colors = LocalSgColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ThinkingParticles(Modifier.size(width = 96.dp, height = 40.dp))
        Spacer(Modifier.width(10.dp))
        SgText("正在思考", role = SgTextRole.Label, color = colors.onSurfaceSecondary)
    }
}

/**
 * AI 思考中的粒子星系动效（对应 Web 端 three.js 的螺旋点云）。
 * 在笛卡尔空间生成 `COUNT` 个粒子：半径随机、角度随序号递增形成旋臂，
 * y 轴极薄形成扁平星盘；每帧绕 Y 轴旋转 + 透视投影到 2D 画布，
 * 近大远小、近亮远暗，叠加随相位闪烁，呈现缓慢自转的星系观感。
 */
@Composable
private fun ThinkingParticles(modifier: Modifier = Modifier) {
    // 「减少动态效果」：星系静止为静态点阵，保留「正在思考」指示但不旋转
    val reduced = rememberReducedMotion()
    // 旋转角度只在 Canvas 绘制阶段读取：思考动画期间不重组整条消息列表
    val rotationState = rememberInfiniteTransition(label = "thinking-galaxy").animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 16000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "galaxy-rotation"
    )
    val points = remember { buildGalaxy() }
    val magenta = Color(0xFFFF66FF)
    val core = Color(0xFFFFFFFF)
    Canvas(modifier = modifier) {
        val rotation = if (reduced) 0f else rotationState.value
        val cx = size.width / 2f
        val cy = size.height / 2f
        val cosT = cos(rotation)
        val sinT = sin(rotation)
        val camZ = 10f
        val focal = size.width * 0.85f
        for (p in points) {
            // 绕 Y 轴旋转
            val xr = p.x * cosT + p.z * sinT
            val zr = -p.x * sinT + p.z * cosT
            val denom = (camZ - zr)
            if (denom <= 0.001f) continue
            val s = focal / denom
            val px = cx + xr * s
            val py = cy + p.y * s
            val depth = ((zr + 5f) / 10f).coerceIn(0f, 1f) // 0 远 → 1 近
            val twinkle = 0.82f + 0.18f * sin(rotation * 3f + p.phase)
            val alpha = ((0.32f + 0.68f * depth) * p.jitter * twinkle).coerceIn(0f, 1f)
            val radius = (0.7f + depth * 1.5f).coerceAtLeast(0.5f)
            drawCircle(
                color = lerp(magenta.copy(alpha = alpha), core, depth * 0.45f),
                radius = radius,
                center = Offset(px, py)
            )
        }
    }
}

/** 生成扁平螺旋星系的点云（与 three.js 的 r=random*5, a=i*0.3, y=(rand-0.5)*0.5 等价）。 */
private fun buildGalaxy(count: Int = 900): List<GalaxyPoint> {
    val rnd = java.util.Random(20261030L)
    return List(count) { i ->
        val r = rnd.nextFloat() * 5f
        val a = i * 0.3f
        val y = (rnd.nextFloat() - 0.5f) * 0.5f
        GalaxyPoint(
            x = cos(a) * r,
            y = y,
            z = sin(a) * r,
            jitter = 0.7f + rnd.nextFloat() * 0.3f,
            phase = rnd.nextFloat() * 6.283f
        )
    }
}

private data class GalaxyPoint(
    val x: Float,
    val y: Float,
    val z: Float,
    val jitter: Float,
    val phase: Float
)

/** 悬浮输入条：+ 添加图片 / 输入消息… / 发送。 */
@Composable
private fun ChatInputBar(
    uiState: ChatUiState,
    onInputChanged: (String) -> Unit,
    onAddImages: () -> Unit,
    onRemoveImage: (String) -> Unit,
    onRetryImage: (String) -> Unit,
    onSend: () -> Unit
) {
    val colors = LocalSgColors.current
    val haptic = LocalHapticFeedback.current
    // 有图片也能发（纯图片消息），但必须等全部图片处理完成：
    // 处理中/失败时发送会被 ViewModel 挡下，这里直接禁用，避免「发了但没带图」的误解
    val hasUnreadyImage = uiState.draftImages.any { it.status != DraftImageStatus.READY }
    val canSend = !uiState.busy && !hasUnreadyImage &&
        (uiState.chatInput.isNotBlank() || uiState.draftImages.isNotEmpty())
    // 发送键只在中性深/浅之间切换，不再用品牌橙：可发时是实心深色圆孔
    val sendBgState = animateColorAsState(
        targetValue = if (canSend) colors.onSurface else colors.surfaceVariant,
        animationSpec = sgTweenFast(),
        label = "sendBg"
    )
    // 现场数据：对话输入只在广播线程按需读取，不参与组合
    val inputState = rememberUpdatedState(uiState.chatInput)
    DisposableEffect(Unit) {
        val unregister = SceneStateRegistry.register("chat") {
            mapOf("chatInput" to inputState.value)
        }
        onDispose { unregister() }
    }
    Column(Modifier.fillMaxWidth()) {
        if (uiState.draftImages.isNotEmpty()) {
            // 待发送图片：缩略图 + 移除；失败可点图重试
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                uiState.draftImages.forEach { draft ->
                    DraftImageTile(
                        draft = draft,
                        onRemove = { onRemoveImage(draft.uriString) },
                        onRetry = { onRetryImage(draft.uriString) }
                    )
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                // 24dp 超椭圆：单行时接近胶囊，多行时不会裁掉首行文字；
                // 与表单卡一致，改用新拟态凹陷面、不加投影。
                .glassConcave(shape = SuperellipseShape(24.dp))
                .padding(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 「相机」入口：系统相册多选，复用 ChatViewModel 的导入/校验链路。
            // 参考图里这个位置是相机图标，只有图标本身着色，没有色块底。
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(SgShape.full)
                    .sgInteractive(
                        enabled = !uiState.busy,
                        shape = SgShape.full,
                        semanticRole = null,
                        onClick = onAddImages
                    ),
                contentAlignment = Alignment.Center
            ) {
                SgIcon(
                    imageVector = SgIcons.Camera,
                    contentDescription = "添加图片",
                    tint = if (uiState.busy) colors.onSurfaceTertiary else colors.onSurfaceSecondary,
                    size = 21.dp
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f)) {
                BasicTextField(
                    value = uiState.chatInput,
                    onValueChange = onInputChanged,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    textStyle = TextStyle(
                        color = colors.onSurface,
                        fontSize = SgTextRole.BodyLarge.fontSize,
                        lineHeight = SgTextRole.BodyLarge.lineHeight
                    ),
                    // 多行输入最多长到 4 行，超出后内部滚动，避免输入条无限升高
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSend() }),
                    cursorBrush = com.mt.pronto.ui.sgCursorBrush(),
                    decorationBox = { inner ->
                        Box {
                            if (uiState.chatInput.isEmpty()) {
                                SgText("输入消息…", role = SgTextRole.BodyLarge, color = colors.onSurfaceTertiary)
                            }
                            inner()
                        }
                    }
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(40.dp)
                .clip(SgShape.full)
                .drawBehind { drawRect(color = sendBgState.value) }
                .sgInteractive(
                    enabled = canSend,
                    shape = SgShape.full,
                    semanticRole = null,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onSend()
                    }
                ),
                contentAlignment = Alignment.Center
            ) {
                SgIcon(
                    SgIcons.ArrowUpward,
                    "发送",
                    tint = if (canSend) colors.surface else colors.onSurfaceTertiary,
                    size = 19.dp
                )
            }
        }
    }
}

/** 待发送图片缩略图：处理中显示转圈，失败可点按重试，右上角移除。 */
@Composable
private fun DraftImageTile(
    draft: DraftImage,
    onRemove: () -> Unit,
    onRetry: () -> Unit
) {
    val colors = LocalSgColors.current
    val failed = draft.status == DraftImageStatus.FAILED
    val bitmap = rememberThumbnail(draft.path.orEmpty(), maxSize = 480)

    Box(
        modifier = Modifier
            .size(64.dp)
            .sgSurface(shape = SgShape.medium)
            .then(
                if (failed) {
                    Modifier
                        .border(1.dp, colors.danger, SgShape.medium)
                        .sgInteractive(
                            shape = SgShape.medium,
                            semanticRole = null,
                            onClick = onRetry
                        )
                } else {
                    Modifier
                }
            )
    ) {
        when (draft.status) {
            DraftImageStatus.READY -> {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = draft.name.ifBlank { "待发送图片" },
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        SgIcon(
                            SgIcons.AddPhotoAlternate,
                            null,
                            tint = colors.onSurfaceTertiary,
                            size = 20.dp
                        )
                    }
                }
            }
            DraftImageStatus.PROCESSING -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    SgSpinner(size = 18.dp, color = colors.onSurfaceSecondary)
                }
            }
            DraftImageStatus.FAILED -> {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    SgIcon(SgIcons.Refresh, "重试", tint = colors.danger, size = 18.dp)
                    SgText("重试", role = SgTextRole.Label, color = colors.danger)
                }
            }
        }

        // 移除：视觉 20dp、触控 28dp
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(28.dp)
                .sgInteractive(
                    shape = SgShape.full,
                    semanticRole = null,
                    onClick = onRemove
                ),
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier
                    .size(20.dp)
                    .clip(SgShape.full)
                    .background(Color.Black.copy(alpha = 0.5f)),
                contentAlignment = Alignment.Center
            ) {
                SgIcon(
                    imageVector = SgIcons.Close,
                    contentDescription = "移除图片",
                    tint = Color.White,
                    size = 12.dp
                )
            }
        }
    }
}

/* ================================================================== */
/* 检索范围                                                            */
/* ================================================================== */

/**
 * 检索范围弹层。
 *
 * 信息层级：模式（互斥）→ 模式说明 → 具体对象 → 将检索什么 → 应用。
 * - 模式用分段控件，避免「三个开关」让人误以为可以多选；
 * - 分组是单选（Radio），记忆是多选（Checkbox），语义与视觉一致；
 * - 指定记忆支持搜索，超过 60 条提示缩小范围；
 * - 底部汇总实时反映当前选择，「应用这个范围」是唯一主操作。
 */
@Composable
fun SearchScopeSheet(
    groups: List<GroupEntity>,
    memories: List<MemoryEntity>,
    current: MemoryScope,
    onApply: (MemoryScope) -> Unit,
    onClose: () -> Unit
) {
    val colors = LocalSgColors.current
    var mode by remember { mutableStateOf(current.mode) }
    var groupId by remember { mutableStateOf(current.groupId) }
    var selectedIds by remember { mutableStateOf(current.memoryIds) }

    val canApply = when (mode) {
        MemoryScope.Mode.ALL -> true
        // 分组可能已被删除：必须仍然存在才允许应用
        MemoryScope.Mode.GROUP -> groups.any { it.id == groupId }
        MemoryScope.Mode.SPECIFIC -> selectedIds.isNotEmpty()
    }

    val summary = when (mode) {
        MemoryScope.Mode.ALL -> "全部 ${memories.size} 条记忆 + 历史对话"
        MemoryScope.Mode.GROUP -> {
            val name = groups.firstOrNull { it.id == groupId }?.name
            if (name == null) "尚未选择分组"
            else "$name · ${memories.count { it.groupId == groupId }} 条记忆"
        }
        MemoryScope.Mode.SPECIFIC -> "已选 ${selectedIds.size} 条记忆"
    }

    SgBottomSheet(onDismiss = onClose) { dismiss ->
        // 头部与「记生日」弹层一致：左对齐大标题 + 三级色副标题
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                SgText("检索范围", role = SgTextRole.TitleXLarge, color = colors.onSurface)
                Spacer(Modifier.height(3.dp))
                SgText(
                    "决定助手这次能看到哪些记忆",
                    role = SgTextRole.Label,
                    color = colors.onSurfaceTertiary
                )
            }
            SheetCircleButton(
                icon = SgIcons.Close,
                contentDescription = "关闭",
                onClick = dismiss
            )
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .glassConvex(
                        shape = SgShape.full,
                        elevation = 4.dp,
                        bgColor = if (canApply) colors.onSurface else colors.surfaceVariant
                    )
                    .sgInteractive(
                        shape = SgShape.full,
                        semanticRole = null,
                        enabled = canApply,
                        onClick = {
                            val scope = when (mode) {
                                MemoryScope.Mode.ALL -> MemoryScope(MemoryScope.Mode.ALL)
                                MemoryScope.Mode.GROUP ->
                                    MemoryScope(MemoryScope.Mode.GROUP, groupId)
                                MemoryScope.Mode.SPECIFIC ->
                                    MemoryScope(MemoryScope.Mode.SPECIFIC, 0L, selectedIds)
                            }
                            onApply(scope)
                            dismiss()
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                SgIcon(
                    SgIcons.Check,
                    "应用这个范围",
                    tint = if (canApply) colors.surface else colors.onSurfaceTertiary,
                    size = 22.dp
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        Column(
            Modifier
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
        ) {
            // ① 模式 + ② 说明：同一张卡里，用发丝线分段
            SgFormCard {
                SgFormBlock("检索模式") {
                    SgFormSegmented(
                        options = listOf("全部", "分组", "指定记忆"),
                        selectedIndex = when (mode) {
                            MemoryScope.Mode.ALL -> 0
                            MemoryScope.Mode.GROUP -> 1
                            MemoryScope.Mode.SPECIFIC -> 2
                        },
                        onSelect = { index ->
                            mode = when (index) {
                                0 -> MemoryScope.Mode.ALL
                                1 -> MemoryScope.Mode.GROUP
                                else -> MemoryScope.Mode.SPECIFIC
                            }
                        }
                    )
                }

                SgFormSeparator()

                SgFormBlock("说明") {
                    SgText(
                        text = when (mode) {
                            MemoryScope.Mode.ALL ->
                                "使用全部记忆，并把历史对话片段作为回忆线索；适合开放提问。"
                            MemoryScope.Mode.GROUP ->
                                "只在所选分组的记忆里检索，不包含历史对话；适合按主题聚焦。"
                            MemoryScope.Mode.SPECIFIC ->
                                "只使用你勾选的记忆，不包含历史对话；适合精确控制上下文。"
                        },
                        role = SgTextRole.Body,
                        color = colors.onSurfaceSecondary
                    )
                }
            }

            // ③ 具体对象：分组 / 指定记忆各占一张卡
            when (mode) {
                MemoryScope.Mode.ALL -> Unit
                MemoryScope.Mode.GROUP -> {
                    Spacer(Modifier.height(12.dp))
                    SgFormCard {
                        SgFormBlock("选择分组") {
                            if (groups.isEmpty()) {
                                ScopeEmptyHint("还没有分组", "先到「分组」页创建一个，再回来选择")
                            } else {
                                Column(
                                    Modifier
                                        .heightIn(max = 320.dp)
                                        .verticalScroll(rememberScrollState())
                                ) {
                                    groups.forEachIndexed { index, group ->
                                        if (index > 0) SgFormRowDivider()
                                        ScopeRadioRow(
                                            title = group.name,
                                            subtitle = "${memories.count { it.groupId == group.id }} 条记忆",
                                            selected = groupId == group.id,
                                            onClick = { groupId = group.id }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                MemoryScope.Mode.SPECIFIC -> {
                    Spacer(Modifier.height(12.dp))
                    SgFormCard {
                        SgFormBlock("选择记忆") {
                            SpecificScopePanel(
                                memories = memories,
                                selectedIds = selectedIds,
                                onToggle = { id ->
                                    selectedIds =
                                        if (id in selectedIds) selectedIds - id else selectedIds + id
                                },
                                onClear = { selectedIds = emptySet() }
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // ④ 汇总：让用户在点「应用」前确认会检索什么
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .sgSurface(shape = SuperellipseShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SgIcon(SgIcons.Tune, null, tint = colors.onSurface, size = 18.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    SgText("将检索", role = SgTextRole.Label, color = colors.onSurfaceSecondary)
                    Spacer(Modifier.height(2.dp))
                    SgText(
                        summary,
                        role = SgTextRole.BodyLarge,
                        color = colors.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.height(12.dp))

            // ⑤ 唯一主操作
            PrimaryButton(
                text = "应用这个范围",
                onClick = {
                    val scope = when (mode) {
                        MemoryScope.Mode.ALL -> MemoryScope(MemoryScope.Mode.ALL)
                        MemoryScope.Mode.GROUP -> MemoryScope(MemoryScope.Mode.GROUP, groupId)
                        MemoryScope.Mode.SPECIFIC ->
                            MemoryScope(MemoryScope.Mode.SPECIFIC, 0L, selectedIds)
                    }
                    onApply(scope)
                    onClose()
                },
                enabled = canApply,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** 子面板空态。 */
@Composable
private fun ScopeEmptyHint(title: String, subtitle: String) {
    val colors = LocalSgColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .sgSurface(shape = SgShape.large)
            .padding(horizontal = 16.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SgText(title, role = SgTextRole.BodyLarge, color = colors.onSurface)
        Spacer(Modifier.height(4.dp))
        SgText(
            subtitle,
            role = SgTextRole.Label,
            color = colors.onSurfaceSecondary,
            textAlign = TextAlign.Center
        )
    }
}

/** 分组单选行：圆形 Radio，选中态用品牌橙。 */
@Composable
private fun ScopeRadioRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalSgColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .sgInteractive(
                shape = SgShape.medium,
                semanticRole = Role.RadioButton,
                onClick = onClick
            )
            .padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(SgShape.full)
                .border(
                    2.dp,
                    if (selected) colors.onSurface else colors.onSurfaceTertiary,
                    SgShape.full
                ),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Box(
                    Modifier
                        .size(10.dp)
                        .clip(SgShape.full)
                        .background(colors.onSurface)
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            SgText(
                title,
                role = SgTextRole.BodyLarge,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            SgText(subtitle, role = SgTextRole.Label, color = colors.onSurfaceSecondary)
        }
    }
}

/** 指定记忆面板：搜索 + 已选计数 + 多选列表。 */
@Composable
private fun SpecificScopePanel(
    memories: List<MemoryEntity>,
    selectedIds: Set<Long>,
    onToggle: (Long) -> Unit,
    onClear: () -> Unit
) {
    val colors = LocalSgColors.current
    var query by remember { mutableStateOf("") }
    val filtered = remember(memories, query) {
        if (query.isBlank()) memories
        else memories.filter {
            it.content.contains(query, true) ||
                it.title.contains(query, true) ||
                MemorySections.labelOf(it.category).contains(query, true)
        }
    }

    Column(Modifier.fillMaxWidth()) {
        SgTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = "搜索记忆内容…",
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            SgText(
                "已选 ${selectedIds.size} 条",
                role = SgTextRole.Label,
                color = if (selectedIds.isEmpty()) colors.onSurfaceTertiary else colors.onSurface
            )
            Spacer(Modifier.weight(1f))
            if (selectedIds.isNotEmpty()) {
                SgText(
                    "清空",
                    role = SgTextRole.Label,
                    color = colors.onSurface,
                    modifier = Modifier
                        .clip(SgShape.small)
                        .sgInteractive(
                            shape = SgShape.small,
                            semanticRole = null,
                            onClick = onClear
                        )
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        if (filtered.isEmpty()) {
            ScopeEmptyHint(
                title = if (query.isBlank()) "暂无可选记忆" else "没有匹配的记忆",
                subtitle = if (query.isBlank()) "先去记一条，再回来选择" else "换个关键词试试"
            )
        } else {
            Column(
                Modifier
                    .heightIn(max = 300.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                filtered.take(60).forEach { memory ->
                    ScopeCheckRow(
                        title = scopeSnippet(memory),
                        subtitle = MemorySections.labelOf(memory.category),
                        checked = memory.id in selectedIds,
                        onClick = { onToggle(memory.id) }
                    )
                }
                if (filtered.size > 60) {
                    SgText(
                        "仅显示前 60 条，可用搜索缩小范围",
                        role = SgTextRole.Label,
                        color = colors.onSurfaceTertiary,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
            }
        }
    }
}

/** 记忆多选行：方形 Checkbox，语义为 Checkbox。 */
@Composable
private fun ScopeCheckRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalSgColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .sgInteractive(
                shape = SgShape.medium,
                semanticRole = Role.Checkbox,
                onClick = onClick
            )
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(SgShape.small)
                .background(if (checked) colors.onSurface else Color.Transparent)
                .border(
                    1.5.dp,
                    if (checked) colors.onSurface else colors.onSurfaceTertiary,
                    SgShape.small
                ),
            contentAlignment = Alignment.Center
        ) {
            if (checked) {
                SgIcon(SgIcons.Check, null, tint = colors.surface, size = 14.dp)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            SgText(
                title,
                role = SgTextRole.Body,
                color = colors.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(1.dp))
            SgText(subtitle, role = SgTextRole.Label, color = colors.onSurfaceTertiary)
        }
    }
}

/** 检索范围里的一行记忆摘要。 */
private fun scopeSnippet(memory: MemoryEntity): String {
    val raw = memory.content.ifBlank { memory.title }
    val one = raw.replace(Regex("\\s+"), " ").trim()
    return if (one.length <= 28) one else one.take(28) + "…"
}
