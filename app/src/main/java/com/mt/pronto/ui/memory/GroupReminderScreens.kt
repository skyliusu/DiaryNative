package com.mt.pronto.ui.memory

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mt.pronto.data.db.GroupEntity
import com.mt.pronto.data.db.MemoryEntity
import com.mt.pronto.data.db.MemorySections
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.SgDialog
import com.mt.pronto.ui.SgIcon
import com.mt.pronto.ui.SgShape
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.SgTextField
import com.mt.pronto.ui.SecondaryButton
import com.mt.pronto.ui.DangerButton
import com.mt.pronto.ui.memory.SheetHeader
import com.mt.pronto.ui.memory.SgBottomSheet
import com.mt.pronto.ui.motion.rememberScrollToTopState
import com.mt.pronto.ui.sgInteractive
import com.mt.pronto.viewmodel.MemoryViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.mt.pronto.ui.SgIcons

/**
 * 分组页：分组卡片列表（名称 + 组内记忆数），空态带「添加第一个分组」。
 */
@Composable
fun GroupsScreen(
    viewModel: MemoryViewModel,
    onOpenSettings: () -> Unit,
    onOpenGroup: (Long) -> Unit,
    /** 底栏双击回顶：每次自增把列表滚回顶部。 */
    scrollTopRequest: Int = 0,
    onSheetActive: (Boolean) -> Unit = {}
) {
    val colors = LocalSgColors.current
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    // 用未筛选的未归档列表计数，避免记忆页分组筛选影响各分组条数
    val memories by viewModel.activeMemories.collectAsStateWithLifecycle()
    val listState = rememberScrollToTopState(scrollTopRequest)

    var editorOpen by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<GroupEntity?>(null) }
    var deleting by remember { mutableStateOf<GroupEntity?>(null) }
    var menuOpen by remember { mutableStateOf(false) }

    // 编辑弹层打开时，返回键先关弹层
    BackHandler(enabled = editorOpen) {
        editorOpen = false
        editing = null
    }

    // 弹层打开时通知壳层隐藏悬浮底栏：底栏绘制在页面之上，会压住弹层底部输入区
    LaunchedEffect(editorOpen) { onSheetActive(editorOpen) }
    DisposableEffect(Unit) { onDispose { onSheetActive(false) } }

    Box(Modifier.fillMaxSize()) {
        MemoryPageScaffold(
            title = "分组",
            actions = listOf(
                SgIcons.MoreHoriz to "更多"
            ),
            onAction = { menuOpen = true }
        ) {
            if (groups.isEmpty()) {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f)) {
                        CheckEmptyState(
                            title = "暂无分组",
                            subtitle = "新增的记忆将按照描述被添加到合适的分组",
                            actionText = "添加第一个分组",
                            onAction = { editorOpen = true }
                        )
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 20.dp, end = 20.dp,
                        top = LocalSgTopBarInset.current + 10.dp, bottom = 120.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(groups, key = { it.id }) { group ->
                        val count = memories.count { it.groupId == group.id }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(colors.cardSurface, SgShape.large)
                                .sgInteractive(shape = SgShape.large, onClick = {
                                    onOpenGroup(group.id)
                                })
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .background(colors.surfaceVariant, SgShape.full),
                                contentAlignment = Alignment.Center
                            ) {
                                SgIcon(
                                    SgIcons.Folder,
                                    null,
                                    tint = colors.onSurface,
                                    size = 20.dp
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                SgText(group.name, role = SgTextRole.BodyLarge, color = colors.onSurface)
                                Spacer(Modifier.height(2.dp))
                                SgText(
                                    "$count 条记忆",
                                    role = SgTextRole.Label,
                                    color = colors.onSurfaceSecondary
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(SgShape.full)
                                    .sgInteractive(
                                        shape = SgShape.full,
                                        semanticRole = null,
                                        onClick = {
                                            editing = group
                                            editorOpen = true
                                        }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                SgIcon(
                                    SgIcons.Edit,
                                    "重命名分组",
                                    tint = colors.onSurfaceTertiary,
                                    size = 18.dp
                                )
                            }
                            SgIcon(
                                SgIcons.ChevronRight,
                                null,
                                tint = colors.onSurfaceTertiary,
                                size = 20.dp
                            )
                        }
                    }
                }
            }
        }

        // 统一走 SgOverflowMenu：遮罩淡入淡出，菜单从右上角按钮处放大展开
        SgOverflowMenu(
            visible = menuOpen,
            onDismiss = { menuOpen = false }
        ) {
            MenuRowLite(SgIcons.MoreHoriz, "设置") {
                menuOpen = false
                onOpenSettings()
            }
        }
    }

    // 新建 / 重命名分组
    if (editorOpen) {
        GroupEditorSheet(
            initialName = editing?.name ?: "",
            onClose = { editorOpen = false; editing = null },
            onSave = { name ->
                val target = editing
                if (target == null) {
                    viewModel.createGroup(name) { editorOpen = false; editing = null }
                } else {
                    viewModel.renameGroup(target.id, name)
                    editorOpen = false
                    editing = null
                }
            },
            onDelete = editing?.let { target ->
                {
                    editorOpen = false
                    editing = null
                    deleting = target
                }
            }
        )
    }

    // 删除确认（visible 驱动：退场动画期间 deleting 已清空，标题由 SgDialog 锁定）
    SgDialog(
        visible = deleting != null,
        onDismiss = { deleting = null },
        title = "删除分组「${deleting?.name ?: ""}」？",
        message = "组内记忆将回到未分组，不会丢失。",
        confirmButton = {
            DangerButton(text = "删除", onClick = {
                deleting?.let { viewModel.deleteGroup(it.id) }
                deleting = null
            }, modifier = Modifier.fillMaxWidth())
        },
        dismissButton = {
            SecondaryButton(text = "取消", onClick = { deleting = null }, modifier = Modifier.fillMaxWidth())
        }
    )
}

@Composable
private fun MenuRowLite(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    val colors = LocalSgColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .sgInteractive(shape = SgShape.medium, semanticRole = null, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SgIcon(icon, null, tint = colors.onSurface, size = 20.dp)
        Spacer(Modifier.width(12.dp))
        SgText(label, role = SgTextRole.BodyLarge, color = colors.onSurface)
    }
}

/** 分组编辑弹层：名称输入 + 保存。 */
@Composable
private fun GroupEditorSheet(
    initialName: String,
    onClose: () -> Unit,
    onSave: (String) -> Unit,
    onDelete: (() -> Unit)? = null
) {
    val colors = LocalSgColors.current
    var name by remember { mutableStateOf(initialName) }
    SgBottomSheet(onDismiss = onClose) { dismiss ->
        SheetHeader(
            title = if (initialName.isBlank()) "新建分组" else "重命名分组",
            onClose = dismiss,
            onConfirm = { onSave(name) },
            confirmEnabled = name.isNotBlank()
        )
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            SheetSectionLabel("名称")
            SgTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = "例如：账号资料",
                singleLine = true
            )
            if (onDelete != null) {
                Spacer(Modifier.height(16.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(SgShape.large)
                        .sgInteractive(
                            shape = SgShape.large,
                            semanticRole = null,
                            onClick = onDelete
                        )
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    SgText("删除该分组", role = SgTextRole.BodyLarge, color = colors.danger)
                }
            }
        }
    }
}

/**
 * 提醒事项页：有提醒时间的记忆列表，空态与视频版一致。
 */
@Composable
fun RemindersScreen(
    viewModel: MemoryViewModel,
    onOpenSettings: () -> Unit,
    onOpenMemory: (MemoryEntity) -> Unit,
    /** 底栏双击回顶：每次自增把列表滚回顶部。 */
    scrollTopRequest: Int = 0
) {
    val colors = LocalSgColors.current
    val reminders by viewModel.reminders.collectAsStateWithLifecycle()
    val listState = rememberScrollToTopState(scrollTopRequest)
    var menuOpen by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        MemoryPageScaffold(
            title = "提醒事项",
            actions = listOf(
                SgIcons.MoreHoriz to "更多"
            ),
            onAction = { menuOpen = true }
        ) {
            if (reminders.isEmpty()) {
                CheckEmptyState(
                    title = "暂无提醒事项",
                    subtitle = "设置提醒时间的记忆将显示在这里"
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 20.dp, end = 20.dp,
                        top = LocalSgTopBarInset.current + 10.dp, bottom = 120.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(reminders, key = { it.id }) { memory ->
                        ReminderCard(
                            memory = memory,
                            onClear = { viewModel.setReminder(memory.id, 0L) },
                            onOpen = { onOpenMemory(memory) }
                        )
                    }
                }
            }
        }

        // 统一走 SgOverflowMenu：遮罩淡入淡出，菜单从右上角按钮处放大展开
        SgOverflowMenu(
            visible = menuOpen,
            onDismiss = { menuOpen = false }
        ) {
            MenuRowLite(SgIcons.MoreHoriz, "设置") {
                menuOpen = false
                onOpenSettings()
            }
        }
    }
}

/** 提醒卡片：提醒时间高亮 + 内容 + 清除提醒。 */
@Composable
private fun ReminderCard(memory: MemoryEntity, onClear: () -> Unit, onOpen: () -> Unit) {
    val colors = LocalSgColors.current
    val fmt = remember { SimpleDateFormat("M月d日 HH:mm", Locale.getDefault()) }
    val categoryLabel = MemorySections.labelOf(memory.category)
    val categoryColor = MemorySections.colorOf(memory.category)
    val overdue = memory.reminderAt in 1..System.currentTimeMillis()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.cardSurface, SgShape.large)
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(SgShape.full)
                    .background(categoryColor)
            )
            Spacer(Modifier.width(6.dp))
            SgText(categoryLabel, role = SgTextRole.Label, color = colors.onSurfaceSecondary)
            Spacer(Modifier.weight(1f))
            val repeatLabel = when (memory.reminderRepeat) {
                0 -> null; 1 -> "每天"; 2 -> "每周"; 3 -> "每月"; 4 -> "每年"
                else -> if (memory.reminderRepeat >= 10) "每${memory.reminderRepeat - 10}天" else null
            }
            SgText(
                (if (overdue) "已过期 · " else "") + fmt.format(Date(memory.reminderAt)) +
                    (repeatLabel?.let { " · $it" } ?: ""),
                role = SgTextRole.Label,
                color = if (overdue) colors.danger else colors.onSurfaceTertiary
            )
        }
        Spacer(Modifier.height(8.dp))
        SgText(
            text = memory.content.ifBlank { memory.title },
            role = SgTextRole.BodyLarge,
            color = colors.onSurface,
            maxLines = 4
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .clip(SgShape.full)
                    .background(colors.surfaceVariant, SgShape.full)
                    .sgInteractive(shape = SgShape.full, onClick = onOpen)
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                SgText("打开", role = SgTextRole.Label, color = colors.onSurfaceSecondary)
            }
            Box(
                modifier = Modifier
                    .clip(SgShape.full)
                    .background(colors.surfaceVariant, SgShape.full)
                    .sgInteractive(shape = SgShape.full, onClick = onClear)
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                SgText("标记完成", role = SgTextRole.Label, color = colors.onSurfaceSecondary)
            }
        }
    }
}
