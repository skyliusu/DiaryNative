package com.mt.pronto.ui.memory

import com.mt.pronto.MemorySummaryKit
import com.mt.pronto.MemorySummary
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mt.pronto.AiAgent
import com.mt.pronto.birthday.BirthdayUtils
import com.mt.pronto.data.db.MemoryEntity
import com.mt.pronto.data.db.MemorySections
import com.mt.pronto.ui.DeleteConfirmDialog
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.LocalSgPageBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.mt.pronto.ui.SgGlassShape
import com.mt.pronto.ui.SgHeaderActionButton
import com.mt.pronto.ui.SgIcon
import com.mt.pronto.ui.SgImageViewer
import com.mt.pronto.ui.SgMotion
import com.mt.pronto.ui.SgPageHeader
import com.mt.pronto.ui.SgShape
import com.mt.pronto.ui.SgSpinner
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.rememberThumbnail
import com.mt.pronto.ui.sgContainerContent
import com.mt.pronto.ui.sgContainerTransform
import com.mt.pronto.ui.sgGlass
import com.mt.pronto.ui.sgInteractive
import com.mt.pronto.viewmodel.MemoryViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.mt.pronto.ui.SgIcons

/**
 * 记忆详情页（截图中的阅读页，不是编辑表单）：
 * 返回 / 更多两个圆钮 + 标题 + 时间 + 「原始输入」卡片 + 图片 / 提醒。
 * 右上角「更多」里承载编辑、分享为图片、深度解析、实时动态、提醒、归档、隐私、删除。
 *
 * @param initialMemory 首帧就有内容（列表点击 / 一镜到底传实体），避免先白屏；
 *        页面内部再用 Flow 观察 DB，编辑 / 状态切换后自动刷新。
 * @param originBounds 点击卡片的窗口位置：外层做 HyperOS 容器变换，从卡片展开。
 * @param transitionProgress 0..1 容器变换进度；Activity 直接传 1。
 */
@Composable
fun MemoryDetailScreen(
    memoryId: Long,
    initialMemory: MemoryEntity,
    viewModel: MemoryViewModel,
    onBack: () -> Unit,
    onEdit: (MemoryEntity) -> Unit,
    onGone: () -> Unit,
    originBounds: Rect? = null,
    transitionProgress: () -> Float = { 1f },
) {
    val colors = LocalSgColors.current
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val scope = rememberCoroutineScope()
    val live by viewModel.observeMemory(memoryId)
        .collectAsStateWithLifecycle(initialValue = initialMemory)
    val privacyEnabled by viewModel.privacyEnabled.collectAsStateWithLifecycle()
    val memory = live

    if (memory == null) {
        // 被删除（本页删除 / 其他页面删除）：通知宿主关闭
        LaunchedEffect(Unit) { onGone() }
        Box(Modifier.fillMaxSize().background(colors.bg))
        return
    }

    var menuOpen by remember { mutableStateOf(false) }
    var reminderOpen by remember { mutableStateOf(false) }
    var analysisOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var viewerPath by remember { mutableStateOf<String?>(null) }
    var rootBounds by remember { mutableStateOf(Rect.Zero) }
    // 两阶段内容：第一次组合只画「卡片大小的纯色矩形」，把整页的组合/测量/布局
    // 推迟到首帧提交之后。原因：这一页有上千个 Compose 节点，一次性组合要
    // 几十上百毫秒，而这段时间里 progress 还是 0——屏幕上一点变化都没有，
    // 用户以为没点上，于是点第二次。先给一张便宜的首帧，用户立刻看到
    // 「卡片要展开了」，重活放到下一帧去做。
    var richContent by remember(memory.id) { mutableStateOf(false) }
    LaunchedEffect(memory.id) {
        // 只等一帧就翻真页：这一帧里用户已经看到白卡了（便宜首帧），
        // 而翻真页的那次重组合落在**弹簧起步之前**——此时 progress 还在 0 附近，
        // 内容显影 alpha 也是 0，整页组合的卡顿被白卡挡住、肉眼看不到。
        //
        // 旧实现是「等 progress >= 0.5 再翻」：重组合压在动画中段、显影已经到 80%，
        // 那一下就是用户看到的「动画卡一下、内容突然出现」。更糟的是它的兜底
        // （最多等 30 帧）用的 `frames` 不是快照状态，snapshotFlow 只在 progress
        // 变化时才重新求值，所以兜底永远不会触发——进度因故不推进时整页会永远
        // 停在白色占位（表现就是「详情打不开，只有一片白」）。
        // 现在改成帧数驱动，与 progress 无关，不可能卡在占位态。
        withFrameNanos { }
        richContent = true
    }

    // 菜单 / 弹层打开时，返回键先收起它，而不是直接退出详情页
    BackHandler(enabled = menuOpen || reminderOpen || analysisOpen) {
        when {
            menuOpen -> menuOpen = false
            analysisOpen -> analysisOpen = false
            reminderOpen -> reminderOpen = false
        }
    }
    // 图片查看器也是一层全屏浮层，返回键先关它
    BackHandler(enabled = viewerPath != null) { viewerPath = null }

    val notifPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* 未授权不阻断：提醒仍会入库，只是系统不展示通知 */ }

    fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun shareAsImage() {
        menuOpen = false
        val host = activity
        if (host == null) {
            Toast.makeText(context, "当前环境不支持分享图片", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(context, "正在生成分享图片…", Toast.LENGTH_SHORT).show()
        scope.launch {
            // 等右上角菜单播完退场，避免把菜单截进图片
            delay(240)
            MemoryImageShare.shareWindow(
                activity = host,
                window = host.window,
                fileName = "memory_${memory.id}_${System.currentTimeMillis()}.jpg"
            ).onFailure {
                Toast.makeText(
                    context,
                    "生成图片失败：${it.message ?: "未知错误"}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    // 记忆详情页不再挂「记忆背景」（纯色 / 风景 / 相册图）链路：
    // 用户要求进入记忆后是纯白纸面，与首页的冷灰底 + 背景图区分开。
    // 背景相关状态（backgroundId / sceneBitmap / solidColor / userImagePath）
    // 全部移除，页面底色统一取 colors.detailSurface。
    val detailBackdrop = rememberLayerBackdrop()
    Box(Modifier.fillMaxSize()) {
        // 详情页真实背景：单独一层（只含背景、不含内容），
        // DetailSurface 玻璃采样它做高斯模糊，而不是合成底色副本。
        // 注意：这层静态常驻（玻璃每帧采样），但进度门控 alpha——
        // p=0 时全透明，不再出现「页面还没展开、白色底先铺满」。
        // 详情页真实背景层：纯白，不再需要 layerBackdrop（页面内已无玻璃要采样）。
        // 仍然按 containerBackdropAlpha 门控——它要铺满整屏，
        // 必须比容器晚出现，否则又变成「整个窗口一起打开」。
        if (richContent) Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = com.mt.pronto.ui.containerBackdropAlpha(transitionProgress())
                }
                .background(colors.detailSurface)
        )
        CompositionLocalProvider(LocalSgPageBackdrop provides detailBackdrop) {
        // ── 页面本体：容器变换（从卡片展开）+ 背景色淡入 ──
        Box(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { rootBounds = it.boundsInWindow() }
                .sgContainerTransform(
                    progress = transitionProgress,
                    origin = { originBounds },
                    rootInWindow = { rootBounds },
                    cornerRadius = SgMotion.containerCornerRadius
                )
                .drawBehind {
                    // 容器表面直接铺纯白：不读 prefs、不解码图片，
                    // 因此不存在「首帧画近白底色、稍后才换真背景」的白板窗口。
                    val p = transitionProgress()
                    drawRect(
                        color = colors.detailSurface,
                        alpha = (p / 0.12f).coerceIn(0f, 1f)
                    )
                }
        ) {
            if (!richContent) {
                // 便宜首帧：一张有底色、无子节点的卡片。
                // 关键：progress=0 时 drawBehind 的 alpha=p/0.12 还是 0，
                // 若这里也给透明，手指按下后的头几帧屏幕上什么都没有——
                // 这正是「不跟手 / 要再点一次」的直接来源。给一张立即可见的
                // 卡片表面色，它随容器从卡片长到整屏，用户立刻看到反馈。
                // 首帧：一张立即可见的白卡。progress=0 时上面 drawBehind 的
                // alpha=p/0.12 还是 0，必须由这里补上实色，否则按下后头几帧
                // 屏幕上毫无变化——那正是「不跟手 / 要点第二次」的来源。
                Box(Modifier.fillMaxSize().background(colors.detailSurface))
            }
            if (richContent) Column(
                Modifier
                    .fillMaxSize()
                    // 内容层做两件事：按 1/s 反向缩放抵消外层的非等比压缩
                    // （否则文字会被拉成扁条），同时把显影 alpha 写进同一层。
                    // 显影从 6% 起步、61% 满，与几何长大重叠推进——
                    // 这就是 iOS zoom「边长大边看清」的节奏。
                    .sgContainerContent(
                        progress = transitionProgress,
                        origin = { originBounds },
                        rootInWindow = { rootBounds }
                    )
                    .statusBarsPadding()
            ) {
                DetailTopBar(
                    onBack = onBack,
                    onMore = { menuOpen = true }
                )
                DetailBody(
                    memory = memory,
                    onOpenImage = { viewerPath = it },
                    onDeleteImage = { path ->
                        viewModel.removeImage(memory.id, path)
                        Toast.makeText(context, "图片已删除", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // ── 右上角「更多」菜单 ──
        SgOverflowMenu(
            visible = menuOpen,
            onDismiss = { menuOpen = false }
        ) {
            DetailMenuRow(SgIcons.Edit, "编辑") {
                menuOpen = false
                onEdit(memory)
            }
            DetailMenuRow(SgIcons.Share, "分享为图片") { shareAsImage() }
            DetailMenuRow(SgIcons.AutoAwesome, "智能总结") {
                menuOpen = false
                analysisOpen = true
            }
            DetailMenuRow(
                icon = SgIcons.NotificationsActive,
                label = if (memory.realtime) "取消实时动态" else "设为实时动态"
            ) {
                menuOpen = false
                viewModel.setRealtime(memory.id, !memory.realtime)
                Toast.makeText(
                    context,
                    if (memory.realtime) "已取消实时动态" else "已设为实时动态",
                    Toast.LENGTH_SHORT
                ).show()
            }
            DetailMenuRow(SgIcons.Alarm, "添加到提醒事项") {
                menuOpen = false
                reminderOpen = true
            }
            DetailMenuRow(
                icon = SgIcons.Archive,
                label = if (memory.archived) "恢复记忆" else "归档"
            ) {
                menuOpen = false
                viewModel.setArchived(memory.id, !memory.archived)
                onBack()
            }
            if (privacyEnabled) {
                DetailMenuRow(
                    icon = SgIcons.Lock,
                    label = if (memory.privacy) "取消隐私记忆" else "设为隐私记忆"
                ) {
                    menuOpen = false
                    viewModel.setPrivacy(memory.id, !memory.privacy)
                    Toast.makeText(
                        context,
                        if (memory.privacy) "已取消隐私记忆" else "已设为隐私记忆",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            DetailMenuDivider()
            DetailMenuRow(
                icon = SgIcons.DeleteOutline,
                label = "删除",
                danger = true
            ) {
                menuOpen = false
                confirmDelete = true
            }
        }

        if (reminderOpen) {
            ReminderSettingsSheet(
                initialAt = memory.reminderAt,
                initialLeadMin = memory.reminderLeadMin,
                initialRepeat = memory.reminderRepeat,
                onClose = { reminderOpen = false },
                onApply = { at, lead, repeat ->
                    viewModel.setReminderSchedule(memory.id, at, lead, repeat)
                    ensureNotificationPermission()
                    Toast.makeText(context, "提醒已更新", Toast.LENGTH_SHORT).show()
                }
            )
        }

        if (analysisOpen) {
            MemoryAnalysisSheet(memory = memory, onClose = { analysisOpen = false })
        }

        DeleteConfirmDialog(
            visible = confirmDelete,
            title = "删除记忆",
            message = "删除后会移入回收站，30 天内可恢复。",
            onConfirm = {
                confirmDelete = false
                // Flow 观察到记录消失后会回调 onGone，避免重复关闭
                viewModel.deleteMemory(memory.id)
            },
            onDismiss = { confirmDelete = false }
        )

        val viewing = viewerPath
        if (viewing != null) {
            SgImageViewer(
                path = viewing,
                onDismiss = { viewerPath = null },
                onDelete = {
                    viewModel.removeImage(memory.id, viewing)
                    Toast.makeText(context, "图片已删除", Toast.LENGTH_SHORT).show()
                }
            )
        }
        }
    }
}

/* ================================================================== */
/* 页面结构                                                            */
/* ================================================================== */

@Composable
private fun DetailTopBar(onBack: () -> Unit, onMore: () -> Unit) {
    // HyperOS 排版骨架：标题在下方 Hero 区，顶栏只留返回 / 更多两枚圆钮
    SgPageHeader(
        title = "",
        onBack = onBack,
        actions = {
            SgHeaderActionButton(
                icon = SgIcons.MoreHoriz,
                contentDescription = "更多",
                onClick = onMore
            )
        }
    )
}

@Composable
private fun DetailBody(
    memory: MemoryEntity,
    onOpenImage: (String) -> Unit,
    onDeleteImage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalSgColors.current
    val dateFmt = remember { SimpleDateFormat("yyyy年M月d日 HH:mm", Locale.getDefault()) }
    val title = memory.title.ifBlank {
        memory.content.lineSequence().firstOrNull { it.isNotBlank() } ?: "记忆"
    }
    val content = memory.content.ifBlank { memory.title }
    // AI / 分享批量导入可能写入重复路径：展示层也去重，避免出现多张一模一样的缩略图
    val images = remember(memory.images) {
        memory.images.filter { it.isNotBlank() }.distinct()
    }

    val hasImages = images.isNotEmpty()
    val showContent = content.isNotBlank() &&
        !(hasImages && content.trim() == title.trim())

    LazyColumn(
        modifier
            .fillMaxWidth()
            .navigationBarsPadding(),
        contentPadding = PaddingValues(horizontal = 20.dp)
    ) {
        item {
            if (hasImages) {
                Spacer(Modifier.height(16.dp))
                MemoryImageGallery(
                    images = images,
                    onOpenImage = onOpenImage,
                    onDeleteImage = onDeleteImage
                )
                Spacer(Modifier.height(20.dp))
            } else {
                Spacer(Modifier.height(16.dp))
            }
        }

        item {
            SgText(
                text = title,
                role = SgTextRole.Hero,
                color = colors.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
        item {
            Spacer(Modifier.height(8.dp))
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SgText(
                    text = dateFmt.format(Date(memory.createdAt)),
                    role = SgTextRole.Body,
                    color = colors.onSurfaceSecondary
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .size(5.dp)
                        .clip(SgShape.full)
                        .background(MemorySections.colorOf(memory.category))
                )
                Spacer(Modifier.width(4.dp))
                SgText(
                    text = MemorySections.labelOf(memory.category),
                    role = SgTextRole.Label,
                    color = colors.onSurfaceSecondary
                )
            }
        }

        if (memory.tags.isNotEmpty()) {
            item {
                Spacer(Modifier.height(12.dp))
            }
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    memory.tags.forEach { tag ->
                        Box(
                            Modifier
                                .clip(SgShape.pill)
                                .background(colors.surfaceVariant)
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            SgText(tag, role = SgTextRole.Label, color = colors.onSurfaceSecondary)
                        }
                    }
                }
            }
        }

        if (showContent) {
            item {
                Spacer(Modifier.height(24.dp))
            }
            item {
                SgText("原始输入", role = SgTextRole.TitleMedium, color = colors.onSurface)
            }
            item {
                Spacer(Modifier.height(12.dp))
            }
            item {
                DetailSurface {
                    SgText(
                        text = content,
                        role = SgTextRole.BodyLarge,
                        color = colors.onSurface
                    )
                }
            }
        }

        if (memory.birthday.isNotBlank() && BirthdayUtils.decode(memory.birthday) != null) {
            item {
                Spacer(Modifier.height(24.dp))
            }
            item {
                SgText("生日", role = SgTextRole.TitleMedium, color = colors.onSurface)
            }
            item {
                Spacer(Modifier.height(12.dp))
            }
            item {
                DetailSurface {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SgIcon(
                            SgIcons.Cake,
                            null,
                            tint = colors.onSurface,
                            size = 22.dp
                        )
                        Spacer(Modifier.width(12.dp))
                        SgText(
                            text = BirthdayUtils.display(memory.birthday),
                            role = SgTextRole.BodyLarge,
                            color = colors.onSurface
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    SgText(
                        text = BirthdayUtils.countdownText(memory.birthday),
                        role = SgTextRole.TitleXLarge,
                        color = colors.onSurface
                    )
                    Spacer(Modifier.height(8.dp))
                    SgText(
                        text = BirthdayUtils.nextDateText(memory.birthday),
                        role = SgTextRole.Label,
                        color = colors.onSurfaceSecondary
                    )
                    BirthdayUtils.ageText(memory.birthday)?.let {
                        Spacer(Modifier.height(4.dp))
                        SgText(
                            text = it,
                            role = SgTextRole.Label,
                            color = colors.onSurfaceTertiary
                        )
                    }
                }
            }
        }

        if (memory.hasReminder) {
            item {
                Spacer(Modifier.height(24.dp))
            }
            item {
                SgText("提醒", role = SgTextRole.TitleMedium, color = colors.onSurface)
            }
            item {
                Spacer(Modifier.height(12.dp))
            }
            item {
                DetailSurface {
                    SgText(
                        text = reminderLabel(memory),
                        role = SgTextRole.BodyLarge,
                        color = colors.onSurface
                    )
                }
            }
        }

        item {
            Spacer(Modifier.height(88.dp))
        }
    }
}

/** 详情页的白色卡片：浅色投影 + 发丝线，和首页卡片同一套语言。 */
@Composable
private fun DetailSurface(content: @Composable ColumnScope.() -> Unit) {
    val colors = LocalSgColors.current
    // 纯白页面上不再用玻璃卡片：白底 + 白玻璃在浅色主题里几乎不可见。
    // 改用弱表面色（surfaceVariant）做一块安静的输入面板，靠底色分层。
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceVariant, SgGlassShape.card)
            .padding(16.dp),
        content = content
    )
}

/* ================================================================== */
/* 右上角菜单                                                          */
/* ================================================================== */

@Composable
private fun DetailMenuRow(
    icon: ImageVector,
    label: String,
    danger: Boolean = false,
    onClick: () -> Unit
) {
    val colors = LocalSgColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .sgInteractive(shape = SgShape.medium, semanticRole = null, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SgIcon(
            imageVector = icon,
            contentDescription = null,
            tint = if (danger) colors.danger else colors.onSurface,
            size = 20.dp
        )
        Spacer(Modifier.width(12.dp))
        SgText(
            text = label,
            role = SgTextRole.BodyLarge,
            color = if (danger) colors.danger else colors.onSurface
        )
    }
}

@Composable
private fun DetailMenuDivider() {
    val colors = LocalSgColors.current
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .height(1.dp)
            .background(colors.hairline)
    )
}

/* ================================================================== */
/* 深度解析（AI）                                                       */
/* ================================================================== */

@Composable
private fun MemoryAnalysisSheet(memory: MemoryEntity, onClose: () -> Unit) {
    val context = LocalContext.current
    val colors = LocalSgColors.current
    var loading by remember { mutableStateOf(true) }
    var summary by remember { mutableStateOf<MemorySummary?>(null) }
    var isOffline by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableStateOf(0) }

    LaunchedEffect(memory.id, memory.updatedAt, refreshTick) {
        loading = true
        var built: MemorySummary? = null
        var offline = true
        // 任何一步抛异常（图片路径损坏、数据字段异常、AI 意外错误等）都不能让协程崩溃，
        // 否则点击「智能总结」会直接闪退。这里统一兜住，失败必然回落到本地摘要。
        runCatching {
            val title = memory.title
            val content = memory.content
            val tags = memory.tags
            val prompt = MemorySummaryKit.userPrompt(title, content, tags)
            if (AiAgent.isConfigured(context)) {
                val result = AiAgent.complete(
                    context = context,
                    messages = listOf(
                        AiAgent.ChatMessage(
                            "user",
                            prompt,
                            runCatching { memory.images }.getOrDefault(emptyList())
                                .filter { it.isNotBlank() }.distinct().take(3)
                        )
                    ),
                    systemPrompt = MemorySummaryKit.SYSTEM_PROMPT,
                    maxTokens = 900
                )
                if (result is AiAgent.AiResult.Success) {
                    built = MemorySummaryKit.parse(result.text, title, content, tags)
                    offline = false
                }
            }
        }
        if (built == null) {
            built = runCatching { MemorySummaryKit.local(memory.title, memory.content, memory.tags) }
                .getOrNull()
                ?: MemorySummary(
                    memory.title.ifBlank { "这条记忆" },
                    emptyList(),
                    "日常记录",
                    emptyList()
                )
            offline = true
        }
        summary = built
        isOffline = offline
        loading = false
    }

    SgBottomSheet(onDismiss = onClose) { dismiss ->
        SheetHeader("智能总结", onClose = dismiss)
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            if (loading || summary == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SgSpinner(size = 18.dp, color = colors.onSurfaceSecondary)
                    Spacer(Modifier.width(10.dp))
                    SgText(
                        text = "拾光正在总结这条记忆…",
                        role = SgTextRole.Body,
                        color = colors.onSurfaceSecondary
                    )
                }
            } else {
                val s = summary!!
                // 总结来源标记：本地兜底时明确告知，避免误以为联网成功。
                Row(
                    Modifier
                        .clip(SgShape.full)
                        .background(if (isOffline) colors.surfaceVariant else colors.accentSoft)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    SgText(
                        text = if (isOffline) "本地提取 · 无需联网" else "AI 智能总结",
                        role = SgTextRole.Label,
                        color = if (isOffline) colors.onSurfaceSecondary else colors.accentText
                    )
                }
                Spacer(Modifier.height(14.dp))

                SgFormCard {
                    SgFormBlock("一句话概括") {
                        SgText(
                            text = s.oneLiner,
                            role = SgTextRole.BodyLarge,
                            color = colors.onSurface,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    SgFormSeparator()
                    SgFormBlock("关键要点") {
                        s.keyPoints.forEachIndexed { index, point ->
                            SummaryPointRow(index + 1, point)
                        }
                    }
                    SgFormSeparator()
                    SgFormBlock("主题 / 情绪") {
                        Box(
                            Modifier
                                .clip(SgShape.full)
                                .background(colors.accentSoft)
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            SgText(
                                text = s.mood,
                                role = SgTextRole.Body,
                                color = colors.accentText
                            )
                        }
                    }
                    SgFormSeparator()
                    SgFormBlock("下一步") {
                        s.nextSteps.forEachIndexed { index, step ->
                            SummaryPointRow(index + 1, step)
                        }
                    }
                }

                Spacer(Modifier.height(18.dp))
                Row(
                    Modifier
                        .clip(SgShape.full)
                        .background(colors.surfaceVariant)
                        .sgInteractive(shape = SgShape.full, semanticRole = Role.Button) {
                            refreshTick++
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SgIcon(SgIcons.Refresh, "重新总结", tint = colors.onSurface, size = 16.dp)
                    Spacer(Modifier.width(8.dp))
                    SgText("重新总结", role = SgTextRole.Body, color = colors.onSurface)
                }
                if (isOffline) {
                    Spacer(Modifier.height(10.dp))
                    SgText(
                        text = "配置 AI 后可获得更深入的洞察与行动建议。",
                        role = SgTextRole.Label,
                        color = colors.onSurfaceTertiary
                    )
                }
            }
        }
    }
}

/** 总结卡片里的一条编号要点：左侧小圆号 + 右侧正文。 */
@Composable
private fun SummaryPointRow(number: Int, text: String) {
    val colors = LocalSgColors.current
    if (number > 1) Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.Top) {
        Box(
            Modifier
                .size(20.dp)
                .clip(SgShape.full)
                .background(colors.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            SgText(
                text = number.toString(),
                role = SgTextRole.Label,
                color = colors.onSurfaceSecondary
            )
        }
        Spacer(Modifier.width(10.dp))
        SgText(
            text = text,
            role = SgTextRole.Body,
            color = colors.onSurface,
            modifier = Modifier.weight(1f)
        )
    }
}

/* ================================================================== */
/* 文本工具                                                            */
/* ================================================================== */

private fun reminderLabel(memory: MemoryEntity): String {
    val fmt = SimpleDateFormat("yyyy年M月d日 HH:mm", Locale.getDefault())
    val base = fmt.format(Date(memory.reminderAt))
    val lead = if (memory.reminderLeadMin > 0) " · 提前${memory.reminderLeadMin}分钟" else ""
    val repeat = when (memory.reminderRepeat) {
        0 -> ""
        1 -> " · 每天"
        2 -> " · 每周"
        3 -> " · 每月"
        4 -> " · 每年"
        5 -> " · 每年(农历)"
        else -> if (memory.reminderRepeat >= 10) {
            " · 每${memory.reminderRepeat - 10}天"
        } else {
            ""
        }
    }
    return base + lead + repeat
}
