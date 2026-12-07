package com.mt.pronto.ui.memory

import androidx.compose.foundation.background
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.mt.pronto.SettingsPrefs
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.LocalSgPageBackdrop
import com.mt.pronto.ui.LocalSgDark
import com.mt.pronto.ui.SgIcon
import com.mt.pronto.ui.SgIcons
import com.mt.pronto.ui.SgShape
import com.mt.pronto.ui.SgSpacing
import com.mt.pronto.ui.SgSwitch
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.SuperellipseShape
import com.mt.pronto.core.motion.MotionPrefs
import com.mt.pronto.ui.glassConvex
import com.mt.pronto.ui.sgInteractive
import com.mt.pronto.ui.sgTopBarFeatherMask
import com.mt.pronto.ui.sgTopBarGlass
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.mt.pronto.ui.sgPageContainer

/* ================================================================== */
/* 设置中心公共骨架与行组件（所有设置子页复用）                          */
/* 3.15.8 起改为「居中标题 + 圆形返回钮 + 分组灰标 + 白色大圆角卡片」   */
/* ================================================================== */

/** 卡片圆角：白色分组卡片统一 24dp 连续圆角（对齐参考图的大圆角卡片）。 */
private val SettingsCardShape = SuperellipseShape(24.dp)

/** 卡片左右内衬：分组标题与行文字共用同一条 16dp 网格线。 */
private val SettingsCardInset = 16.dp

/** 行的统一最小高度：单行 64dp（图标瓦片 36 + 上下各 14），带副标题由内容自然撑到 69dp。 */
private val RowMinHeight = 64.dp

/** 卡片内外观：浅色模式下一律纯白，与灰底页面形成对比（对齐参考图）。 */
@Composable
private fun settingsCardColor(): Color {
    val colors = LocalSgColors.current
    val dark = LocalSgDark.current
    return if (dark) colors.surface else Color.White
}

/** 顶栏：左返回圆钮 + 居中标题（极简一行，供骨架与悬浮玻璃层复用）。 */
@Composable
private fun SettingsTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalSgColors.current
    Box(
        modifier
            .fillMaxWidth()
            .padding(horizontal = SgSpacing.screenHorizontal, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        SgText(
            text = title,
            role = SgTextRole.TitleLarge,
            color = colors.onSurface,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center
        )
        // 返回钮压在标题层之上，靠 Row 的起点对齐
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SettingsHeaderBackButton(onBack)
        }
    }
}

/**
 * 设置页列表体：所有设置子页共用的滚动区。
 * [topInset] 由骨架注入 —— 顶栏模糊开启时 = 状态栏高 + 顶栏高，内容因此能滚到
 * 悬浮顶栏与状态栏下面被渐进模糊糊掉；关闭时只让出普通行距。
 */
@Composable
private fun ColumnScope.SettingsList(
    subtitle: String?,
    topInset: Dp,
    bottomInset: Dp,
    content: @Composable () -> Unit
) {
    val colors = LocalSgColors.current
    LazyColumn(
        Modifier
            .fillMaxWidth()
            .weight(1f),
        contentPadding = PaddingValues(
            start = SgSpacing.screenHorizontal,
            end = SgSpacing.screenHorizontal,
            top = topInset,
            bottom = bottomInset
        )
    ) {
        item {
            Spacer(Modifier.height(8.dp))
        }
        if (subtitle != null) {
            item {
                SgText(
                    text = subtitle,
                    role = SgTextRole.Label,
                    color = colors.onSurfaceSecondary,
                    modifier = Modifier.padding(start = SettingsCardInset, bottom = 8.dp)
                )
            }
        }
        item {
            content()
        }
        item {
            Spacer(Modifier.height(40.dp))
        }
    }
}

/**
 * 设置子页骨架：
 * - 顶部一行：左侧 40dp 圆形返回钮，标题居中；
 * - 内容区横向 20dp 边距（= SgSpacing.screenHorizontal），分组标题（灰）与白色卡片交替；
 * - 顶栏渐进模糊开启时，顶栏改为悬浮玻璃，内容从屏幕顶部滚过其下方被实时糊掉。
 */
@Composable
fun SettingsScaffold(
    title: String,
    onBack: () -> Unit,
    subtitle: String? = null,
    content: @Composable () -> Unit
) {
    val colors = LocalSgColors.current
    val motion by MotionPrefs.state.collectAsState()
    if (!motion.topBarBlur) {
        // 关：原版式 —— 顶栏在流内，内容从它下方开始。
        Box(
            Modifier
                .fillMaxSize()
                .background(colors.bg)
                .statusBarsPadding()
                .navigationBarsPadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(Modifier.sgPageContainer()) {
                SettingsTopBar(title = title, onBack = onBack)
                SettingsList(subtitle = subtitle, topInset = 0.dp, bottomInset = 0.dp, content = content)
            }
        }
        return
    }

    // 开：与记忆页同一套 HyperOS 悬浮渐变模糊顶栏。
    val headerBackdrop = rememberLayerBackdrop()
    val statusBarInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navigationInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val density = LocalDensity.current
    // 顶栏高先用标称值（8dp×2 + 40dp 圆钮）顶着，实测后再按真实高度修正，
    // 避免首帧列表内衬跳动；单行标题实际就是 56dp。
    var headerHeight by remember { mutableStateOf(8.dp * 2 + 40.dp) }
    val extent = statusBarInset + headerHeight

    // 关键：顶栏必须与采样层**平级**，不能放进 layerBackdrop 里 ——
    // 玻璃若采样到「包含自己的图层」就是自引用，会直接崩（Backdrop 递归）。
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(colors.bg).layerBackdrop(headerBackdrop)) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                // 视口从 y=0 起：内容才能连续滚进状态栏与顶栏下面
                CompositionLocalProvider(LocalSgTopBarInset provides extent) {
                    Column(Modifier.sgPageContainer()) {
                        SettingsList(
                            subtitle = subtitle,
                            topInset = extent,
                            bottomInset = navigationInset + 40.dp,
                            content = content
                        )
                    }
                }
            }
        }
        // 悬浮顶栏：全出血渐进模糊（含状态栏区）。拆两层：
        // ①模糊层 = 整条全强度模糊 + 自上而下 alpha 掩码（顶部全糊、底部透出清晰内容）；
        // ②标题层 = 返回钮与标题，不参与掩码，始终锐利。
        Box(Modifier.fillMaxWidth().align(Alignment.TopCenter)) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    // 掩码必须在外层：drawWithContent 只能裁到它内部（下方）绘制的内容，
                    // 反过来写就会先画完玻璃再无对象可裁，模糊不带渐变。
                    .sgTopBarFeatherMask(
                        blurRamp = 0.55f,
                        minOpaqueHeight = statusBarInset + 12.dp
                    )
                    .sgTopBarGlass(backdrop = headerBackdrop, blurRadius = 48.dp)
            )
            // 顶栏是采样层的兄弟，不参与 headerBackdrop 录制；
            // 把 headerBackdrop 借给圆钮玻璃当采样源，返回钮才能透出真实滚动内容。
            CompositionLocalProvider(LocalSgPageBackdrop provides headerBackdrop) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.statusBars)
                ) {
                    SettingsTopBar(
                        title = title,
                        onBack = onBack,
                        modifier = Modifier.onSizeChanged {
                            headerHeight = with(density) { it.height.toDp() }
                        }
                    )
                }
            }
        }
    }
}

/** 圆形返回钮：40dp 实心底 + 20dp 箭头，与标题垂直居中。 */
@Composable
private fun SettingsHeaderBackButton(onBack: () -> Unit) {
    val colors = LocalSgColors.current
    Box(
        modifier = Modifier
            .size(40.dp)
            // 与记忆页顶栏同一套圆形玻璃：设置页顶栏同样压在内容与壁纸上
            .glassConvex(shape = SgShape.full, elevation = 6.dp)
            .sgInteractive(shape = SgShape.full, pressedScale = 0.94f, onClick = onBack),
        contentAlignment = Alignment.Center
    ) {
        SgIcon(SgIcons.ArrowBack, "返回", tint = colors.onSurface, size = 20.dp)
    }
}

/** 分组：灰色小节标题 + 白色大圆角卡片，内部行靠发丝线分隔。 */
@Composable
fun SettingsGroup(title: String, content: @Composable () -> Unit) {
    val colors = LocalSgColors.current
    Column {
        if (title.isNotBlank()) {
            SgText(
                text = title,
                role = SgTextRole.Label,
                color = colors.onSurfaceSecondary,
                modifier = Modifier.padding(start = SettingsCardInset, bottom = 8.dp)
            )
        }
        Column(
            Modifier
                .fillMaxWidth()
                .clip(SettingsCardShape)
                .background(settingsCardColor())
        ) {
            content()
        }
    }
}

/** HyperOS 图标瓦片：40dp 圆角方块 + 浅底 + 20dp 线性图标。 */
@Composable
private fun SettingsIconTile(icon: ImageVector, tint: Color? = null) {
    val colors = LocalSgColors.current
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(SuperellipseShape(11.dp))
            .background(colors.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        SgIcon(icon, null, tint = tint ?: colors.onSurface, size = 18.dp)
    }
}

/** 链接行：标题（默认加粗单行）+ 可选右箭头，可点击进入子页。 */
@Composable
fun SettingsLinkRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color? = null,
    onClick: () -> Unit
) {
    val colors = LocalSgColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = RowMinHeight)
            .sgInteractive(shape = SgShape.small, semanticRole = null, onClick = onClick)
            .padding(horizontal = SettingsCardInset, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            SettingsIconTile(icon = icon, tint = iconTint)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            SgText(
                text = title,
                role = SgTextRole.BodyLarge,
                color = colors.onSurface,
                fontWeight = FontWeight.SemiBold
            )
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                SgText(subtitle, role = SgTextRole.Label, color = colors.onSurfaceSecondary)
            }
        }
        SgIcon(SgIcons.ChevronRight, null, tint = colors.onSurfaceTertiary, size = 18.dp)
    }
}

/** 开关行：可选图标瓦片 + 标题 + 可选副标题 + 右侧开关。 */
@Composable
fun SettingsSwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    iconTint: Color? = null
) {
    val colors = LocalSgColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = RowMinHeight)
            .padding(horizontal = SettingsCardInset, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            SettingsIconTile(icon = icon, tint = iconTint)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            SgText(
                title,
                role = SgTextRole.BodyLarge,
                color = if (enabled) colors.onSurface else colors.onSurfaceTertiary,
                fontWeight = FontWeight.SemiBold
            )
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                SgText(subtitle, role = SgTextRole.Label, color = colors.onSurfaceSecondary)
            }
        }
        Spacer(Modifier.width(12.dp))
        SgSwitch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

/** 卡片下的灰色说明文字（对齐参考图：说明放在卡外，不放卡内副标题）。 */
@Composable
fun SettingsHint(text: String) {
    val colors = LocalSgColors.current
    SgText(
        text = text,
        role = SgTextRole.Label,
        color = colors.onSurfaceTertiary,
        modifier = Modifier.padding(start = SettingsCardInset, top = 8.dp, end = SettingsCardInset)
    )
}

/** 单选行：标题（可带副标题）+ 右侧勾选标记，用于「跟随系统 / 浅色 / 深色」这类三选一。 */
@Composable
fun SettingsCheckRow(
    title: String,
    checked: Boolean,
    onClick: () -> Unit,
    subtitle: String? = null,
    enabled: Boolean = true
) {
    val colors = LocalSgColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = RowMinHeight)
            .sgInteractive(shape = SgShape.small, semanticRole = null, onClick = onClick)
            .padding(horizontal = SettingsCardInset, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            SgText(
                title,
                role = SgTextRole.BodyLarge,
                color = if (enabled) colors.onSurface else colors.onSurfaceTertiary,
                fontWeight = FontWeight.SemiBold
            )
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                SgText(subtitle, role = SgTextRole.Label, color = colors.onSurfaceSecondary)
            }
        }
        if (checked) {
            SgIcon(SgIcons.Check, null, tint = colors.action, size = 18.dp)
        }
    }
}

/** 动作行：居中强调文字按钮（danger = 红色，如「恢复默认」）。 */
@Composable
fun SettingsActionRow(text: String, danger: Boolean = false, onClick: () -> Unit) {
    val colors = LocalSgColors.current
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = RowMinHeight)
            .sgInteractive(shape = SgShape.small, semanticRole = null, onClick = onClick)
            .padding(vertical = SgSpacing.lg),
        contentAlignment = Alignment.Center
    ) {
        SgText(
            text = text,
            role = SgTextRole.BodyLarge,
            color = if (danger) colors.danger else colors.onSurface,
            textAlign = TextAlign.Center
        )
    }
}

/** 卡片内分隔线：左侧与行文字对齐，右侧通到卡片边缘（对齐参考图）；可在设置里关掉。 */
@Composable
fun SettingsDivider() {
    val colors = LocalSgColors.current
    val context = LocalContext.current
    var visible by remember { mutableStateOf(SettingsPrefs.dividerVisible(context)) }
    DisposableEffect(context) {
        val prefs = context.applicationContext
            .getSharedPreferences("agentdai_settings", Context.MODE_PRIVATE)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == SettingsPrefs.KEY_DIVIDER) visible = SettingsPrefs.dividerVisible(context)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    if (!visible) return
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = SettingsCardInset)
            .height(1.dp)
            .background(colors.hairline)
    )
}

/** 信息卡片：浅底圆角卡片内说明文字（用于授权状态提示、版本说明等）。 */
@Composable
fun SettingsInfoCard(text: String, tint: Color? = null) {
    val colors = LocalSgColors.current
    Box(
        Modifier
            .fillMaxWidth()
            .clip(SettingsCardShape)
            .background(colors.surfaceVariant.copy(alpha = 0.7f))
            .padding(horizontal = SettingsCardInset, vertical = 14.dp)
    ) {
        SgText(
            text = text,
            role = SgTextRole.Body,
            color = tint ?: colors.onSurfaceSecondary
        )
    }
}

/** 卡片内带副标题的标题（用于分区说明）。 */
@Composable
fun SettingsCardTitle(title: String, subtitle: String? = null) {
    val colors = LocalSgColors.current
    Column(Modifier.padding(horizontal = SettingsCardInset, vertical = 12.dp)) {
        SgText(
            title,
            role = SgTextRole.BodyLarge,
            color = colors.onSurface,
            fontWeight = FontWeight.SemiBold
        )
        if (subtitle != null) {
            Spacer(Modifier.height(2.dp))
            SgText(subtitle, role = SgTextRole.Label, color = colors.onSurfaceSecondary)
        }
    }
}
