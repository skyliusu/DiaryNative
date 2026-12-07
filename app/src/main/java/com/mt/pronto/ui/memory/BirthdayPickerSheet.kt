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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mt.pronto.birthday.BirthdayUtils
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.SgIcon
import com.mt.pronto.ui.SgIcons
import com.mt.pronto.ui.SgShape
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextField
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.SgSwitch
import com.mt.pronto.ui.SuperellipseShape
import com.mt.pronto.ui.sgInteractive
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * 「记生日」弹层（HyperOS 风格）：左对齐大标题 + 分组卡片 + 分段控件 + 三个滚轮。
 *
 * 结果通过 [onApply] 回传编码串；[onClear] 用于移除生日。
 * 提醒不在这里设置——直接共用新建记忆里的「提醒时间」。
 */
@Composable
fun BirthdayPickerSheet(
    initialEncoded: String,
    onClose: () -> Unit,
    onApply: (encoded: String) -> Unit,
    onClear: () -> Unit
) {
    val initial = remember(initialEncoded) { BirthdayUtils.decode(initialEncoded) }
    val colors = LocalSgColors.current
    val today = remember { LocalDate.now() }
    val thisYear = today.year

    var calendar by remember { mutableStateOf(initial?.calendar ?: BirthdayUtils.CAL_SOLAR) }
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var yearIndex by remember {
        mutableStateOf(if ((initial?.year ?: 0) > 0) (initial!!.year - 1900 + 1) else 0)
    }
    // 新建时空生日默认落在今天，比默认 1月1日 更接近真实输入
    var month by remember { mutableStateOf(initial?.month ?: today.monthValue) }
    var day by remember { mutableStateOf(initial?.day ?: today.dayOfMonth) }
    var leap by remember { mutableStateOf(initial?.leap ?: false) }

    val yearValues = remember(thisYear) { listOf("不记") + (1900..thisYear).map { "${it}年" } }
    val isLunar = calendar == BirthdayUtils.CAL_LUNAR
    val monthValues = (1..12).map {
        if (isLunar) BirthdayUtils.lunarMonthName(it) else "${it}月"
    }
    val maxDay = BirthdayUtils.maxDayFor(calendar, month)
    val safeDay = day.coerceIn(1, maxDay)
    val dayValues = (1..maxDay).map {
        if (isLunar) BirthdayUtils.lunarDayName(it) else "${it}日"
    }

    fun confirm(dismiss: () -> Unit) {
        val birthYear = if (yearIndex == 0) 0 else (1900 + yearIndex - 1)
        val encoded = BirthdayUtils.encode(
            BirthdayUtils.Birthday(
                calendar = calendar,
                year = birthYear,
                month = month,
                day = safeDay,
                leap = isLunar && leap,
                name = name
            )
        )
        onApply(encoded)
        dismiss()
    }

    SgBottomSheet(onDismiss = onClose) { dismiss ->
        // 头部：HyperOS 的「大标题左对齐 + 右上动作」。标题缩进到 16dp，
        // 与下面小节标题、卡片内文字左边缘对齐（sheet 本身还有 12dp 内边距）。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                SgText("记生日", role = SgTextRole.TitleXLarge, color = colors.onSurface)
                Spacer(Modifier.height(3.dp))
                SgText(
                    "提醒时间沿用新建记忆里的设置",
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
                    .background(colors.surfaceVariant, SgShape.full)
                    .sgInteractive(
                        shape = SgShape.full,
                        semanticRole = null,
                        onClick = { confirm(dismiss) }
                    ),
                contentAlignment = Alignment.Center
            ) {
                SgIcon(SgIcons.Check, "保存", tint = colors.onSurface, size = 22.dp)
            }
        }

        Spacer(Modifier.height(10.dp))

        // 名字 / 历法 / 生日 收进同一张带描边的卡片，段与段之间用发丝线分开。
        // 之前是三张无边框卡片各自浮着，标题散在卡外，看起来是一片。
        SgFormCard {
            SgFormBlock("TA 的名字") {
                SgTextField(
                    value = name,
                    onValueChange = { name = it.filter { ch -> ch != '|' && ch != '\n' && ch != '\r' } },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = "例如：妈妈 / 小宇",
                    singleLine = true,
                    shape = SgShape.medium
                )
            }

            SgFormSeparator()

            SgFormBlock("历法") {
                SgFormSegmented(
                    options = listOf("阳历（公历）", "农历"),
                    selectedIndex = if (isLunar) 1 else 0,
                    onSelect = { index ->
                        val next =
                            if (index == 1) BirthdayUtils.CAL_LUNAR else BirthdayUtils.CAL_SOLAR
                        if (next != calendar) {
                            leap = false
                            calendar = next
                            day = day.coerceIn(1, BirthdayUtils.maxDayFor(next, month))
                        }
                    }
                )
            }

            SgFormSeparator()

            SgFormBlock("生日") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BdWheel(
                        values = yearValues,
                        selectedIndex = yearIndex.coerceIn(0, yearValues.lastIndex),
                        onSelected = { yearIndex = it },
                        label = "出生年",
                        modifier = Modifier.weight(1.25f)
                    )
                    BdWheel(
                        values = monthValues,
                        selectedIndex = (month - 1).coerceIn(0, monthValues.lastIndex),
                        onSelected = {
                            month = it + 1
                            day = day.coerceIn(1, BirthdayUtils.maxDayFor(calendar, month))
                        },
                        label = "月",
                        modifier = Modifier.weight(1f)
                    )
                    BdWheel(
                        values = dayValues,
                        selectedIndex = (safeDay - 1).coerceIn(0, dayValues.lastIndex),
                        onSelected = { day = (it + 1).coerceIn(1, maxDay) },
                        label = "日",
                        modifier = Modifier.weight(1f)
                    )
                }
                // 结果预览：滚轮下方直接回显成一句话，避免「选了但不知道对不对」
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 40.dp)
                        .clip(SuperellipseShape(14.dp))
                        .background(colors.surfaceVariant, SuperellipseShape(14.dp))
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SgIcon(SgIcons.Cake, null, tint = colors.onSurface, size = 16.dp)
                    Spacer(Modifier.width(8.dp))
                    SgText(
                        previewText(calendar, yearIndex, month, safeDay, leap).orEmpty(),
                        role = SgTextRole.BodyLarge,
                        color = colors.onSurface
                    )
                }
            }

            if (isLunar) {
                SgFormSeparator()
                SgFormBlock("闰月") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 44.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            SgText(
                                "生日在闰月",
                                role = SgTextRole.BodyLarge,
                                color = colors.onSurface
                            )
                            Spacer(Modifier.height(2.dp))
                            SgText(
                                "没有闰月的年份自动按普通月过",
                                role = SgTextRole.Label,
                                color = colors.onSurfaceTertiary
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        SgSwitch(checked = leap, onCheckedChange = { leap = it })
                    }
                }
            }

            if (initialEncoded.isNotBlank()) {
                SgFormSeparator()
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(SuperellipseShape(14.dp))
                        .sgInteractive(
                            shape = SuperellipseShape(14.dp),
                            semanticRole = null,
                            onClick = { onClear(); dismiss() }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    SgText("移除生日", role = SgTextRole.BodyLarge, color = colors.danger)
                }
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

/** 把「出生年 + 月 + 日 + 历法」翻成一句话预览。 */
private fun previewText(
    calendar: Int,
    yearIndex: Int,
    month: Int,
    day: Int,
    leap: Boolean
): String? {
    val isLunar = calendar == BirthdayUtils.CAL_LUNAR
    val monthText = if (isLunar) BirthdayUtils.lunarMonthName(month) else "${month}月"
    val dayText = if (isLunar) BirthdayUtils.lunarDayName(day) else "${day}日"
    val leapText = if (isLunar && leap) "闰" else ""
    return when {
        !isLunar && yearIndex > 0 -> "${1900 + yearIndex - 1}年${monthText}${dayText}"
        !isLunar -> "每年${monthText}${dayText}"
        yearIndex > 0 -> "农历 ${1900 + yearIndex - 1}年${leapText}${monthText}${dayText}"
        else -> "每年农历${leapText}${monthText}${dayText}"
    }
}

/**
 * 生日滚轮：5 项可见 + 中心高亮条。自绘简版（ReminderSettingsSheet 的 NumberWheel 是
 * private，不能跨文件复用）。
 *
 * 中心项判定：顶部 `contentPadding` 已把第一项推到视口中心，
 * 所以中心项 = firstVisibleItemIndex + 四舍五入(scrollOffset / itemHeight)，
 * **不能再加 centerOffset**。早期版本多加了它，导致弹层一打开就比设定值大 1
 * （选「不记 / 1月 / 1日」实际显示成「1900年 / 2月 / 2日」）。
 */
@Composable
private fun BdWheel(
    values: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    label: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalSgColors.current
    val density = LocalDensity.current
    val itemHeight = 40.dp
    val itemPx = with(density) { itemHeight.roundToPx() }
    val visible = 5
    val centerOffset = (visible - 1) / 2
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = selectedIndex.coerceIn(0, values.lastIndex)
    )
    val scope = rememberCoroutineScope()

    // 拖动过程中不回写；手指抬起后一次做完「读数 + 吸附」，
    // 分成两个 effect 会在停手那一帧互相抢滚动位置。
    LaunchedEffect(
        selectedIndex,
        listState.isScrollInProgress,
        listState.firstVisibleItemIndex,
        listState.firstVisibleItemScrollOffset
    ) {
        if (listState.isScrollInProgress) return@LaunchedEffect
        val idx = (listState.firstVisibleItemIndex +
            if (listState.firstVisibleItemScrollOffset >= itemPx / 2) 1 else 0)
            .coerceIn(0, values.lastIndex)
        if (idx != selectedIndex) {
            // 以用户实际停下的那一项为准
            onSelected(idx)
        } else if (listState.firstVisibleItemScrollOffset != 0) {
            // 停歪了：轻轻吸附回中心
            listState.animateScrollToItem(selectedIndex)
        }
    }

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .height(itemHeight * visible)
                .fillMaxWidth()
                .clip(SuperellipseShape(22.dp))
        ) {
            // 中心高亮：比整项窄一点，露出左右呼吸感
            Box(
                Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .padding(horizontal = 3.dp)
                    .height(itemHeight - 4.dp)
                    .clip(SuperellipseShape(16.dp))
                    .background(colors.surfaceVariant, SuperellipseShape(16.dp))
            )
            // 不画上下渐隐层：卡片是实色，压一层 surface 会露出色块。
            // 立体感由「离中心越远越淡」的文字透明度承担。
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(vertical = itemHeight * centerOffset),
                modifier = Modifier.fillMaxSize()
            ) {
                itemsIndexed(values) { i, v ->
                    val distance = kotlin.math.abs(i - selectedIndex)
                    val itemColor = when {
                        distance == 0 -> colors.onSurface
                        distance == 1 -> colors.onSurfaceSecondary
                        else -> colors.onSurfaceTertiary.copy(alpha = 0.55f)
                    }
                    Box(
                        Modifier
                            .height(itemHeight)
                            .fillMaxWidth()
                            .sgInteractive(
                                semanticRole = null,
                                showHover = false,
                                onClick = {
                                    scope.launch {
                                        listState.animateScrollToItem(i.coerceIn(0, values.lastIndex))
                                    }
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        SgText(
                            v,
                            role = if (distance == 0) SgTextRole.TitleMedium else SgTextRole.Body,
                            color = itemColor,
                            fontWeight = if (distance == 0) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        SgText(label, role = SgTextRole.Label, color = colors.onSurfaceTertiary)
    }
}
