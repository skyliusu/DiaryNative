package com.mt.pronto.ui.memory

import android.app.Activity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.launch
import com.mt.pronto.ui.rememberReducedMotion
import com.mt.pronto.ui.transitionEnter

import com.mt.pronto.ui.transitionExit
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.mt.pronto.AgentPrefs
import com.mt.pronto.core.motion.MotionPrefs
import com.mt.pronto.data.db.MemorySections
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.LocalSgDark
import com.mt.pronto.ui.LocalSgGlassEnabled
import com.mt.pronto.ui.SgHeaderActionButton
import com.mt.pronto.ui.SgIcon
import com.mt.pronto.ui.SgPageHeader
import com.mt.pronto.ui.SgGlassShape
import com.mt.pronto.ui.SgMotion
import com.mt.pronto.ui.SgShape
import com.mt.pronto.ui.SgSpacing
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.sgContentWidth
import com.mt.pronto.ui.sgGlass
import com.mt.pronto.ui.sgNavGlass
import com.mt.pronto.ui.sgTopBarFeatherMask
import com.mt.pronto.ui.sgTopBarGlass
import com.mt.pronto.ui.sgPageContainer
import com.mt.pronto.ui.sgAnimatedGradient
import com.mt.pronto.ui.LocalSgPageBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.mt.pronto.ui.sgInteractive
import com.mt.pronto.ui.sgPopupEnter
import com.mt.pronto.ui.sgPopupExit
import com.mt.pronto.ui.SgIcons
import com.mt.pronto.ui.sgSkeuWhite
import com.mt.pronto.ui.SuperellipseShape
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.CardColors

/* ================================================================== */
/* 主页导航                                                            */
/* ================================================================== */

/** 主页三个页签：记忆 / 分组 / 提醒事项。 */
enum class MemoryPage(val label: String, val icon: ImageVector) {
    MEMORY("记忆", SgIcons.Description),
    GROUPS("分组", SgIcons.Folder),
    REMINDERS("提醒事项", SgIcons.EventNote)
}

/**
 * 悬浮底栏：**整条纯白拟物导航栏**——左「问拾光」✦、中「记忆 / 分组 / 提醒事项」、
 * 右「新建记忆」+，三个动作合并进同一条胶囊里。
 * 页签支持点击切换；页面级左右滑动由 [MainActivity] 的横向手势驱动。
 */
@Composable
fun MemoryBottomBar(
    selected: MemoryPage,
    onPage: (MemoryPage) -> Unit,
    onChat: () -> Unit,
    /** 当前可见页签（与左右滑动切页共用同一份顺序）。 */
    pages: List<MemoryPage> = MemoryPage.entries.toList(),
    /** 回传「+」按钮在窗口中的位置，用于弹层从按钮处展开。 */
    onAdd: (androidx.compose.ui.geometry.Rect?) -> Unit,
    /** 页面真实背景层：底栏玻璃采样它做 28px 模糊 + 170% 饱和 + 位移折射褶皱。 */
    backdrop: com.kyant.backdrop.Backdrop? = null
) {
    val colors = LocalSgColors.current
    val dark = LocalSgDark.current
    var addBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val visiblePages = pages.ifEmpty { MemoryPage.entries.toList() }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding(),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .sgContentWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                // 底栏托盘：28px 模糊 + 170% 饱和 + 10% 白底 + 1dp 内白亮边 + 边缘位移折射褶皱
                .sgNavGlass(
                    shape = SuperellipseShape(24.dp),
                    backdrop = backdrop,
                    cornerRadius = 24.dp,
                    enabled = LocalSgGlassEnabled.current
                )
                .padding(horizontal = 6.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 左：✦ 问拾光
            NavIconButton(
                icon = SgIcons.AutoAwesome,
                contentDescription = "问拾光",
                tint = colors.onSurface,
                onClick = onChat
            )

            // 中：页签
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                visiblePages.forEach { page ->
                    NavTab(
                        page = page,
                        selected = page == selected,
                        onClick = { onPage(page) }
                    )
                }
            }

            // 右：+ 新建记忆（记下按钮位置，作为弹层展开的起点）
            NavIconButton(
                icon = SgIcons.Add,
                contentDescription = "新建记忆",
                tint = colors.onSurface,
                onPositioned = { addBounds = it },
                onClick = { onAdd(addBounds) }
            )
        }
    }
}

/**
 * 导航栏内页签：悬浮拟物图标 + 文字。
 * 图标坐在凸起的小方块上（选中时方块底色更亮、文字用主文字色），
 * 底栏本身是玻璃，白面小方块浮在上面读起来像实体按键。
 */
@Composable
private fun NavTab(page: MemoryPage, selected: Boolean, onClick: () -> Unit) {
    val colors = LocalSgColors.current
    Column(
        modifier = Modifier
            .clip(SgShape.full)
            .sgInteractive(shape = SgShape.full, semanticRole = null, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .then(
                    // 选中：悬浮白按键；未选中：融进托盘，不画任何底与线
                    if (selected) Modifier.sgSkeuWhite(shape = SuperellipseShape(10.dp)) else Modifier
                ),
            contentAlignment = Alignment.Center
        ) {
            SgIcon(
                imageVector = page.icon,
                contentDescription = page.label,
                // 底栏压在壁纸 + 玻璃上，未选中也要够读：用 onSurface 的 80%，
                // 而不是二级/三级灰（照片一花就糊）
                tint = if (selected) colors.action else colors.onSurface.copy(alpha = 0.72f),
                size = 18.dp
            )
        }
        Spacer(Modifier.height(4.dp))
        SgText(
            text = page.label,
            role = SgTextRole.Label,
            color = if (selected) colors.action else colors.onSurfaceSecondary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
        )
    }
}

/** 导航栏内的纯图标动作（左侧 AI / 右侧 +）：同样坐在悬浮小方块上。 */
@Composable
private fun NavIconButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    onPositioned: (androidx.compose.ui.geometry.Rect) -> Unit = {},
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .onGloballyPositioned { onPositioned(it.boundsInWindow()) }
            .sgInteractive(shape = SgShape.full, semanticRole = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .sgSkeuWhite(shape = SuperellipseShape(11.dp)),
            contentAlignment = Alignment.Center
        ) {
            SgIcon(icon, contentDescription, tint = tint, size = 20.dp)
        }
    }
}

/* ================================================================== */
/* 页面骨架                                                            */
/* ================================================================== */

/**
 * 记忆背景层：把当前选择的背景（纯色 / 风景 / 自定义图 / 流动渐变）画进
 * [LocalSgPageBackdrop] 采样层。层内**只放背景、不放卡片**，玻璃才不会自引用。
 * 记忆页与工具箱子页共用，保证玻璃折射的是同一份真实背景。
 */
@Composable
internal fun SgPageBackgroundLayer(
    backdrop: com.kyant.backdrop.backdrops.LayerBackdrop,
    modifier: Modifier = Modifier
) {
    val colors = LocalSgColors.current
    val dark = LocalSgDark.current
    val context = LocalContext.current
    val prefs = remember {
        context.applicationContext.getSharedPreferences(
            "agentdai_settings",
            android.content.Context.MODE_PRIVATE
        )
    }
    var backgroundId by remember {
        mutableStateOf(com.mt.pronto.AppearancePrefs.memoryBackground(context))
    }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == com.mt.pronto.AppearancePrefs.KEY_MEMORY_BACKGROUND) {
                backgroundId = com.mt.pronto.AppearancePrefs.memoryBackground(context)
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    // 首帧吃缓存里已解码的位图：冷启动时首页背景若从 null 起步，
    // 会先铺一层近白的 colors.bg 再切到真实图片，看起来像白屏闪一下。
    var sceneBitmap by remember(backgroundId) {
        mutableStateOf(MemoryBackgrounds.peekScene(backgroundId))
    }
    LaunchedEffect(backgroundId) {
        sceneBitmap = MemoryBackgrounds.loadSceneBitmap(context, backgroundId)
    }
    val solidColor = MemoryBackgrounds.solidFor(backgroundId, dark)
    val sceneFile = MemoryBackgrounds.filePath(backgroundId)
    Box(modifier.fillMaxSize().layerBackdrop(backdrop)) {
        when {
            solidColor != null -> Box(Modifier.fillMaxSize().background(solidColor))
            sceneFile != null -> UserImageBackground(path = sceneFile, initial = sceneBitmap)
            sceneBitmap != null -> SceneImageBackground(bitmap = sceneBitmap!!)
            else -> Box(
                Modifier
                    .fillMaxSize()
                    .background(colors.bg)
                    .sgAnimatedGradient(
                        colors = colors.bgGradient,
                        durationMs = 11000,
                        travel = 0.85f
                    )
            )
        }
    }
}

/**
 * 顶栏悬浮时的内容上内衬：顶栏渐进模糊开启时 = 状态栏高 + 顶栏高，关闭时 = 0。
 * 列表用 contentPadding.top 让出这段，但**视口从屏幕 y=0 开始** —— 内容能滚到状态栏与
 * 顶栏下面被渐进模糊糊掉（这是 HyperOS 那种「上滑内容渐渐糊进顶栏」的关键）。
 *
 * 必须包含状态栏高度：视口一旦被 windowInsetsPadding(statusBars) 下移，被录制的
 * backdrop 层就在状态栏下沿出现一条「有内容 / 无内容」的硬边界，模糊跨过它会被
 * 糊成一条横线（用户反馈的「状态栏下面有一条线」就是这么来的）。
 */
val LocalSgTopBarInset = androidx.compose.runtime.compositionLocalOf { 0.dp }

/** 主页通用骨架：状态栏避让 + 大标题 + 右上圆形动作按钮；宽屏限宽居中。 */
@Composable
fun MemoryPageScaffold(
    title: String,
    actions: List<Pair<ImageVector, String>> = emptyList(),
    onAction: (Int) -> Unit = {},
    // 底部浮层插槽：与 content 同处 LocalSgPageBackdrop 作用域，可用真实背景做玻璃采样。
    // 必须放在这里而不是页面根层——根层拿不到 pageBackdrop，只能回退合成底色。
    overlay: @Composable () -> Unit = {},
    content: @Composable () -> Unit
) {
    val colors = LocalSgColors.current
    val pageBackdrop = rememberLayerBackdrop()
    val motion by MotionPrefs.state.collectAsState()
    // 顶栏 HyperOS 玻璃采样层：录「背景 + 滚动内容」整层，顶栏玻璃采样它做实时模糊。
    val headerBackdrop = rememberLayerBackdrop()
    // 顶栏高 = headerVertical×2 + headerButton；内容占位必须与它逐像素一致。
    val headerHeight = SgSpacing.headerVertical * 2 + SgSpacing.headerButton
    // 状态栏高度：掩码要把这一段整段算作「满强度模糊带」，否则状态栏会读作半透明。
    val statusBarInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val headerActions: (@Composable androidx.compose.foundation.layout.RowScope.() -> Unit)? =
        if (actions.isEmpty()) null else {
            {
                // 动作各自是一枚悬浮白圆钮：白底 + 上亮下暗渐变，无描边、无阴影
                actions.forEachIndexed { index, pair ->
                    SgHeaderActionButton(
                        icon = pair.first,
                        contentDescription = pair.second,
                        onClick = { onAction(index) }
                    )
                }
            }
        }
    if (!motion.topBarBlur) {
        // 关：原版式 —— 顶栏在流内，内容从它下方开始。
        Box(Modifier.fillMaxSize()) {
            // 记忆页真实背景：单独一层，只包背景、不包卡片。
            // 卡片玻璃采样这一层做高斯模糊（层内没有卡片，避免自引用）。
            SgPageBackgroundLayer(pageBackdrop)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.statusBars),
                contentAlignment = Alignment.TopCenter
            ) {
                CompositionLocalProvider(LocalSgPageBackdrop provides pageBackdrop) {
                    Column(Modifier.sgPageContainer()) {
                        // HyperOS 大标题顶栏：标题让出空间，动作多时也不会把图标挤出屏幕
                        SgPageHeader(
                            title = title,
                            titleRole = SgTextRole.TitleXLarge,
                            actions = headerActions
                        )
                        content()
                    }
                    overlay()
                }
            }
        }
    } else {
        // 开：HyperOS 顶栏 —— 内容全屏滚动，玻璃顶栏悬浮其上。
        // 外层 layerBackdrop 录「背景+内容」：卡片玻璃采样的仍是内层
        // pageBackdrop（只有背景），不会自引用。
        Box(Modifier.fillMaxSize().layerBackdrop(headerBackdrop)) {
            SgPageBackgroundLayer(pageBackdrop)
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter
            ) {
                CompositionLocalProvider(
                    LocalSgPageBackdrop provides pageBackdrop,
                    // 视口从 y=0 起：让出「状态栏 + 顶栏」这段，内容才能连续地滚进模糊带
                    LocalSgTopBarInset provides statusBarInset + headerHeight
                ) {
                    // 内容视口从屏幕顶部开始：列表用 contentPadding 让出顶栏高度，
                    // 滚动时条目会从顶栏下方穿过，被渐进模糊实时糊掉。
                    Column(Modifier.sgPageContainer()) {
                        content()
                    }
                    overlay()
                }
            }
        }
        // 悬浮顶栏：全出血渐进模糊（含状态栏区）。拆两层：
        // ①模糊层 = 整条全强度模糊 + 自上而下 alpha 掩码（顶部全糊、底部透出清晰内容）；
        // ②内容层 = 标题与动作按钮，不参与掩码，始终锐利。
        Box(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    // 掩码必须在外层：drawWithContent 只能裁到它内部（下方）绘制的内容，
                    // 反过来写就会先画完玻璃再无对象可裁，模糊不带渐变。
                    // minOpaqueHeight：状态栏整段 + 12dp 都画满强度模糊（沉浸），再往下渐隐。
                    .sgTopBarFeatherMask(
                        blurRamp = 0.55f,
                        minOpaqueHeight = statusBarInset + 12.dp
                    )
                    .sgTopBarGlass(backdrop = headerBackdrop, blurRadius = 48.dp)
            )
            // 浮层顶栏是采样层的**兄弟**（不在 headerBackdrop 里，不会自引用），
            // 这里补上 pageBackdrop：顶栏圆钮的玻璃采样真实壁纸，而不是合成底色。
            CompositionLocalProvider(LocalSgPageBackdrop provides pageBackdrop) {
                Box(modifier = Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars)) {
                    SgPageHeader(
                        title = title,
                        titleRole = SgTextRole.TitleXLarge,
                        actions = headerActions
                    )
                }
            }
        }
    }
}

/** 筛选胶囊行：全部 / 生活 / 工作 / 随手记。 */
@Composable
fun SectionChips(selected: String, onSelect: (String) -> Unit) {
    val colors = LocalSgColors.current
    val options = listOf("" to "全部") + MemorySections.all.map { it.id to it.label }
    // 每颗胶囊各自是一枚悬浮白按钮：白底 + 上亮下暗渐变，无描边；
    // 选中那颗换成反向渐变，看起来是「按下去」的凹面，状态不用线条也能读出来
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        options.forEach { (id, label) ->
            val isSel = id == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .sgSkeuWhite(shape = SgShape.full, pressed = isSel)
                    .sgInteractive(shape = SgShape.full, semanticRole = null, onClick = { onSelect(id) })
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                SgText(
                    text = label,
                    role = SgTextRole.Body,
                    color = if (isSel) colors.onSurface else colors.onSurfaceSecondary
                )
            }
        }
    }
}

/** 视频版空态：灰色圆 + 白色对勾 + 标题 + 副标题 + 可选蓝色按钮。 */
@Composable
fun CheckEmptyState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
    icon: ImageVector = SgIcons.Check
) {
    val colors = LocalSgColors.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(SgShape.full)
                .background(colors.onSurfaceTertiary.copy(alpha = 0.55f)),
            contentAlignment = Alignment.Center
        ) {
            SgIcon(icon, null, tint = Color.White, size = 36.dp)
        }
        Spacer(Modifier.height(16.dp))
        SgText(text = title, role = SgTextRole.TitleLarge, color = colors.onSurface)
        Spacer(Modifier.height(6.dp))
        SgText(
            text = subtitle,
            role = SgTextRole.Body,
            color = colors.onSurfaceSecondary,
            textAlign = TextAlign.Center
        )
        if (actionText != null && onAction != null) {
            Spacer(Modifier.height(20.dp))
            Box(
                modifier = Modifier
                    .background(colors.onSurface, SgShape.full)
                    .sgInteractive(shape = SgShape.full, onClick = onAction)
                    .padding(horizontal = 22.dp, vertical = 12.dp)
            ) {
                SgText(text = actionText, role = SgTextRole.BodyLarge, color = colors.surface)
            }
        }
    }
}

/* ================================================================== */
/* 顶栏「更多」菜单                                                     */
/* ================================================================== */

/**
 * 顶栏「更多」弹出菜单：遮罩淡入淡出，菜单本体从右上角按钮处轻微放大展开
 * （HyperOS 菜单动效），关闭时同样有退场动画。
 *
 * 调用点须位于填满屏幕的 `Box` 内：本组件用 [BoxScope] 把菜单锚定到右上角。
 */
@Composable
fun BoxScope.SgOverflowMenu(
    visible: Boolean,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalSgColors.current
    val reduced = rememberReducedMotion()
    AnimatedVisibility(
        visible = visible,
        enter = if (reduced) {
            EnterTransition.None
        } else {
            fadeIn(
                animationSpec = tween(
                    durationMillis = SgMotion.durationScrim,
                    easing = SgMotion.easingDecelerate
                )
            )
        },
        exit = if (reduced) {
            ExitTransition.None
        } else {
            fadeOut(
                animationSpec = tween(
                    durationMillis = SgMotion.durationScrim,
                    easing = SgMotion.easingAccelerate
                )
            )
        }
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .sgInteractive(semanticRole = null, showHover = false, onClick = onDismiss)
        )
    }
    // 宽度按页面限宽居中，菜单本身锚定到内容列右上角；
    // 缩放锚点用卡片自己的右上角（1, 0），观感就是「从更多按钮下方展开」。
    Box(
        Modifier.fillMaxWidth(),
        contentAlignment = Alignment.TopCenter
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .sgContentWidth(),
            contentAlignment = Alignment.TopEnd
        ) {
            AnimatedVisibility(
                visible = visible,
                modifier = Modifier.padding(top = 108.dp, end = 20.dp),
                enter = sgPopupEnter(TransformOrigin(1f, 0f)),
                exit = sgPopupExit(TransformOrigin(1f, 0f))
            ) {
                Column(
                    modifier = Modifier
                        .background(colors.cardSurface, SgGlassShape.popup)
                        .width(200.dp)
                        .padding(vertical = 6.dp),
                    content = content
                )
            }
        }
    }
}

/* ================================================================== */
/* 底部弹层                                                            */
/* ================================================================== */

/**
 * 自制底部弹层（工程未引入 material3）：半透明遮罩点击关闭；本体拦截点击不穿透。
 *
 * 实现要点：**不用 Dialog**，直接在 Activity 窗口内绘制遮罩 + 底部弹层。
 * Compose `Dialog` 的窗口高度由其自行管理（WRAP_CONTENT），内容会被窗口裁掉
 * （底部按钮只露一半就是这个原因）；放进 Activity 窗口就没有这个问题。
 */
@Composable
fun SgBottomSheet(
    onDismiss: () -> Unit,
    /**
     * true 时用液态玻璃（采样页面背景做模糊 + 折射）；默认 false = 纯白纸面。
     * 3.12.9 起二级弹层统一走白底极简风，玻璃只留给底栏这类悬浮控件。
     */
    glass: Boolean = false,
    /** [dismiss] 是带动画的关闭入口：内部按钮 / 标题栏关闭都应调用它，而不是直接关。 */
    content: @Composable (dismiss: () -> Unit) -> Unit
) {
    val colors = LocalSgColors.current
    val dark = LocalSgDark.current
    val hostView = LocalView.current
    val consumeClick = remember { MutableInteractionSource() }
    val sheetShape = SgGlassShape.sheet

    // HyperOS 弹层：从底部滑入 + 遮罩淡入；关闭先反向播完再移除本层
    val reduced = rememberReducedMotion()
    val progress = remember { Animatable(if (reduced) 1f else 0f) }
    var closing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        if (!reduced) {
            // HyperOS 进场：明显回弹的 spring（damping 0.6）
            progress.animateTo(1f, transitionEnter())
        }
    }

    /** 带动画关闭：先播收回，动画结束后再通知外层移除。 */
    fun requestDismiss() {
        if (closing) return
        closing = true
        scope.launch {
            if (!reduced) {
                progress.animateTo(0f, transitionExit())
            }
            onDismiss()
        }
    }

    // 返回键先关弹层本体（带动画），不穿透到底下的页面
    BackHandler { requestDismiss() }

    // 弹层打开期间状态栏压在黑色遮罩上：图标改浅色，关闭后按主题还原
    DisposableEffect(Unit) {
        val window = (hostView.context as? Activity)?.window
        if (window != null) {
            WindowCompat.getInsetsController(window, hostView).apply {
                isAppearanceLightStatusBars = false
            }
        }
        onDispose {
            if (window != null) {
                WindowCompat.getInsetsController(window, hostView).apply {
                    isAppearanceLightStatusBars = !dark
                }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        // 遮罩：直接用颜色 alpha 画，不额外开全屏图层（120Hz 下更省合成带宽）
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(
                        color = Color.Black,
                        alpha = 0.35f * progress.value.coerceIn(0f, 1f)
                    )
                }
                .clickable(
                    interactionSource = consumeClick,
                    indication = null,
                    onClick = { requestDismiss() }
                )
        )

        // 弹层：从底部滑入滑出
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .sgContentWidth()
                .graphicsLayer { translationY = size.height * (1f - progress.value) }
                // 键盘 / 状态栏 / 导航栏 / 挖孔一次避让：键盘弹出时弹层整体抬高，
                // 内容超高时由内部 verticalScroll 消化，输入框与按钮不会被键盘或手势条盖住。
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 12.dp, vertical = 12.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { /* 拦截：点击弹层本体不关闭 */ }
                .clip(sheetShape)
                .then(
                    if (glass) {
                        Modifier.sgGlass(
                            shape = sheetShape,
                            surfaceAlpha = 0f,
                            blurRadius = 24.dp,
                            lensRadius = 32.dp
                        )
                    } else {
                        Modifier.background(colors.cardSurface, sheetShape)
                    }
                )
                .verticalScroll(rememberScrollState())
        ) {
            content { requestDismiss() }
        }
    }
}

/* ================================================================== */
/* 弹层头                                                              */
/* ================================================================== */

/** 弹层头：左关闭圆钮 + 居中标题 + 右确认圆钮（可禁用）。 */
@Composable
fun SheetHeader(
    title: String,
    onClose: () -> Unit,
    onConfirm: (() -> Unit)? = null,
    confirmEnabled: Boolean = true
) {
    val colors = LocalSgColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        SheetCircleButton(
            icon = SgIcons.Close,
            contentDescription = "关闭",
            onClick = onClose,
            modifier = Modifier.align(Alignment.CenterStart)
        )
        SgText(
            text = title,
            role = SgTextRole.TitleMedium,
            color = colors.onSurface,
            modifier = Modifier.align(Alignment.Center)
        )
        if (onConfirm != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(44.dp)
                    .background(
                        if (confirmEnabled) colors.onSurface else colors.surfaceVariant,
                        SgShape.full
                    )
                    .sgInteractive(
                        enabled = confirmEnabled,
                        shape = SgShape.full,
                        semanticRole = null,
                        onClick = onConfirm
                    ),
                contentAlignment = Alignment.Center
            ) {
                SgIcon(
                    SgIcons.Check,
                    "确认",
                    tint = if (confirmEnabled) colors.surface else colors.onSurfaceTertiary,
                    size = 22.dp
                )
            }
        }
    }
}

/** 弹层内圆形按钮（悬浮拟物：白面 + 柔和投影 + 顶部高光）。 */
@Composable
internal fun SheetCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalSgColors.current
    Box(
        modifier = modifier
            .size(44.dp)
            .background(colors.surfaceVariant, SgShape.full)
            .sgInteractive(shape = SgShape.full, semanticRole = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        SgIcon(icon, contentDescription, tint = colors.onSurface, size = 20.dp)
    }
}

/** 小节灰标题（内容 / 分类 / 图片 / 选项 …）。 */
@Composable
fun SheetSectionLabel(text: String) {
    val colors = LocalSgColors.current
    SgText(
        text = text,
        role = SgTextRole.Label,
        color = colors.onSurfaceTertiary,
        modifier = Modifier.padding(start = 4.dp, bottom = 6.dp)
    )
}

/** 底部弹层内的白卡容器。 */
@Composable
fun SheetCard(content: @Composable () -> Unit) {
    val colors = LocalSgColors.current
    MiuixCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 28.dp,
        colors = remember(colors) {
            CardColors(color = colors.surface.copy(alpha = 0.70f), contentColor = colors.onSurface)
        },
        insideMargin = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
    ) {
        content()
    }
}

/** 底部弹层内的行：左侧内容 + 右侧插槽，行高 ≥ 48dp。 */
@Composable
fun SheetRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    val colors = LocalSgColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .then(
                if (onClick != null) {
                    Modifier.sgInteractive(shape = SgShape.medium, semanticRole = null, onClick = onClick)
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            SgText(text = title, role = SgTextRole.BodyLarge, color = colors.onSurface)
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                SgText(text = subtitle, role = SgTextRole.Label, color = colors.onSurfaceSecondary)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

/**
 * 照片背景压暗层：照片整体比纯色底亮得多，直接铺会把顶栏大标题、
 * 卡片上的二级文字和底栏玻璃压得发灰。这里按「上一刀、下一刀、中间留亮」
 * 的方式压：顶部压住标题区，底部压住底栏区，中间保留照片本身的通透感。
 * 亮色压黑（保住深色文字的对比），暗色压得更狠（照片相对暗底太刺眼）。
 */
@Composable
private fun PhotoScrim(modifier: Modifier = Modifier) {
    val dark = LocalSgDark.current
    // 亮色模式文字是深色（onSurface ≈ #2B2D33），照片要往白里压才读得清；
    // 暗色模式文字是浅色，照片要往黑里压。压的方向反了就会「越压越看不清」。
    val veil = if (dark) Color.Black else Color.White
    val topAlpha = if (dark) 0.46f else 0.46f
    val midAlpha = if (dark) 0.20f else 0.18f
    val lowAlpha = if (dark) 0.16f else 0.12f
    val bottomAlpha = if (dark) 0.50f else 0.52f
    Box(
        modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0f to veil.copy(alpha = topAlpha),
                    0.24f to veil.copy(alpha = midAlpha),
                    0.55f to veil.copy(alpha = lowAlpha),
                    1f to veil.copy(alpha = bottomAlpha)
                )
            )
    )
}

/** 风景照背景：内置照片按中位裁切铺满整页，再压一层保证文字可读的暗角。 */
@Composable
internal fun SceneImageBackground(bitmap: android.graphics.Bitmap) {
    Box(Modifier.fillMaxSize()) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        PhotoScrim()
    }
}

/** 用户自定义图片背景：本地路径按中位裁切铺满整页；文件丢失时回落页面底色。 */
@Composable
internal fun UserImageBackground(path: String, initial: android.graphics.Bitmap? = null) {
    val context = LocalContext.current
    // initial：调用方从 MemoryBackgrounds 缓存同步取到的已解码位图。
    // 有它就省掉首帧的 colors.bg 闪白，并跳过这次重复解码（LaunchedEffect 里
    // loadSceneBitmap 命中同一份缓存会直接返回）。
    var bitmap by remember(path) { mutableStateOf(initial) }
    LaunchedEffect(path) {
        bitmap = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(path, bounds)
                val maxEdge = 1600
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= maxEdge || bounds.outHeight / (sample * 2) >= maxEdge) {
                    sample *= 2
                }
                val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                android.graphics.BitmapFactory.decodeFile(path, opts)
            }.getOrNull()
        }
    }
    val colors = LocalSgColors.current
    val bmp = bitmap
    if (bmp != null) {
        Box(Modifier.fillMaxSize()) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            PhotoScrim()
        }
    } else {
        Box(Modifier.fillMaxSize().background(colors.bg))
    }
}

/** 高度下限与触控约定一致（52dp 行高已满足）。 */