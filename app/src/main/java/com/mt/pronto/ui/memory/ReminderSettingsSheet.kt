package com.mt.pronto.ui.memory

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.PrimaryButton
import com.mt.pronto.ui.SgDialog
import com.mt.pronto.ui.SgIcon
import com.mt.pronto.ui.SgShape
import com.mt.pronto.ui.SuperellipseShape
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.SgTextField
import com.mt.pronto.ui.sgInteractive
import com.mt.pronto.ui.glassConvex
import com.mt.pronto.ui.sgSurface
import java.util.Calendar
import com.mt.pronto.ui.SgIcons

/**
 * 提醒设置弹层（仿系统级滚轮选择器）：
 * 日期（年/月/日）+ 时间（时/分）滚轮，外加上「提前提醒」与「重复」两段选择。
 *
 * 确认后把【目标时刻 + 提前量(分钟) + 重复规则】回传给上层。
 */
@Composable
fun ReminderSettingsSheet(
    initialAt: Long,
    initialLeadMin: Int = 0,
    initialRepeat: Int = 0,
    onClose: () -> Unit,
    onApply: (at: Long, leadMin: Int, repeat: Int) -> Unit
) {
    val context = LocalContext.current
    val colors = LocalSgColors.current

    val base = Calendar.getInstance().apply {
        timeInMillis = if (initialAt > 0) initialAt else System.currentTimeMillis() + 3_600_000L
    }
    val years = (2020..2035).toList()

    var yearIdx by remember { mutableStateOf(years.indexOf(base.get(Calendar.YEAR)).coerceAtLeast(0)) }
    var monthIdx by remember { mutableStateOf(base.get(Calendar.MONTH)) }            // 0..11
    var dayIdx by remember { mutableStateOf(base.get(Calendar.DAY_OF_MONTH) - 1) }   // 0..days-1
    var hourIdx by remember { mutableStateOf(base.get(Calendar.HOUR_OF_DAY)) }       // 0..23
    var minuteIdx by remember { mutableStateOf(base.get(Calendar.MINUTE)) }           // 0..59

    val dayCount = daysInMonth(years[yearIdx], monthIdx + 1)
    val dayValues = (1..dayCount).map { it.toString() }
    // 年月变化导致当月天数变少时，把「日」裁剪回合法范围
    LaunchedEffect(yearIdx, monthIdx) {
        val max = daysInMonth(years[yearIdx], monthIdx + 1)
        if (dayIdx > max - 1) dayIdx = max - 1
    }

    // ── 提前提醒 ──
    var leadIdx by remember { mutableStateOf(leadIndexFromMin(initialLeadMin)) }
    var customLeadMin by remember { mutableStateOf(if (initialLeadMin > 0 && leadIndexFromMin(initialLeadMin) == 5) initialLeadMin else 10) }
    var showLeadDialog by remember { mutableStateOf(false) }
    var pendingLeadIdx by remember { mutableStateOf(leadIdx) }

    // ── 重复 ──
    var repeatIdx by remember { mutableStateOf(repeatIndexFromValue(initialRepeat)) }
    var customRepeatDays by remember { mutableStateOf(if (initialRepeat >= 10) initialRepeat - 10 else 2) }
    var showRepeatDialog by remember { mutableStateOf(false) }
    var pendingRepeatIdx by remember { mutableStateOf(repeatIdx) }

    fun confirm() {
        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, years[yearIdx])
            set(Calendar.MONTH, monthIdx)
            set(Calendar.DAY_OF_MONTH, dayIdx + 1)
            set(Calendar.HOUR_OF_DAY, hourIdx)
            set(Calendar.MINUTE, minuteIdx)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val at = cal.timeInMillis
        if (at <= System.currentTimeMillis()) {
            Toast.makeText(context, "提醒时间需晚于当前时间", Toast.LENGTH_SHORT).show()
            return
        }
        val lead = when {
            leadIdx in 0..4 -> leadOptions[leadIdx].minutes
            leadIdx == 5 -> customLeadMin
            else -> 0
        }
        val rep = when {
            repeatIdx in 0..4 -> repeatOptions[repeatIdx].value
            repeatIdx == 5 -> 10 + customRepeatDays
            else -> 0
        }
        onApply(at, lead, rep)
        onClose()
    }

    SgBottomSheet(onDismiss = onClose) { dismiss ->
        SheetHeader(
            title = "提醒设置",
            onClose = dismiss,
            onConfirm = { confirm() }
        )

        // 日期滚轮
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            LabeledWheel("年", years.map { it.toString() }, yearIdx) { yearIdx = it }
            LabeledWheel("月", (1..12).map { it.toString() }, monthIdx) { monthIdx = it }
            LabeledWheel("日", dayValues, dayIdx) { dayIdx = it }
        }

        Spacer(Modifier.height(4.dp))

        // 时间滚轮
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            LabeledWheel("时", (0..23).map { it.toString().padStart(2, '0') }, hourIdx) { hourIdx = it }
            SgText(":", role = SgTextRole.BodyLarge, color = colors.onSurfaceTertiary)
            LabeledWheel("分", (0..59).map { it.toString().padStart(2, '0') }, minuteIdx) { minuteIdx = it }
        }

        Spacer(Modifier.height(16.dp))
        // 小节标题与选择卡同缩进（20dp + 标题自带的 4dp = 文字对齐卡内行首）
        Box(Modifier.padding(horizontal = 20.dp)) {
            SheetSectionLabel("提前提醒")
        }
        PickerCard(modifier = Modifier.padding(horizontal = 20.dp)) {
            leadOptions.forEachIndexed { i, opt ->
                PickerRow(
                    label = opt.label,
                    selected = leadIdx == i,
                    sub = if (leadIdx == 5 && i == 5 && customLeadMin > 0) "提前 $customLeadMin 分钟" else null,
                    onClick = {
                        if (i == 5) { pendingLeadIdx = leadIdx; showLeadDialog = true }
                        else leadIdx = i
                    }
                )
                if (i < leadOptions.lastIndex) Hairline()
            }
        }

        Spacer(Modifier.height(16.dp))
        Box(Modifier.padding(horizontal = 20.dp)) {
            SheetSectionLabel("重复")
        }
        PickerCard(modifier = Modifier.padding(horizontal = 20.dp)) {
            repeatOptions.forEachIndexed { i, opt ->
                PickerRow(
                    label = opt.label,
                    selected = repeatIdx == i,
                    sub = if (repeatIdx == 5 && i == 5) "每 $customRepeatDays 天" else null,
                    onClick = {
                        if (i == 5) { pendingRepeatIdx = repeatIdx; showRepeatDialog = true }
                        else repeatIdx = i
                    }
                )
                if (i < repeatOptions.lastIndex) Hairline()
            }
        }

        Spacer(Modifier.height(20.dp))
    }

    // 自定义提前时间（visible 驱动 SgDialog 进出场；输入文本在每次打开时重置）
    var leadText by remember { mutableStateOf(customLeadMin.toString()) }
    LaunchedEffect(showLeadDialog) {
        if (showLeadDialog) leadText = customLeadMin.toString()
    }
    SgDialog(
        visible = showLeadDialog,
        onDismiss = { showLeadDialog = false },
        title = "自定义提前时间",
        content = {
            SgTextField(
                value = leadText,
                onValueChange = { leadText = it.filter { c -> c.isDigit() }.take(4) },
                placeholder = "提前分钟数",
                singleLine = true,
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Number
            )
        },
        confirmButton = {
            PrimaryButton(text = "确定", modifier = Modifier.fillMaxWidth(), onClick = {
                val v = leadText.toIntOrNull()?.coerceIn(1, 9999) ?: 10
                customLeadMin = v
                leadIdx = 5
                showLeadDialog = false
            })
        },
        dismissButton = {
            com.mt.pronto.ui.SecondaryButton(
                text = "取消",
                modifier = Modifier.fillMaxWidth(),
                onClick = { showLeadDialog = false }
            )
        }
    )

    // 自定义重复（visible 驱动 SgDialog 进出场；输入文本在每次打开时重置）
    var repeatText by remember { mutableStateOf(customRepeatDays.toString()) }
    LaunchedEffect(showRepeatDialog) {
        if (showRepeatDialog) repeatText = customRepeatDays.toString()
    }
    SgDialog(
        visible = showRepeatDialog,
        onDismiss = { showRepeatDialog = false },
        title = "自定义重复",
        content = {
            SgTextField(
                value = repeatText,
                onValueChange = { repeatText = it.filter { c -> c.isDigit() }.take(3) },
                placeholder = "每 N 天",
                singleLine = true,
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Number
            )
        },
        confirmButton = {
            PrimaryButton(text = "确定", modifier = Modifier.fillMaxWidth(), onClick = {
                val v = repeatText.toIntOrNull()?.coerceIn(1, 365) ?: 2
                customRepeatDays = v
                repeatIdx = 5
                showRepeatDialog = false
            })
        },
        dismissButton = {
            com.mt.pronto.ui.SecondaryButton(
                text = "取消",
                modifier = Modifier.fillMaxWidth(),
                onClick = { showRepeatDialog = false }
            )
        }
    )
}

/** 带单位标签的滚轮。 */
@Composable
private fun LabeledWheel(
    unit: String,
    values: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        NumberWheel(values = values, selectedIndex = selectedIndex, onSelected = onSelected)
        Spacer(Modifier.height(6.dp))
        val colors = LocalSgColors.current
        SgText(unit, role = SgTextRole.Label, color = colors.onSurfaceTertiary)
    }
}

/**
 * 滚轮选择器：固定高度项 + 中心高亮条 + 上下渐隐，模拟系统时间滚轮。
 * 受控组件——滚动时把中心项回传 [onSelected]，父级改值后自动对齐。
 */
@Composable
private fun NumberWheel(
    values: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalSgColors.current
    val density = LocalDensity.current
    val itemHeight = 44.dp
    val itemPx = with(density) { itemHeight.roundToPx() }
    val visible = 5
    val centerOffset = (visible - 1) / 2
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = (selectedIndex - centerOffset).coerceAtLeast(0)
    )
    val scope = rememberCoroutineScope()

    // 滚动时把视口中心项回传父级（拖动中不打断，只在停下后对齐）
    LaunchedEffect(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset) {
        val raw = listState.firstVisibleItemIndex + centerOffset +
            if (listState.firstVisibleItemScrollOffset > itemPx / 2) 1 else 0
        val idx = raw.coerceIn(0, values.lastIndex)
        if (idx != selectedIndex) onSelected(idx)
    }

    // 父级外部改值（如「日」随年月被裁剪）时，对齐滚动位置
    LaunchedEffect(selectedIndex, listState.isScrollInProgress) {
        if (listState.isScrollInProgress) return@LaunchedEffect
        val maxFirst = (values.size - 1 - centerOffset).coerceAtLeast(0)
        val desired = (selectedIndex - centerOffset).coerceIn(0, maxFirst)
        if (listState.firstVisibleItemIndex != desired) {
            listState.animateScrollToItem(desired)
        }
    }

    // 选中高亮条：大圆角（28dp 超椭圆，比满圆更「圆润的方」），弱化橙底强度。
    // 外层整体裁剪成大圆角：上下渐隐的白色渐变块不会再露出方角。
    Box(
        modifier
            .height(itemHeight * visible)
            .width(72.dp)
            .clip(SuperellipseShape(24.dp))
    ) {
        Box(
            Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .padding(horizontal = 2.dp)
                .height(itemHeight)
                .clip(SuperellipseShape(28.dp))
                .background(colors.surfaceVariant, SuperellipseShape(28.dp))
        )
        // 上下渐隐，强化滚轮观感；外层已裁剪大圆角，渐变块本身不再出方角
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().height(itemHeight * 1.4f)
                .background(Brush.verticalGradient(listOf(colors.surface.copy(alpha = 0.9f), Color.Transparent)))
        )
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(itemHeight * 1.4f)
                .background(Brush.verticalGradient(listOf(Color.Transparent, colors.surface.copy(alpha = 0.9f))))
        )
        LazyColumn(
            state = listState,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = itemHeight * centerOffset),
            modifier = Modifier.fillMaxSize()
        ) {
            itemsIndexed(values) { i, v ->
                Box(
                    Modifier
                        .height(itemHeight)
                        .fillMaxWidth()
                        .sgInteractive(
                            semanticRole = null,
                            showHover = false,
                            onClick = {
                                scope.launch {
                                    listState.animateScrollToItem((i - centerOffset).coerceAtLeast(0))
                                }
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    SgText(
                        v,
                        role = if (i == selectedIndex) SgTextRole.BodyLarge else SgTextRole.Body,
                        color = if (i == selectedIndex) colors.onSurface else colors.onSurfaceTertiary,
                        fontWeight = if (i == selectedIndex) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }
    }
}

@Composable
private fun PickerCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalSgColors.current
    val shape = SuperellipseShape(32.dp)
    Column(
        modifier
            .fillMaxWidth()
            .background(colors.cardSurface, shape)
    ) { content() }
}

@Composable
private fun PickerRow(label: String, selected: Boolean, sub: String? = null, onClick: () -> Unit) {
    val colors = LocalSgColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .sgInteractive(shape = SuperellipseShape(32.dp), semanticRole = null, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            SgText(
                label,
                role = SgTextRole.BodyLarge,
                color = colors.onSurface
            )
            if (sub != null) {
                Spacer(Modifier.height(2.dp))
                SgText(sub, role = SgTextRole.Label, color = colors.onSurfaceTertiary)
            }
        }
        if (selected) {
            SgIcon(SgIcons.Check, null, tint = colors.onSurface, size = 20.dp)
        }
    }
}

@Composable
private fun Hairline() {
    val colors = LocalSgColors.current
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(colors.hairline)
    )
}

private data class LeadOpt(val label: String, val minutes: Int)
private val leadOptions = listOf(
    LeadOpt("5分钟前", 5),
    LeadOpt("15分钟前", 15),
    LeadOpt("30分钟前", 30),
    LeadOpt("1小时前", 60),
    LeadOpt("1天前", 1440),
    LeadOpt("自定义", -1)
)

private data class RepeatOpt(val label: String, val value: Int)
private val repeatOptions = listOf(
    RepeatOpt("不重复", 0),
    RepeatOpt("每天", 1),
    RepeatOpt("每周", 2),
    RepeatOpt("每月", 3),
    RepeatOpt("每年", 4),
    RepeatOpt("自定义", 10)
)

private fun leadIndexFromMin(min: Int): Int = when (min) {
    5 -> 0; 15 -> 1; 30 -> 2; 60 -> 3; 1440 -> 4
    else -> if (min > 0) 5 else -1
}

private fun repeatIndexFromValue(value: Int): Int = when (value) {
    0 -> 0; 1 -> 1; 2 -> 2; 3 -> 3; 4 -> 4
    else -> if (value >= 10) 5 else 0
}

private fun daysInMonth(year: Int, month: Int): Int =
    Calendar.getInstance().apply {
        set(Calendar.YEAR, year)
        set(Calendar.MONTH, month - 1)
        set(Calendar.DAY_OF_MONTH, 1)
    }.getActualMaximum(Calendar.DAY_OF_MONTH)
