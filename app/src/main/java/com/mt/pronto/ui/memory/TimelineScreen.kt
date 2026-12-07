package com.mt.pronto.ui.memory

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mt.pronto.data.db.MemoryEntity
import com.mt.pronto.data.db.MemorySections
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.SgIcon
import com.mt.pronto.ui.SgPageHeader
import com.mt.pronto.ui.SgIcons
import com.mt.pronto.ui.SgShape
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.rememberThumbnail
import com.mt.pronto.ui.sgInteractive
import com.mt.pronto.ui.sgPageContainer
import com.mt.pronto.viewmodel.MemoryViewModel
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

/**
 * 时间轴：年度回顾 + 那年今日 + 按月分组的全部记忆。
 * 只展示未归档、非隐私、未删除的记忆；隐私内容留在独立隐私空间。
 */
@Composable
fun TimelineScreen(
    viewModel: MemoryViewModel,
    onBack: () -> Unit,
    onOpenMemory: (MemoryEntity, Rect?) -> Unit
) {
    val colors = LocalSgColors.current
    val active by viewModel.activeMemories.collectAsStateWithLifecycle()
    var deleteTarget by remember { mutableStateOf<MemoryEntity?>(null) }

    androidx.activity.compose.BackHandler(enabled = deleteTarget != null) {
        deleteTarget = null
    }

    val today = remember { LocalDate.now() }
    val display = remember(active) {
        active.asSequence()
            .filter { !it.privacy }
            .sortedByDescending { dateOf(it).toLocalDate().toEpochDay() }
            .toList()
    }
    val years = remember(display) { display.map { dateOf(it).year }.distinct() }
    val reviewYear = remember(years, today.year) {
        if (today.year in years) today.year else years.maxOrNull() ?: today.year
    }
    val yearMemories = remember(display, reviewYear) {
        display.filter { dateOf(it).year == reviewYear }
    }
    val onThisDay = remember(display, today) {
        display.filter {
            val d = dateOf(it)
            d.monthValue == today.monthValue &&
                d.dayOfMonth == today.dayOfMonth &&
                d.year < today.year
        }.take(3)
    }
    val groups = remember(display) {
        display.groupBy { YearMonth.from(dateOf(it)) }
            .entries
            .sortedByDescending { it.key }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(Modifier.sgPageContainer()) {
            // HyperOS 排版骨架：与记忆页 / 工具箱同一套顶栏网格
            SgPageHeader(
                title = "时间轴",
                subtitle = "按时间回看每一条记忆",
                onBack = onBack
            )

            if (display.isEmpty()) {
                Box(Modifier.weight(1f)) {
                    CheckEmptyState(
                        title = "暂无时间轴",
                        subtitle = "记录第一条记忆后，这里会按月份串起你的记录",
                        icon = SgIcons.History
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item(key = "year-review") {
                        Box(Modifier.animateItem()) {
                            YearReviewCard(
                                year = reviewYear,
                                memories = yearMemories
                            )
                        }
                    }

                    if (onThisDay.isNotEmpty()) {
                        item(key = "on-this-day-title") {
                            Box(Modifier.animateItem()) {
                                SectionTitle("那年今日")
                            }
                        }
                        item(key = "on-this-day-cards") {
                            Box(Modifier.animateItem()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    onThisDay.forEach { memory ->
                                        OnThisDayCard(
                                            memory = memory,
                                            onClick = { bounds -> onOpenMemory(memory, bounds) },
                                            onLongClick = { deleteTarget = memory }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    item(key = "all-title") {
                        Box(Modifier.animateItem()) {
                            SectionTitle("全部记忆")
                        }
                    }

                    groups.forEach { (month, memories) ->
                        item(key = "month-$month") {
                            Box(Modifier.animateItem()) {
                                MonthHeader(month)
                            }
                        }
                        items(memories, key = { "timeline-${it.id}" }) { memory ->
                            Box(Modifier.animateItem()) {
                                TimelineRow(
                                    memory = memory,
                                    onClick = { bounds -> onOpenMemory(memory, bounds) },
                                    onLongClick = { deleteTarget = memory }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    MemoryDeleteSheet(
        memory = deleteTarget,
        onDismiss = { deleteTarget = null },
        onDelete = { memory ->
            viewModel.deleteMemories(listOf(memory.id))
            deleteTarget = null
        }
    )
}

@Composable
private fun SectionTitle(text: String) {
    val colors = LocalSgColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(3.dp, 14.dp)
                .clip(SgShape.full)
                .background(colors.onSurface)
        )
        Spacer(Modifier.width(8.dp))
        SgText(text, role = SgTextRole.TitleMedium, color = colors.onSurface)
    }
}

@Composable
private fun YearReviewCard(year: Int, memories: List<MemoryEntity>) {
    val colors = LocalSgColors.current
    val imageCount = remember(memories) { memories.sumOf { it.images.distinct().size } }
    val activeDays = remember(memories) {
        memories.map { dateOf(it).toLocalDate().toEpochDay() }.distinct().size
    }
    val topCategories = remember(memories) {
        memories.groupingBy { MemorySections.labelOf(it.category) }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(2)
            .joinToString(" · ") { it.key }
    }
    val busiestMonth = remember(memories) {
        memories.groupingBy { dateOf(it).monthValue }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key
    }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(SgShape.large)
            .background(colors.cardSurface, SgShape.large)
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SgText(
                "$year 年度回顾",
                role = SgTextRole.TitleMedium,
                color = colors.onSurface
            )
            Spacer(Modifier.weight(1f))
            SgIcon(SgIcons.AutoAwesome, null, tint = colors.onSurfaceSecondary, size = 20.dp)
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            ReviewStat(value = "${memories.size}", label = "记忆")
            ReviewStat(value = "$imageCount", label = "图片")
            ReviewStat(value = "$activeDays", label = "记录天数")
        }
        if (topCategories.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            SgText(
                "最常记录：$topCategories",
                role = SgTextRole.Label,
                color = colors.onSurfaceSecondary
            )
        }
        if (busiestMonth != null) {
            Spacer(Modifier.height(2.dp))
            SgText(
                "最活跃：$busiestMonth 月",
                role = SgTextRole.Label,
                color = colors.onSurfaceSecondary
            )
        }
    }
}

@Composable
private fun ReviewStat(value: String, label: String) {
    val colors = LocalSgColors.current
    Column {
        SgText(value, role = SgTextRole.TitleLarge, color = colors.onSurface)
        SgText(label, role = SgTextRole.Label, color = colors.onSurfaceSecondary)
    }
}

@Composable
private fun MonthHeader(month: YearMonth) {
    val colors = LocalSgColors.current
    SgText(
        "${month.year} 年 ${month.monthValue} 月",
        role = SgTextRole.TitleMedium,
        color = colors.onSurface,
        modifier = Modifier.padding(top = 12.dp, bottom = 2.dp)
    )
}

@Composable
private fun OnThisDayCard(
    memory: MemoryEntity,
    onClick: (Rect?) -> Unit,
    onLongClick: () -> Unit
) {
    val colors = LocalSgColors.current
    var bounds by remember(memory.id) { mutableStateOf<Rect?>(null) }
    val image = rememberThumbnail(memory.images.firstOrNull().orEmpty(), maxSize = 240)
    val date = dateOf(memory)

    Column(
        Modifier
            .width(220.dp)
            .onGloballyPositioned { bounds = it.boundsInWindow() }
            .background(colors.cardSurface, SgShape.large)
            .sgInteractive(
                shape = SgShape.large,
                semanticRole = Role.Button,
                onLongClick = onLongClick,
                onClick = { onClick(bounds) }
            )
            .padding(12.dp)
    ) {
        SgText(
            "${date.year} 年 ${date.monthValue} 月 ${date.dayOfMonth} 日",
            role = SgTextRole.Label,
            color = colors.onSurfaceTertiary
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Top) {
            SgText(
                memory.content.ifBlank { memory.title },
                role = SgTextRole.Body,
                color = colors.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (image != null) {
                Spacer(Modifier.width(8.dp))
                Image(
                    bitmap = image.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
            }
        }
    }
}

@Composable
private fun TimelineRow(
    memory: MemoryEntity,
    onClick: (Rect?) -> Unit,
    onLongClick: () -> Unit
) {
    val colors = LocalSgColors.current
    var bounds by remember(memory.id) { mutableStateOf<Rect?>(null) }
    val image = rememberThumbnail(memory.images.firstOrNull().orEmpty(), maxSize = 240)
    val date = dateOf(memory)
    val weekday = when (date.dayOfWeek.value) {
        1 -> "周一"
        2 -> "周二"
        3 -> "周三"
        4 -> "周四"
        5 -> "周五"
        6 -> "周六"
        else -> "周日"
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top
    ) {
        Column(
            modifier = Modifier.width(44.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            SgText(
                "${date.dayOfMonth}",
                role = SgTextRole.TitleLarge,
                color = colors.onSurface
            )
            SgText(weekday, role = SgTextRole.Label, color = colors.onSurfaceTertiary)
            Spacer(Modifier.height(4.dp))
            Box(
                Modifier
                    .width(1.dp)
                    .height(26.dp)
                    .background(colors.hairline)
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .onGloballyPositioned { bounds = it.boundsInWindow() }
                .background(colors.cardSurface, SgShape.large)
                .sgInteractive(
                    shape = SgShape.large,
                    semanticRole = Role.Button,
                    onLongClick = onLongClick,
                    onClick = { onClick(bounds) }
                )
                .padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SgText(
                    MemorySections.labelOf(memory.category),
                    role = SgTextRole.Label,
                    color = colors.onSurfaceSecondary
                )
                Spacer(Modifier.weight(1f))
                SgText(
                    String.format(Locale.getDefault(), "%02d:%02d", date.hour, date.minute),
                    role = SgTextRole.Label,
                    color = colors.onSurfaceTertiary
                )
            }
            Spacer(Modifier.height(5.dp))
            Row(verticalAlignment = Alignment.Top) {
                SgText(
                    memory.content.ifBlank { memory.title },
                    role = SgTextRole.BodyLarge,
                    color = colors.onSurface,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (image != null) {
                    Spacer(Modifier.width(8.dp))
                    Image(
                        bitmap = image.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(10.dp))
                    )
                }
            }
        }
    }
}

private fun dateOf(memory: MemoryEntity) =
    Instant.ofEpochMilli(if (memory.createdAt > 0L) memory.createdAt else memory.updatedAt)
        .atZone(ZoneId.systemDefault())
        .toLocalDateTime()
