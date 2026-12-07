package com.mt.pronto.ui.memory

import androidx.activity.compose.BackHandler
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items as staggeredGridItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mt.pronto.AgentPrefs
import com.mt.pronto.AppLock
import com.mt.pronto.BiometricHelper
import com.mt.pronto.data.db.MemoryEntity
import com.mt.pronto.data.db.MemorySections
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.LocalSgGlassEnabled
import com.mt.pronto.ui.LocalSgPageBackdrop
import com.mt.pronto.ui.SuperellipseShape
import com.mt.pronto.ui.PrimaryButton
import com.mt.pronto.ui.SgIcon
import com.mt.pronto.ui.SgShape
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.SgTextField
import com.mt.pronto.ui.isWideScreen
import com.mt.pronto.ui.rememberThumbnail
import com.mt.pronto.ui.sgContentWidth
import com.mt.pronto.ui.sgGlass
import com.mt.pronto.ui.sgInteractive
import com.mt.pronto.ui.sgNavGlass
import com.mt.pronto.ui.motion.DeleteCollapseSpec
import com.mt.pronto.ui.motion.MotionSpec
import com.mt.pronto.ui.motion.deleteCollapse
import com.mt.pronto.ui.motion.rememberScrollToTopState
import com.mt.pronto.ui.motion.rememberStaggeredScrollToTopState
import com.mt.pronto.viewmodel.MemoryViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import com.mt.pronto.ui.SgIcons

/**
 * 下拉隐私入口的瞬时状态：放在独立 holder 里，拖动帧只重组下拉指示这一小块，
 * 不触发整页记忆列表重组（120Hz 关键）。
 */
private class PrivacyPullState {
    var offset by mutableFloatStateOf(0f)
    var armed by mutableStateOf(false)
}

/**
 * 记忆主页：大标题 + 搜索 / 菜单 + 分组筛选 + 记忆卡片列表。
 * 空态与视频版一致（灰勾 + 「暂无记忆」）。
 */
@Composable
fun MemoryHomeScreen(
    viewModel: MemoryViewModel,
    onOpenSettings: () -> Unit,
    /** 打开记忆详情页；第二个参数是卡片在窗口中的位置，用于容器变换过渡。 */
    onEditMemory: (MemoryEntity, ComposeRect?) -> Unit,
    /** 下拉并验证通过后，进入独立的隐私记忆页面；true = 诱饵 PIN。 */
    onOpenPrivacySpace: (Boolean) -> Unit,
    onOpenTimeline: () -> Unit,
    onOpenTrash: () -> Unit,
    /** 桌面快捷方式「搜索」：每次自增即打开搜索。 */
    searchRequest: Int = 0,
    /** 桌面快捷方式「隐私记忆」：每次自增即打开 PIN 验证。 */
    privacyRequest: Int = 0,
    /** 底栏双击回顶：每次自增把列表滚回顶部。 */
    scrollTopRequest: Int = 0,
    onSheetActive: (Boolean) -> Unit = {}
) {
    val colors = LocalSgColors.current
    val context = LocalContext.current
    // 底栏双击回顶：列表与瀑布流各有独立滚动状态，但共用同一个自增计数，
    // 这样切换布局后依旧能回顶，且不会因为布局切换重建列表时丢失滚动位置。
    val listState = rememberScrollToTopState(scrollTopRequest)
    val staggeredState = rememberStaggeredScrollToTopState(scrollTopRequest)
    // 首页布局：列表 / 瀑布流。设置页开关与顶栏按钮写同一个偏好，这里用 Flow 实时同步。
    val waterfallFlow = remember(context) { AgentPrefs.observeWaterfallLayout(context) }
    val waterfall by waterfallFlow.collectAsStateWithLifecycle(
        initialValue = AgentPrefs.waterfallLayout(context)
    )
    val gridColumns = if (isWideScreen()) 3 else 2
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    val sectionFilter by viewModel.sectionFilter.collectAsStateWithLifecycle()
    val showArchived by viewModel.showArchived.collectAsStateWithLifecycle()
    val groupFilter by viewModel.groupFilter.collectAsStateWithLifecycle()
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val lastTrash by viewModel.lastTrash.collectAsStateWithLifecycle()

    var searchMode by remember { mutableStateOf(false) }
    var keyword by remember { mutableStateOf("") }
    var menuOpen by remember { mutableStateOf(false) }
    var selectMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(setOf<Long>()) }
    // 正在播「横向收起」动画的记忆 id：数据还在，只是卡片在缩；收完才真正删除
    var collapsingIds by remember { mutableStateOf(setOf<Long>()) }
    var confirmClear by remember { mutableStateOf(false) }
    var showPrivacyUnlock by remember { mutableStateOf(false) }
    var groupPickerOpen by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<MemoryEntity?>(null) }

    BackHandler(enabled = showPrivacyUnlock) { showPrivacyUnlock = false }
    BackHandler(enabled = groupPickerOpen) { groupPickerOpen = false }
    BackHandler(enabled = deleteTarget != null) { deleteTarget = null }

    // 隐私 PIN / 批量分组弹层打开时隐藏悬浮底栏：底栏 z-order 更高，会压住弹层
    LaunchedEffect(showPrivacyUnlock, groupPickerOpen, deleteTarget) {
        onSheetActive(showPrivacyUnlock || groupPickerOpen || deleteTarget != null)
    }
    DisposableEffect(Unit) { onDispose { onSheetActive(false) } }

    val privacyOn by viewModel.privacyEnabled.collectAsStateWithLifecycle()
    // 隐私空间可以用独立 PIN；未设置时才回落到应用锁 PIN
    val privacyPinSet = AgentPrefs.hasPrivacyPin(context)

    // 快捷方式：搜索 / 隐私验证（隐私页只在 PIN 通过后打开）
    LaunchedEffect(searchRequest) {
        if (searchRequest > 0) searchMode = true
    }
    LaunchedEffect(privacyRequest, privacyOn, privacyPinSet) {
        if (privacyRequest > 0 && privacyOn && privacyPinSet && !showArchived) {
            showPrivacyUnlock = true
        }
    }

    // ── 隐私记忆：首页下拉 → PIN → 进入独立页面 ──
    val privacyPullAvailable = privacyOn && privacyPinSet &&
        !showArchived && !showPrivacyUnlock
    val privacyPullThreshold = with(LocalDensity.current) { 72.dp.toPx() }
    val privacyPull = remember { PrivacyPullState() }

    fun addPrivacyPull(delta: Float) {
        if (delta <= 0f) {
            privacyPull.offset = 0f
            privacyPull.armed = false
            return
        }
        if (!privacyPullAvailable) return
        privacyPull.offset = (privacyPull.offset + delta)
            .coerceAtMost(privacyPullThreshold * 1.4f)
        if (privacyPull.offset >= privacyPullThreshold) privacyPull.armed = true
    }

    val privacyPullConnection = remember(privacyPullAvailable, privacyPullThreshold) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // 手指上滑 / 列表回滚：撤销未完成的下拉
                if (source == NestedScrollSource.UserInput && available.y < 0f) {
                    privacyPull.offset = 0f
                    privacyPull.armed = false
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                // 列表到顶后仍有向下位移 = 越界下拉；不消费，保留系统回弹
                if (source == NestedScrollSource.UserInput && available.y > 0f) {
                    addPrivacyPull(available.y)
                }
                return Offset.Zero
            }
        }
    }

    // 顶栏动作固定顺序：搜索 / 布局切换 / 更多（隐私记忆改为下拉入口）
    val layoutAction = if (waterfall) {
        SgIcons.ViewAgenda to "列表布局"
    } else {
        SgIcons.GridView to "瀑布流布局"
    }
    // 「设置 → 系统 → 快捷功能」里勾掉的入口不显示
    val quick = remember(context) { com.mt.pronto.SettingsPrefs.quickFeatures(context) }
    val topActions = buildList {
        if ("search" in quick) add(SgIcons.Search to "搜索")
        add(layoutAction)
        add(SgIcons.MoreHoriz to "更多")
    }

    val display = remember(memories, keyword) {
        if (keyword.isBlank()) memories
        else memories.filter {
            it.content.contains(keyword, true) || it.title.contains(keyword, true)
        }
    }

    // 一镜到底：支持时从被点击卡片处展开详情页；不支持/构造失败则降级普通 Activity 转场。
    val localView = LocalView.current
    val density = LocalDensity.current
    val listBgArgb = colors.bg.toArgb()

    // 按下即起步：按压期就把首图与背景场景解码好，抬手时动画不必再等 IO。
    // 与 MainActivity 的进场预热同源，但提前到 DOWN；等到 UP 时通常已命中缓存。
    val prewarmScope = rememberCoroutineScope()
    // 删除用独立 scope：收起动画要等 240ms 才落库，不能挂在点击回调的瞬时 scope 上
    val deleteScope = rememberCoroutineScope()
    fun prewarmMemory(memory: MemoryEntity) {
        prewarmScope.launch {
            runCatching {
                com.mt.pronto.ui.prewarmDetailImages(memory.images)
                MemoryBackgrounds.prewarmScene(context, MemoryBackgrounds.current(context))
            }
        }
    }

    fun openMemoryDetail(memory: MemoryEntity, boundsInWindow: ComposeRect?) {
        // 动效开关优先（对齐大狗记 use_system_transition / force_system_transition）：
        // - 用户选了「应用内弹簧动画」：与新建记忆走同一套容器变换（iOS 弹簧 + 跟手），
        //   两处手感才一致——这是默认值；
        // - 减少动态效果：连展开都省掉，走应用内详情页（内部动画 snap 就位）；
        // - 要求系统转场：不进一镜到底，也不起新 Activity（本 App 的详情 Activity
        //   用的是 TransitionHost 主题、windowAnimationStyle=@null，起它反而没有动画），
        //   而是留在应用内叠一层详情浮层，由它做纯淡入淡出。
        // 这样设置页的动效开关才是真的生效，而不是只写进 MMKV。
        val motion = com.mt.pronto.core.motion.MotionPrefs.state.value
        if (com.mt.pronto.core.motion.MotionPrefs.prefersInAppDetailTransition(motion)) {
            android.util.Log.d(
                "SharedView",
                "走应用内弹簧详情：openInApp=${motion.openDetailInApp}, " +
                    "reduced=${motion.reducedMotion}, useSystem=${motion.useSystemTransition}, " +
                    "force=${motion.forceSystemTransition}"
            )
            onEditMemory(memory, boundsInWindow)
            return
        }
        // 不支持一镜到底（老系统 / 非四厂商）/ 未拿到卡片位置 → 应用内详情页
        if (!SharedViewTransition.isSupported() || boundsInWindow == null) {
            android.util.Log.d(
                "SharedView",
                "降级到应用内详情页：supported=${SharedViewTransition.isSupported()}, " +
                    "bounds=${boundsInWindow != null}"
            )
            onEditMemory(memory, boundsInWindow)
            return
        }
        // 快速连续点击：先取消上一次残留的一镜到底，避免多段动画叠加
        SharedViewTransition.cancelCurrent()
        val radiusPx = with(density) { 25.dp.toPx() }
        val androidBounds = android.graphics.Rect(
            boundsInWindow.left.toInt(),
            boundsInWindow.top.toInt(),
            boundsInWindow.right.toInt(),
            boundsInWindow.bottom.toInt()
        )
        val sdkBounds = SharedViewTransition.toRequiredCoordinate(localView, androidBounds)
        val intent = MemoryDetailActivity.intent(
            context = context,
            memory = memory,
            boundsInRequiredCoordinate = sdkBounds,
            radiusPx = radiusPx,
            listColor = listBgArgb
        )
        val options = SharedViewTransition.buildOpenOptions(
            localView, androidBounds, radiusPx, listBgArgb
        )
        // 构造失败（View 未 attach / 设备运行时暂不可用）→ 回退弹层
        if (options == null) {
            onEditMemory(memory, boundsInWindow)
            return
        }
        val launched = runCatching { context.startActivity(intent, options) }.isSuccess
        android.util.Log.d(
            "SharedView",
            if (launched) {
                "走一镜到底：protocol=${SharedViewTransition.protocolVersion()}, " +
                    "kit=${SharedViewTransition.kitVersion()}"
            } else {
                "一镜到底启动失败，回退弹层"
            }
        )
        // 最终兜底：Activity 启动失败时回退弹层，功能不中断
        if (!launched) onEditMemory(memory, boundsInWindow)
    }

    /** 卡片点击：选择模式切换选中；普通模式打开详情（带卡片位置做容器变换）。 */
    fun onMemoryClick(memory: MemoryEntity, bounds: ComposeRect?) {
        if (selectMode) {
            selectedIds = if (memory.id in selectedIds) {
                selectedIds - memory.id
            } else {
                selectedIds + memory.id
            }
        } else {
            openMemoryDetail(memory, bounds)
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .nestedScroll(privacyPullConnection)
    ) {
        MemoryPageScaffold(
            title = if (showArchived) "已归档记忆" else "记忆",
            actions = topActions,
            onAction = { index ->
                when (index) {
                    0 -> { searchMode = !searchMode; if (!searchMode) keyword = "" }
                    // 顶栏一眼可切：列表 ⇄ 瀑布流；写偏好后 Flow 会让本页立即重组
                    1 -> AgentPrefs.setWaterfallLayout(context, !waterfall)
                    2 -> menuOpen = true
                }
            },
            // 删除条走 overlay 插槽：继承 pageBackdrop 做真实玻璃采样，
            // 又不进 headerBackdrop 的整页录制层，避免自引用闪退。
            overlay = {
                DeleteActionBar(
                    target = deleteTarget,
                    onDelete = { memory ->
                        deleteTarget = null
                        collapsingIds = collapsingIds + memory.id
                        deleteScope.launch {
                            delay(DeleteCollapseSpec.DURATION_MS.toLong() + 16L)
                            viewModel.deleteMemories(listOf(memory.id))
                            collapsingIds = collapsingIds - memory.id
                        }
                    },
                    onCancel = { deleteTarget = null }
                )
            }
        ) {
            val topInset = LocalSgTopBarInset.current
            // 顶部筛选区：放进列表首项，随列表一起滚进顶栏带，被渐进模糊糊掉；
            // 若固定在顶栏下方，滚动内容永远进不到模糊带里，顶栏就「没有模糊」。
            val filterHeader: @Composable () -> Unit = {
                Column(Modifier.fillMaxWidth()) {
                    // 分组筛选胶囊：从「分组」页点进来时显示，可一键清除
                    if (groupFilter != null) {
                    val groupName = groups.firstOrNull { it.id == groupFilter }?.name ?: "分组"
                    Box(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                        Row(
                            modifier = Modifier
                                .background(colors.surfaceVariant, SgShape.full)
                                .sgInteractive(
                                    shape = SgShape.full,
                                    onClick = { viewModel.setGroupFilter(null) }
                                )
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SgText(
                                "分组：$groupName",
                                role = SgTextRole.Body,
                                color = colors.onSurface
                            )
                            Spacer(Modifier.width(6.dp))
                            SgIcon(
                                SgIcons.Close,
                                "清除分组筛选",
                                tint = colors.onSurfaceSecondary,
                                size = 16.dp
                            )
                        }
                    }
                }
                if (searchMode) {
                    SgTextField(
                        value = keyword,
                        onValueChange = { keyword = it },
                        placeholder = "搜索记忆…",
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp)
                    )
                } else if (!showArchived) {
                    SectionChips(
                        selected = sectionFilter,
                        onSelect = { viewModel.setSectionFilter(it) }
                    )
                }
                }
            }
            Column(Modifier.fillMaxSize()) {
                if (display.isEmpty()) {
                    // 空态也要保留筛选区/搜索框：搜不到结果时用户得能改关键词
                    Column(Modifier.fillMaxSize()) {
                    Spacer(Modifier.height(topInset))
                    filterHeader()
                    CheckEmptyState(
                        title = if (showArchived) "暂无归档记忆" else "暂无记忆",
                        subtitle = if (showArchived) "归档的记忆将显示在这里" else "点击右下角按钮添加记忆",
                        // 列表为空时没有可滚动容器，单独用拖拽手势承接「下拉」入口
                        modifier = if (privacyPullAvailable) {
                            Modifier.pointerInput(privacyPullAvailable) {
                                detectVerticalDragGestures(
                                    onDragEnd = {
                                        if (!privacyPull.armed) privacyPull.offset = 0f
                                    },
                                    onDragCancel = {
                                        privacyPull.offset = 0f
                                        privacyPull.armed = false
                                    }
                                ) { _, dragAmount ->
                                    addPrivacyPull(dragAmount)
                                }
                            }
                        } else Modifier,
                        actionText = if (showArchived && display.isEmpty()) "返回" else null,
                        onAction = if (showArchived) ({ viewModel.setShowArchived(false) }) else null
                    )
                    }
                } else if (waterfall) {
                    // 瀑布流：两列（宽屏三列）错落排列，卡片按内容自然高度
                    LazyVerticalStaggeredGrid(
                        columns = StaggeredGridCells.Fixed(gridColumns),
                        state = staggeredState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 20.dp, end = 20.dp, top = topInset + 8.dp, bottom = 120.dp
                        ),
                        verticalItemSpacing = 12.dp,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item(
                            span = androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan.FullLine
                        ) {
                            filterHeader()
                        }
                        staggeredGridItems(display, key = { it.id }) { memory ->
                            Box(Modifier.animateItem().deleteCollapse(memory.id in collapsingIds)) {
                                MemoryCard(
                                    memory = memory,
                                    selectMode = selectMode,
                                    selected = memory.id in selectedIds || memory.id in collapsingIds,
                                    compact = true,
                                    onClick = { bounds -> onMemoryClick(memory, bounds) },
                                    onLongClick = if (selectMode) null else ({ deleteTarget = memory }),
                                    onPressStart = if (selectMode) null else ({ prewarmMemory(memory) })
                                )
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 20.dp, end = 20.dp, top = topInset + 8.dp, bottom = 120.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item(key = "filter-header") { filterHeader() }
                        items(display, key = { it.id }) { memory ->
                            Box(Modifier.animateItem().deleteCollapse(memory.id in collapsingIds)) {
                                MemoryCard(
                                    memory = memory,
                                    selectMode = selectMode,
                                    selected = memory.id in selectedIds || memory.id in collapsingIds,
                                    compact = false,
                                    onClick = { bounds -> onMemoryClick(memory, bounds) },
                                    onLongClick = if (selectMode) null else ({ deleteTarget = memory }),
                                    onPressStart = if (selectMode) null else ({ prewarmMemory(memory) })
                                )
                            }
                        }
                    }
                }
            }
        }

        // 删除后 5 秒撤销条：位置在悬浮底栏上方，不占列表空间
        lastTrash?.let { undo ->
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 20.dp, vertical = 110.dp)
                    .fillMaxWidth()
                    .background(colors.cardSurface, SgShape.full)
                    .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SgIcon(
                    SgIcons.DeleteOutline,
                    null,
                    tint = colors.onSurfaceSecondary,
                    size = 18.dp
                )
                Spacer(Modifier.width(8.dp))
                SgText(
                    if (undo.count > 1) "已移入回收站（${undo.count} 条）" else "已移入回收站",
                    role = SgTextRole.Body,
                    color = colors.onSurface
                )
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .clip(SgShape.full)
                        .sgInteractive(
                            shape = SgShape.full,
                            semanticRole = Role.Button,
                            onClick = { viewModel.restoreMemories(undo.ids) }
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    SgText("撤销", role = SgTextRole.Label, color = colors.onSurface)
                }
            }
        }

        // 下拉过程中的浮层提示：只在独立小 scope 里读 offset，不拖累整个记忆页重组
        PrivacyPullIndicator(
            modifier = Modifier.align(Alignment.TopCenter),
            state = privacyPull,
            available = privacyPullAvailable,
            threshold = privacyPullThreshold,
            sheetOpen = showPrivacyUnlock,
            onTrigger = { showPrivacyUnlock = true }
        )

        // 右上弹出菜单：全选 / 已归档记忆 / 设置
        // 统一走 SgOverflowMenu：遮罩淡入淡出，菜单从右上角按钮处放大展开
        SgOverflowMenu(
            visible = menuOpen,
            onDismiss = { menuOpen = false }
        ) {
            MenuRow(SgIcons.DoneAll, if (selectMode) "取消选择" else "全选") {
                menuOpen = false
                if (selectMode) {
                    selectMode = false
                    selectedIds = emptySet()
                } else {
                    selectMode = true
                    // 全选 = 选中当前列表里所有可见记忆（含筛选结果）
                    selectedIds = display.map { it.id }.toSet()
                }
            }
            MenuRow(SgIcons.Archive, if (showArchived) "返回记忆" else "已归档记忆") {
                menuOpen = false
                viewModel.setShowArchived(!showArchived)
            }
            if (showArchived) {
                MenuRow(SgIcons.DeleteOutline, "清空已归档") {
                    menuOpen = false
                    confirmClear = true
                }
            }
            if ("timeline" in quick) {
                MenuRow(SgIcons.History, "时间轴") {
                    menuOpen = false
                    onOpenTimeline()
                }
            }
            MenuRow(SgIcons.DeleteOutline, "回收站") {
                menuOpen = false
                onOpenTrash()
            }
            MenuRow(SgIcons.Settings, "设置") {
                menuOpen = false
                onOpenSettings()
            }
        }

        // 选择模式底部操作条
        if (selectMode && selectedIds.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 110.dp)
                    .background(colors.cardSurface, SgShape.full)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .background(colors.dangerSoft, SgShape.full)
                        .sgInteractive(shape = SgShape.full, onClick = {
                            // 先让卡片收起（数据仍在），收完再落库；否则列表会先重排再动画，读作闪一下
                            val deleting = selectedIds
                            val stillSelected = collapsingIds + deleting
                            collapsingIds = stillSelected
                            selectedIds = emptySet()
                            deleteScope.launch {
                                delay(DeleteCollapseSpec.DURATION_MS.toLong() + 16L)
                                viewModel.deleteMemories(deleting)
                                collapsingIds = collapsingIds - deleting
                                selectMode = false
                            }
                        })
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    SgText(
                        "删除（${selectedIds.size}）",
                        role = SgTextRole.Body,
                        color = colors.danger
                    )
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .background(colors.surfaceVariant, SgShape.full)
                        .sgInteractive(shape = SgShape.full, onClick = {
                            selectedIds.forEach { viewModel.setArchived(it, !showArchived) }
                            selectedIds = emptySet()
                            selectMode = false
                        })
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    SgText(
                        if (showArchived) "取消归档" else "归档",
                        role = SgTextRole.Body,
                        color = colors.onSurface
                    )
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .background(colors.surfaceVariant, SgShape.full)
                        .sgInteractive(shape = SgShape.full, onClick = { groupPickerOpen = true })
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    SgText("分组", role = SgTextRole.Body, color = colors.onSurface)
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .background(colors.surfaceVariant, SgShape.full)
                        .sgInteractive(shape = SgShape.full, onClick = {
                            val chosen = display.filter { it.id in selectedIds }
                            val text = chosen.joinToString("\n\n") { memory ->
                                "【${memory.title.ifBlank { memory.content.take(16) }}】\n${memory.content}"
                            }
                            if (text.isNotBlank()) {
                                runCatching {
                                    context.startActivity(
                                        Intent.createChooser(
                                            Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, text)
                                            },
                                            "导出所选记忆"
                                        )
                                    )
                                }
                            }
                        })
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    SgText("导出", role = SgTextRole.Body, color = colors.onSurface)
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(SgShape.full)
                        .sgInteractive(shape = SgShape.full, onClick = {
                            selectMode = false
                            selectedIds = emptySet()
                        })
                        .padding(horizontal = 10.dp, vertical = 10.dp)
                ) {
                    SgText("取消", role = SgTextRole.Body, color = colors.onSurfaceSecondary)
                }
            }
        }
    }

    com.mt.pronto.ui.DeleteConfirmDialog(
        visible = confirmClear,
        message = "将永久删除全部已归档记忆，且无法恢复。",
        onConfirm = {
            viewModel.deleteAllArchived()
            confirmClear = false
        },
        onDismiss = { confirmClear = false }
    )

    if (showPrivacyUnlock) {
        PrivacyUnlockSheet(
            onDismiss = { showPrivacyUnlock = false },
            onUnlock = {
                showPrivacyUnlock = false
                onOpenPrivacySpace(false)
            },
            onDecoy = {
                showPrivacyUnlock = false
                onOpenPrivacySpace(true)
            }
        )
    }

    if (groupPickerOpen) {
        SgBottomSheet(onDismiss = { groupPickerOpen = false }) { dismiss ->
            SheetHeader("移动到分组", onClose = dismiss)
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
            ) {
                GroupPickerRow("未分组", selected = false) {
                    viewModel.moveToGroup(selectedIds, 0L)
                    groupPickerOpen = false
                    selectMode = false
                    selectedIds = emptySet()
                }
                groups.forEach { group ->
                    GroupPickerRow(group.name, selected = false) {
                        viewModel.moveToGroup(selectedIds, group.id)
                        groupPickerOpen = false
                        selectMode = false
                        selectedIds = emptySet()
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun GroupPickerRow(name: String, selected: Boolean, onClick: () -> Unit) {
    val colors = LocalSgColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SgShape.medium)
            .sgInteractive(shape = SgShape.medium, semanticRole = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SgText(name, role = SgTextRole.Body, color = colors.onSurface, modifier = Modifier.weight(1f))
        if (selected) {
            SgIcon(SgIcons.Check, null, tint = colors.onSurface, size = 18.dp)
        }
    }
}

/** 显示隐私记忆前的 PIN 验证弹层；命中诱饵 PIN 时进入空隐私页。 */
@Composable
internal fun PrivacyUnlockSheet(
    onDismiss: () -> Unit,
    onUnlock: () -> Unit,
    onDecoy: () -> Unit = onUnlock
) {
    val context = LocalContext.current
    val colors = LocalSgColors.current
    val view = LocalView.current
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    // PIN 输入期间也不允许截屏
    val hostActivity = view.context.findActivity()
    DisposableEffect(hostActivity) {
        com.mt.pronto.ui.SecureWindow.acquire(hostActivity)
        onDispose { com.mt.pronto.ui.SecureWindow.release(hostActivity) }
    }

    // 开启生物识别时优先弹指纹/人脸，失败或用户选择后再落到 PIN
    val activity = LocalContext.current as? FragmentActivity
    var bioAttempted by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!bioAttempted && activity != null &&
            AppLock.useBiometric(context) && BiometricHelper.isAvailable(context)
        ) {
            bioAttempted = true
            BiometricHelper.authenticate(
                activity = activity,
                onSuccess = onUnlock,
                onFallbackToPin = {}
            )
        }
    }

    val submit: () -> Unit = {
        // 隐私独立 PIN（未设置时回落应用锁 PIN）；诱饵 PIN 进入空页面
        if (AgentPrefs.verifyDecoyPin(context, pin)) {
            onDecoy()
        } else if (AgentPrefs.verifyPrivacyPin(context, pin)) {
            onUnlock()
        } else {
            error = "PIN 不正确"
        }
    }

    SgBottomSheet(onDismiss = onDismiss) { dismiss ->
        SheetHeader("验证 PIN", onClose = dismiss)
        Column(Modifier.padding(horizontal = 20.dp)) {
            SgText(
                "输入 PIN 以显示隐私记忆",
                role = SgTextRole.Label,
                color = colors.onSurfaceSecondary
            )
            Spacer(Modifier.height(12.dp))
            SgTextField(
                value = pin,
                onValueChange = { pin = it.filter { c -> c.isDigit() }.take(8); error = null },
                placeholder = "PIN",
                singleLine = true,
                keyboardType = KeyboardType.NumberPassword,
                isError = error != null,
                errorText = error,
                modifier = Modifier.fillMaxWidth(),
                onDone = submit
            )
            Spacer(Modifier.height(16.dp))
            PrimaryButton(
                text = "显示隐私记忆",
                onClick = submit,
                enabled = pin.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

/**
 * 下拉过程的浮层提示：
 * - offset 只在 [androidx.compose.ui.graphics.graphicsLayer] 的绘制阶段读取，滑动时不重组列表；
 * - 达到阈值后延迟 160ms（松手 / 停稳）再弹 PIN，避免下拉途中误触。
 */
@Composable
private fun PrivacyPullIndicator(
    modifier: Modifier,
    state: PrivacyPullState,
    available: Boolean,
    threshold: Float,
    sheetOpen: Boolean,
    onTrigger: () -> Unit
) {
    val colors = LocalSgColors.current
    val haptic = LocalHapticFeedback.current
    val currentOnTrigger by rememberUpdatedState(onTrigger)

    // 单条 snapshotFlow + collectLatest：offset 变化只重启定时器，不把
    // offset 当 LaunchedEffect key，避免拖动时每帧重组（120Hz 关键）。
    LaunchedEffect(Unit) {
        snapshotFlow { state.armed to state.offset }.collectLatest { (armed, offset) ->
            if (armed) {
                delay(160)
                if (state.armed) {
                    state.armed = false
                    state.offset = 0f
                    currentOnTrigger()
                }
            } else if (offset > 0f) {
                // 没拉到阈值就松手：700ms 后收回提示
                delay(700)
                state.offset = 0f
            }
        }
    }

    // 入口不可用（归档 / 隐私关闭 / PIN 弹层）时立即复位，
    // 防止切页瞬间残留的 armed 还去触发 PIN
    LaunchedEffect(sheetOpen, available) {
        if (!available || sheetOpen) {
            state.offset = 0f
            state.armed = false
        }
    }

    LaunchedEffect(state.armed) {
        if (state.armed) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    if (available) {
        Row(
            modifier = modifier
                .statusBarsPadding()
                .padding(top = 4.dp)
                .graphicsLayer {
                    val progress = (state.offset / threshold).coerceIn(0f, 1f)
                    alpha = progress
                    translationY = -10.dp.toPx() * (1f - progress)
                }
                .clip(SgShape.full)
                .then(
                    if (state.armed) {
                        Modifier.background(colors.onSurface, SgShape.full)
                    } else {
                        Modifier.background(colors.cardSurface, SgShape.full)
                    }
                )
                .padding(horizontal = if (state.armed) 14.dp else 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SgIcon(
                if (state.armed) SgIcons.Lock else SgIcons.ArrowDownward,
                null,
                tint = if (state.armed) colors.surface else colors.onSurfaceSecondary,
                size = 16.dp
            )
            if (state.armed) {
                Spacer(Modifier.width(6.dp))
                SgText(
                    "松开输入密码",
                    role = SgTextRole.Label,
                    color = colors.surface
                )
            }
        }
    }
}

/** 右上弹出菜单行。 */
@Composable
private fun MenuRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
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

/**
 * 记忆卡片：分类圆点 + 分类名 / 时间，正文，图片，选中态。
 *
 * [compact] = true 用于瀑布流窄卡：压缩内边距、时间只显示月/日、首图改为大封面。
 * 卡片位置在 [onGloballyPositioned] 里记录，只在点击时读取，不参与组合。
 */
@Composable
internal fun MemoryCard(
    memory: MemoryEntity,
    selectMode: Boolean,
    selected: Boolean,
    compact: Boolean,
    onClick: (ComposeRect?) -> Unit,
    onLongClick: (() -> Unit)? = null,
    onPressStart: (() -> Unit)? = null
) {
    val colors = LocalSgColors.current
    val timeFmt = remember(compact) {
        SimpleDateFormat(if (compact) "M/d" else "M月d日 HH:mm", Locale.getDefault())
    }
    val categoryLabel = MemorySections.labelOf(memory.category)
    val categoryColor = MemorySections.colorOf(memory.category)
    val cardPadding = if (compact) 12.dp else 16.dp
    // AI / 分享批量导入可能重复；列表也去重，避免缩略图重复
    val images = remember(memory.images) {
        memory.images.filter { it.isNotBlank() }.distinct()
    }
    // 供一镜到底 / 容器变换使用；读只发生在 onClick，不触发重组
    var bounds by remember(memory.id) { mutableStateOf<ComposeRect?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { bounds = it.boundsInWindow() }
            // 去玻璃态：首页卡片改成实色白卡 + 发丝线。
            // 旧实现是 glassConvex（采样页面背景做高斯模糊 + AGSL 折射），
            // 在 120Hz 上每帧都要跑一次离屏采样；纯色底把这块成本整块拿掉，
            // 也让卡片文字对比度不再受背景图影响。
            .background(colors.cardSurface, SgShape.large)
            .then(
                if (selected) Modifier.border(1.dp, colors.onSurface, SgShape.large)
                else Modifier.border(1.dp, colors.hairline, SgShape.large)
            )
            .sgInteractive(
                shape = SgShape.large,
                onLongClick = onLongClick,
                onPressStart = onPressStart,
                onClick = { onClick(bounds) }
            )
            .padding(cardPadding)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(SgShape.full)
                    .background(categoryColor)
            )
            Spacer(Modifier.width(if (compact) 4.dp else 6.dp))
            SgText(categoryLabel, role = SgTextRole.Label, color = colors.onSurfaceSecondary)
            if (memory.realtime) {
                if (compact) {
                    // 窄卡里用一个小圆点代替「实时」胶囊，避免把时间挤掉
                    Spacer(Modifier.width(4.dp))
                    Box(
                        Modifier
                            .size(5.dp)
                            .clip(SgShape.full)
                            .background(colors.onSurface)
                    )
                } else {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier
                            .clip(SgShape.full)
                            .background(colors.surfaceVariant)
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    ) {
                        SgText("实时", role = SgTextRole.Label, color = colors.onSurfaceSecondary)
                    }
                }
            }
            if (memory.archived) {
                Spacer(Modifier.width(if (compact) 4.dp else 6.dp))
                SgText("已归档", role = SgTextRole.Label, color = colors.onSurfaceTertiary)
            }
            Spacer(Modifier.weight(1f))
            SgText(
                timeFmt.format(Date(memory.updatedAt)),
                role = SgTextRole.Label,
                color = colors.onSurfaceTertiary
            )
            if (memory.hasReminder) {
                Spacer(Modifier.width(if (compact) 4.dp else 8.dp))
                SgText("⏰", role = SgTextRole.Label, color = colors.onSurfaceTertiary)
            }
        }
        Spacer(Modifier.height(8.dp))
        SgText(
            text = memory.content.ifBlank { memory.title },
            role = SgTextRole.BodyLarge,
            color = colors.onSurface,
            // 瀑布流卡片允许更长的正文，形成自然的高度差
            maxLines = if (compact) 8 else 6
        )
        if (images.isNotEmpty()) {
            Spacer(Modifier.height(if (compact) 8.dp else 10.dp))
            if (compact) {
                // 窄卡：首图铺满卡片宽度做封面，多图时右下角显示 +N
                val cover = rememberThumbnail(images.first(), maxSize = 480)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(1.1f)
                        .background(colors.surfaceVariant, RoundedCornerShape(12.dp))
                ) {
                    if (cover != null) {
                        Image(
                            bitmap = cover.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    if (images.size > 1) {
                        Box(
                            Modifier
                                .align(Alignment.BottomEnd)
                                .padding(6.dp)
                                .clip(SgShape.full)
                                .background(Color.Black.copy(alpha = 0.55f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            SgText(
                                "+${images.size - 1}",
                                role = SgTextRole.Label,
                                color = Color.White
                            )
                        }
                    }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    images.take(3).forEach { path ->
                        val bitmap = rememberThumbnail(path, maxSize = 480)
                        if (bitmap != null) {
                            Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1.4f)
                                    .clip(RoundedCornerShape(10.dp))
                            )
                        }
                    }
                }
            }
        }
        if (selectMode) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(SgShape.full)
                        .background(if (selected) colors.onSurface else Color.Transparent)
                        .border(1.dp, if (selected) colors.onSurface else colors.hairline, SgShape.full),
                    contentAlignment = Alignment.Center
                ) {
                    if (selected) {
                        SgIcon(SgIcons.Check, null, tint = colors.surface, size = 14.dp)
                    }
                }
                Spacer(Modifier.width(6.dp))
                SgText("已选择", role = SgTextRole.Label, color = colors.onSurfaceSecondary)
            }
        }
    }
}


/**
 * 长按记忆后的删除条：浮在底部导航栏位置，和底栏同一块玻璃材质（sgNavGlass）。
 * deleteTarget 非空时 MainActivity 会隐藏真正的底栏，这条正好占住那个位置。
 * 点「删除」把记忆移入回收站（卡片走 DeleteCollapse 收拢动画），点「取消」关闭。
 *
 * 通过 MemoryPageScaffold 的 overlay 插槽渲染，继承 LocalSgPageBackdrop
 * （只录背景、不含这一条本身），所以是真玻璃且不会递归采样崩溃。
 * 尺寸/材质与 MemoryBottomBar 逐像素一致：淡入淡出，不再从底部滑出。
 */
@Composable
private fun DeleteActionBar(
    target: MemoryEntity?,
    onDelete: (MemoryEntity) -> Unit,
    onCancel: () -> Unit
) {
    val colors = LocalSgColors.current
    // AnimatedVisibility 退场期间 target 已置空：缓存最后一个非空值，
    // 免得玻璃条还在下滑时里面的文字先一步消失。
    val shown = remember { mutableStateOf<MemoryEntity?>(null) }
    if (target != null) shown.value = target
    AnimatedVisibility(
        visible = target != null,
        // 淡隐淡出：只有透明度变化，没有任何位移/缩放，柔和可感知
        enter = fadeIn(animationSpec = tween(durationMillis = 420)),
        exit = fadeOut(animationSpec = tween(durationMillis = 340))
    ) {
        val memory = shown.value ?: return@AnimatedVisibility
        Box(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            contentAlignment = Alignment.BottomCenter
        ) {
            Row(
                modifier = Modifier
                    // 收窄到一半宽：托盘只有首页导航栏的一半，内容保持不动
                    .fillMaxWidth(fraction = 0.5f)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    // 与 MemoryBottomBar 完全同款：SuperellipseShape(24.dp) + 24dp 采样圆角
                    .sgNavGlass(
                        shape = SuperellipseShape(24.dp),
                        // 真采样：pageBackdrop 只录背景层，不含这一条，安全
                        backdrop = LocalSgPageBackdrop.current,
                        cornerRadius = 24.dp,
                        enabled = LocalSgGlassEnabled.current
                    )
                    .padding(horizontal = 6.dp, vertical = 5.dp)
                    // 与首页导航栏等高：NavTab(50dp) + 内边距(5+5)=60dp
                    .heightIn(min = 60.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    SgText("删除这条记忆？", role = SgTextRole.Body, color = colors.onSurface)
                    val label = memory.title.ifBlank {
                        memory.content.lineSequence().firstOrNull { it.isNotBlank() } ?: "这条记忆"
                    }
                    SgText(
                        label,
                        role = SgTextRole.Label,
                        color = colors.onSurfaceSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(SgShape.full)
                        .sgInteractive(shape = SgShape.full, onClick = onCancel)
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    SgText("取消", role = SgTextRole.Body, color = colors.onSurfaceSecondary)
                }
                Spacer(Modifier.width(6.dp))
                Row(
                    modifier = Modifier
                        .clip(SgShape.full)
                        .background(colors.danger, SgShape.full)
                        .sgInteractive(shape = SgShape.full, onClick = { onDelete(memory) })
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SgIcon(SgIcons.DeleteOutline, null, tint = colors.onAction, size = 16.dp)
                    Spacer(Modifier.width(6.dp))
                    SgText("删除", role = SgTextRole.Body, color = colors.onAction)
                }
            }
        }
    }
}
