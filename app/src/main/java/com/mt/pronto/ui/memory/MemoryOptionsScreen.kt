package com.mt.pronto.ui.memory

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.mt.pronto.birthday.BirthdayUtils
import com.mt.pronto.data.db.GroupEntity
import com.mt.pronto.data.db.MemorySections
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.SgIcon
import com.mt.pronto.ui.SgPageHeader
import com.mt.pronto.ui.SgIcons
import com.mt.pronto.ui.SgShape
import com.mt.pronto.ui.SgSwitch
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextField
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.SuperellipseShape
import com.mt.pronto.ui.sgInteractive
import com.mt.pronto.ui.sgPageContainer
import com.mt.pronto.ui.transitionEnter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 新建记忆的「更多选项」二级页。
 *
 * 视觉：与设置子页同一套白底极简语言 —— 纯白纸面、无卡片、只有发丝线分隔、
 * 左上无底色返回钮 + 左对齐大标题。整页从右侧滑入，盖在新建记忆表单之上，
 * 状态仍由 [NewMemorySheet] 持有，这里只读写。
 */
@Composable
fun MemoryOptionsScreen(
    title: String,
    onTitleChange: (String) -> Unit,
    categoryId: String,
    onCategoryChange: (String) -> Unit,
    groups: List<GroupEntity>,
    groupId: Long,
    onGroupChange: (Long) -> Unit,
    realtime: Boolean,
    onRealtimeChange: (Boolean) -> Unit,
    privacyFeatureOn: Boolean,
    privacy: Boolean,
    onPrivacyChange: (Boolean) -> Unit,
    reminderAt: Long,
    reminderLeadMin: Int,
    reminderRepeat: Int,
    onReminderChange: (at: Long, leadMin: Int, repeat: Int) -> Unit,
    birthday: String,
    onBirthdayChange: (String) -> Unit,
    onBack: () -> Unit
) {
    val colors = LocalSgColors.current
    val pageBg = colors.bg

    var categoryExpanded by remember { mutableStateOf(false) }
    var groupExpanded by remember { mutableStateOf(false) }
    var reminderSheetOpen by remember { mutableStateOf(false) }
    var birthdaySheetOpen by remember { mutableStateOf(false) }

    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, transitionEnter()) }

    // 系统返回优先关掉本页，而不是关掉整个新建记忆
    BackHandler(enabled = true) { onBack() }

    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = appear.value
                translationX = (1f - appear.value) * 48.dp.toPx()
            }
            // 铺满整屏（含状态栏）：本页是全屏二级页，不再搭表单 inset 的便车，
            // 背景用颜色 alpha 淡入，安全区避让交给内容层。
            .background(pageBg)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Column(Modifier.sgPageContainer()) {
            // ── 顶栏：HyperOS 排版骨架，与设置 / 工具箱同一套网格 ──
            SgPageHeader(title = "更多选项", onBack = onBack)

            LazyColumn(
                Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(start = 20.dp, top = 8.dp, end = 20.dp)
            ) {
                // ── 标题 ──
                item {
                    OptionsGroup("标题") {
                        SgTextField(
                            value = title,
                            onValueChange = { onTitleChange(it.replace("\n", " ").take(40)) },
                            placeholder = "留空自动取正文首行",
                            singleLine = true,
                            shape = SuperellipseShapeLocal
                        )
                        Spacer(Modifier.height(6.dp))
                        SgText(
                            "${title.length}/40",
                            role = SgTextRole.Label,
                            color = colors.onSurfaceTertiary,
                            modifier = Modifier.padding(start = 2.dp)
                        )
                    }
                }

                item {
                    Spacer(Modifier.height(20.dp))
                }

                // ── 分类 ──
                item {
                    OptionsGroup("分类") {
                        OptionsRow(
                            label = "分类",
                            value = MemorySections.labelOf(categoryId),
                            trailingIcon = if (categoryExpanded) SgIcons.ChevronDown else SgIcons.ChevronRight,
                            onClick = { categoryExpanded = !categoryExpanded }
                        )
                        if (categoryExpanded) {
                            MemorySections.all.forEach { section ->
                                OptionsDivider()
                                Spacer(Modifier.height(8.dp))
                                SgText(
                                    section.label,
                                    role = SgTextRole.Label,
                                    color = colors.onSurfaceTertiary,
                                    modifier = Modifier.padding(start = 2.dp, bottom = 4.dp)
                                )
                                section.categories.forEach { category ->
                                    CategoryOptionRow(
                                        label = category.label,
                                        dotColor = category.color,
                                        selected = category.id == categoryId,
                                        onClick = {
                                            onCategoryChange(category.id)
                                            categoryExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                        if (categoryId == MemorySections.BIRTHDAY_ID) {
                            OptionsDivider()
                            OptionsRow(
                                label = "生日日期",
                                value = birthday.takeIf { it.isNotBlank() }
                                    ?.let { BirthdayUtils.display(it) }
                                    ?: "选择具体的出生年月日",
                                valueTint = if (birthday.isBlank()) colors.onSurfaceTertiary else colors.onSurfaceSecondary,
                                trailingIcon = SgIcons.ChevronRight,
                                onClick = { birthdaySheetOpen = true }
                            )
                        }
                    }
                }

                item {
                    Spacer(Modifier.height(20.dp))
                }

                // ── 分组 ──
                item {
                    OptionsGroup("分组") {
                        OptionsRow(
                            label = "归属分组",
                            value = groups.firstOrNull { it.id == groupId }?.name ?: "未分组",
                            trailingIcon = if (groupExpanded) SgIcons.ChevronDown else SgIcons.ChevronRight,
                            onClick = { groupExpanded = !groupExpanded }
                        )
                        if (groupExpanded) {
                            OptionsDivider()
                            GroupOptionRow(
                                label = "未分组",
                                selected = groupId == 0L,
                                onClick = { onGroupChange(0L); groupExpanded = false }
                            )
                            groups.forEach { group ->
                                GroupOptionRow(
                                    label = group.name,
                                    selected = group.id == groupId,
                                    onClick = { onGroupChange(group.id); groupExpanded = false }
                                )
                            }
                        }
                    }
                }

                item {
                    Spacer(Modifier.height(20.dp))
                }

                // ── 选项 ──
                item {
                    OptionsGroup("选项") {
                        OptionsSwitchRow(
                            label = "实时动态",
                            subtitle = "在记忆首页置顶并标记为实时",
                            checked = realtime,
                            onCheckedChange = onRealtimeChange
                        )
                        if (privacyFeatureOn) {
                            OptionsDivider()
                            OptionsSwitchRow(
                                label = "隐私记忆",
                                subtitle = "标记为隐私，在首页隐藏、需验证查看",
                                checked = privacy,
                                onCheckedChange = onPrivacyChange
                            )
                        }
                        OptionsDivider()
                        OptionsRow(
                            label = "提醒时间",
                            value = if (reminderAt > 0L) optionsReminderText(reminderAt) else "未设置",
                            valueTint = if (reminderAt > 0L) colors.onSurface else colors.onSurfaceTertiary,
                            trailing = {
                                if (reminderAt > 0L) {
                                    Box(
                                        Modifier
                                            .size(36.dp)
                                            .clip(SgShape.full)
                                            .sgInteractive(
                                                shape = SgShape.full,
                                                semanticRole = null,
                                                onClick = { onReminderChange(0L, 0, 0) }
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Box(
                                            Modifier
                                                .size(22.dp)
                                                .background(colors.surfaceVariant, SgShape.full),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            SgIcon(
                                                SgIcons.Close,
                                                "清除提醒",
                                                tint = colors.onSurfaceSecondary,
                                                size = 13.dp
                                            )
                                        }
                                    }
                                } else {
                                    SgIcon(
                                        SgIcons.ChevronRight,
                                        null,
                                        tint = colors.onSurfaceTertiary,
                                        size = 18.dp
                                    )
                                }
                            },
                            onClick = { reminderSheetOpen = true }
                        )
                    }
                }

                item {
                    Spacer(Modifier.height(40.dp))
                }
            }
        }
    }

    if (reminderSheetOpen) {
        ReminderSettingsSheet(
            initialAt = reminderAt,
            initialLeadMin = reminderLeadMin,
            initialRepeat = reminderRepeat,
            onClose = { reminderSheetOpen = false },
            onApply = { at, lead, repeat ->
                onReminderChange(at, lead, repeat)
            }
        )
    }
    if (birthdaySheetOpen) {
        BirthdayPickerSheet(
            initialEncoded = birthday,
            onClose = { birthdaySheetOpen = false },
            onApply = { encoded -> onBirthdayChange(encoded) },
            onClear = { onBirthdayChange("") }
        )
    }
}

private val SuperellipseShapeLocal = SuperellipseShape(14.dp)

/** 新拟态小节：标题 + 凸面卡片，内部靠发丝线分隔。 */
@Composable
private fun OptionsGroup(title: String, content: @Composable () -> Unit) {
    val colors = LocalSgColors.current
    Column(Modifier.fillMaxWidth()) {
        SgText(
            title,
            role = SgTextRole.Label,
            color = colors.onSurfaceTertiary,
            modifier = Modifier.padding(start = 2.dp, bottom = 6.dp)
        )
        Column(
            Modifier
                .fillMaxWidth()
                .background(colors.cardSurface, SgShape.large)
                .padding(horizontal = 14.dp, vertical = 4.dp)
        ) {
            content()
        }
    }
}

@Composable
private fun OptionsRow(
    label: String,
    value: String = "",
    valueTint: Color? = null,
    trailingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    val colors = LocalSgColors.current
    val base = Modifier
        .fillMaxWidth()
        .heightIn(min = 52.dp)
    Row(
        modifier = if (onClick != null) {
            base
                .clip(SgShape.medium)
                .sgInteractive(shape = SgShape.medium, semanticRole = null, onClick = onClick)
        } else {
            base
        }.padding(horizontal = 2.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SgText(
            label,
            role = SgTextRole.BodyLarge,
            color = colors.onSurface,
            modifier = Modifier.weight(1f)
        )
        if (value.isNotEmpty()) {
            Spacer(Modifier.width(12.dp))
            SgText(
                value,
                role = SgTextRole.Body,
                color = valueTint ?: colors.onSurfaceSecondary,
                maxLines = 1
            )
        }
        if (trailing != null) {
            Spacer(Modifier.width(4.dp))
            trailing()
        } else if (trailingIcon != null) {
            Spacer(Modifier.width(4.dp))
            SgIcon(trailingIcon, null, tint = colors.onSurfaceTertiary, size = 18.dp)
        }
    }
}

@Composable
private fun OptionsSwitchRow(
    label: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = LocalSgColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(horizontal = 2.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            SgText(label, role = SgTextRole.BodyLarge, color = colors.onSurface)
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                SgText(subtitle, role = SgTextRole.Label, color = colors.onSurfaceTertiary)
            }
        }
        Spacer(Modifier.width(12.dp))
        SgSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun CategoryOptionRow(
    label: String,
    dotColor: Color,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalSgColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .clip(SgShape.medium)
            .sgInteractive(shape = SgShape.medium, semanticRole = null, onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(10.dp)
                .clip(SgShape.full)
                .background(dotColor)
        )
        Spacer(Modifier.width(12.dp))
        SgText(
            label,
            role = SgTextRole.BodyLarge,
            color = colors.onSurface,
            modifier = Modifier.weight(1f)
        )
        if (selected) {
            SgIcon(SgIcons.Check, "已选中", tint = colors.onSurface, size = 18.dp)
        }
    }
}

@Composable
private fun GroupOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalSgColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .clip(SgShape.medium)
            .sgInteractive(shape = SgShape.medium, semanticRole = null, onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically
    ) {
        SgText(
            label,
            role = SgTextRole.BodyLarge,
            color = colors.onSurface,
            modifier = Modifier.weight(1f)
        )
        if (selected) {
            SgIcon(SgIcons.Check, "已选中", tint = colors.onSurface, size = 18.dp)
        }
    }
}

@Composable
private fun OptionsDivider() {
    val colors = LocalSgColors.current
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp)
            .height(1.dp)
            .background(colors.hairline)
    )
}

private fun optionsReminderText(at: Long): String =
    SimpleDateFormat("M月d日 HH:mm", Locale.getDefault()).format(Date(at))
