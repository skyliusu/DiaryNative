package com.mt.pronto.ui.memory

import android.app.Activity
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items as staggeredGridItems
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mt.pronto.AgentPrefs
import com.mt.pronto.data.db.MemoryEntity
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.SecureWindow
import com.mt.pronto.ui.SgHeaderActionButton
import com.mt.pronto.ui.SgPageHeader
import com.mt.pronto.ui.SgIcons
import com.mt.pronto.ui.SgTextField
import com.mt.pronto.ui.isWideScreen
import com.mt.pronto.ui.sgPageContainer
import com.mt.pronto.viewmodel.MemoryViewModel

/**
 * 独立的隐私记忆空间：只展示 privacy = true 的记忆，不混入普通记忆页。
 * 从主页下拉 + PIN / 生物识别后进入；返回即退出，不做二次记忆状态残留。
 */
@Composable
fun PrivacyMemoryScreen(
    viewModel: MemoryViewModel,
    onBack: () -> Unit,
    onOpenMemory: (MemoryEntity, Rect?) -> Unit,
    /** 诱饵 PIN：展示一个同样外观、但没有真实数据的隐私页。 */
    decoy: Boolean = false
) {
    val colors = LocalSgColors.current
    val context = LocalContext.current
    val privacyEnabled by viewModel.privacyEnabled.collectAsStateWithLifecycle()
    val allMemories by viewModel.privacyMemories.collectAsStateWithLifecycle()
    val privacyPinSet = AgentPrefs.hasPrivacyPin(context)

    // 隐私页禁止截屏 / 最近任务预览泄露
    val view = LocalView.current
    val activity = view.context.findActivity()
    DisposableEffect(activity) {
        SecureWindow.acquire(activity)
        onDispose { SecureWindow.release(activity) }
    }
    // 离开应用（ON_STOP）自动上锁，回到主页
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) onBack()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(privacyEnabled, privacyPinSet) {
        if (!privacyEnabled || !privacyPinSet) onBack()
    }

    val waterfallFlow = remember(context) { AgentPrefs.observeWaterfallLayout(context) }
    val waterfall by waterfallFlow.collectAsStateWithLifecycle(
        initialValue = AgentPrefs.waterfallLayout(context)
    )
    val gridColumns = if (isWideScreen()) 3 else 2

    var searchMode by remember { mutableStateOf(false) }
    var keyword by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<MemoryEntity?>(null) }

    androidx.activity.compose.BackHandler(enabled = deleteTarget != null) {
        deleteTarget = null
    }

    val display = remember(allMemories, keyword, decoy) {
        if (decoy) {
            emptyList()
        } else {
            allMemories.asSequence()
                .filter { it.privacy }
                .filter {
                    keyword.isBlank() ||
                        it.content.contains(keyword, true) ||
                        it.title.contains(keyword, true)
                }
                .sortedWith(
                    compareByDescending<MemoryEntity> { it.realtime }
                        .thenByDescending { it.updatedAt }
                )
                .toList()
        }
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
            // HyperOS 排版骨架：与记忆页同一套顶栏网格，锁标进标题行
            SgPageHeader(
                title = "隐私记忆",
                subtitle = "仅在此页显示",
                onBack = onBack,
                titleIcon = SgIcons.Lock,
                actions = {
                    SgHeaderActionButton(
                        icon = SgIcons.Search,
                        contentDescription = "搜索隐私记忆",
                        onClick = {
                            searchMode = !searchMode
                            if (!searchMode) keyword = ""
                        }
                    )
                    SgHeaderActionButton(
                        icon = if (waterfall) SgIcons.ViewAgenda else SgIcons.GridView,
                        contentDescription = if (waterfall) "列表布局" else "瀑布流布局",
                        onClick = { AgentPrefs.setWaterfallLayout(context, !waterfall) }
                    )
                }
            )

            if (searchMode) {
                SgTextField(
                    value = keyword,
                    onValueChange = { keyword = it },
                    placeholder = "搜索隐私记忆…",
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp)
                )
            }

            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (display.isEmpty()) {
                    CheckEmptyState(
                        title = "暂无隐私记忆",
                        subtitle = "在记忆详情里设为隐私后，会出现在这里",
                        icon = SgIcons.Lock
                    )
                } else if (waterfall) {
                    LazyVerticalStaggeredGrid(
                        columns = StaggeredGridCells.Fixed(gridColumns),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp
                        ),
                        verticalItemSpacing = 12.dp,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        staggeredGridItems(display, key = { it.id }) { memory ->
                            MemoryCard(
                                memory = memory,
                                selectMode = false,
                                selected = false,
                                compact = true,
                                onClick = { bounds -> onOpenMemory(memory, bounds) },
                                onLongClick = { deleteTarget = memory }
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(display, key = { it.id }) { memory ->
                            MemoryCard(
                                memory = memory,
                                selectMode = false,
                                selected = false,
                                compact = false,
                                onClick = { bounds -> onOpenMemory(memory, bounds) },
                                onLongClick = { deleteTarget = memory }
                            )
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
            android.widget.Toast.makeText(context, "已移入回收站", android.widget.Toast.LENGTH_SHORT).show()
        }
    )
}
