package com.mt.pronto.ui.memory

import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.paint
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import com.mt.pronto.AgentPrefs
import com.mt.pronto.AppearancePrefs
import com.mt.pronto.SettingsPrefs
import com.mt.pronto.core.motion.MotionPrefs
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.SgIcon
import com.mt.pronto.ui.SgIcons
import com.mt.pronto.ui.SgShape
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.SuperellipseShape
import com.mt.pronto.ui.sgInteractive
import com.mt.pronto.ui.sgSurface

/** 背景缩略图的统一圆角。 */
private val SwatchShape = SuperellipseShape(18.dp)

/** 页签磁贴的圆角。 */
private val TabTileShape = SuperellipseShape(18.dp)

/** 个性化：外观（三态主题 / 材质）+ 记忆背景 + 记忆布局 + 底栏与图标。 */
@Composable
fun PersonalizationScreen(
    onBack: () -> Unit,
    onOpenAppIcon: () -> Unit = {},
    onOpenThemeColor: () -> Unit = {}
) {
    val context = LocalContext.current

    var tabs by remember { mutableStateOf(parseTabs(AgentPrefs.bottomBarTabs(context))) }
    var waterfall by remember { mutableStateOf(AgentPrefs.waterfallLayout(context)) }
    var themeMode by remember { mutableStateOf(AppearancePrefs.themeMode(context)) }
    var material by remember { mutableStateOf(AppearancePrefs.material(context)) }
    var bgBlur by remember { mutableStateOf(AppearancePrefs.backgroundBlur(context)) }
    var divider by remember { mutableStateOf(SettingsPrefs.dividerVisible(context)) }
    var background by remember { mutableStateOf(MemoryBackgrounds.current(context)) }
    var themeColor by remember { mutableStateOf(SettingsPrefs.themeColor(context)) }
    // 动效开关统一走 MotionPrefs 的 StateFlow，设置页只做展示与写入
    val motion by MotionPrefs.state.collectAsState()
    val themeColorName = SettingsPrefs.themeColorNames
        .firstOrNull { it.first == themeColor }?.second ?: "默认"

    SettingsScaffold("显示与主题", onBack) {
        SettingsGroup("外观") {
            AppearancePrefs.themeModeNames.forEachIndexed { index, (value, label) ->
                if (index > 0) SettingsDivider()
                SettingsCheckRow(
                    title = label,
                    checked = themeMode == value,
                    onClick = {
                        themeMode = value
                        AppearancePrefs.setThemeMode(context, value)
                    }
                )
            }
        }

        Spacer(Modifier.height(24.dp))
        SettingsGroup("") {
            SettingsLinkRow("主题颜色", subtitle = themeColorName) { onOpenThemeColor() }
        }

        Spacer(Modifier.height(24.dp))
        SettingsGroup("") {
            SettingsSwitchRow(
                title = "顶栏模糊效果",
                subtitle = "内容滚动时渐进糊入顶栏",
                checked = motion.topBarBlur,
                // 直接写 MotionPrefs：它落 MMKV + 推送 StateFlow，并桥接旧 header_blur 键，
                // 让记忆首页与设置页的渐进模糊顶栏即时跟着开关走。
                onCheckedChange = { MotionPrefs.setTopBarBlur(context, it) }
            )
            SettingsDivider()
            SettingsSwitchRow(
                title = "背景模糊效果",
                checked = bgBlur,
                onCheckedChange = {
                    bgBlur = it
                    AppearancePrefs.setBackgroundBlur(context, it)
                }
            )
        }

        Spacer(Modifier.height(24.dp))
        SettingsGroup("动效") {
            // 只保留「预测性返回手势动画」；其余转场/动效开关由代码内部固定，
            // 不再暴露给用户。
            SettingsSwitchRow(
                title = "预测性返回手势动画",
                subtitle = "Android 14+ 支持跟手缩放返回",
                checked = motion.predictiveBack,
                onCheckedChange = { MotionPrefs.setPredictiveBack(context, it) }
            )
        }

        Spacer(Modifier.height(24.dp))
        SettingsGroup("") {
            SettingsSwitchRow(
                title = "显示分割线",
                checked = divider,
                onCheckedChange = {
                    divider = it
                    SettingsPrefs.setDividerVisible(context, it)
                }
            )
        }

        Spacer(Modifier.height(24.dp))
        SettingsGroup("") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                SgText(
                    "材质选择",
                    role = SgTextRole.BodyLarge,
                    color = LocalSgColors.current.onSurface,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                MaterialSegmented(
                    selected = material,
                    onSelect = {
                        material = it
                        AppearancePrefs.setMaterial(context, it)
                    }
                )
            }
        }

        Spacer(Modifier.height(24.dp))
        SettingsGroup("记忆背景") {
            Box(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                MemoryBackgroundPicker(
                    selected = background,
                    onSolid = { id ->
                        background = id
                        MemoryBackgrounds.setCurrent(context, id)
                    },
                    onScene = { id ->
                        background = id
                        MemoryBackgrounds.setCurrent(context, id)
                    },
                    onImage = { uri ->
                        // 相册图复制到私有目录，避免重启后 ContentUri 失效
                        val dest = java.io.File(
                            java.io.File(context.filesDir, "backgrounds"),
                            "user_${System.currentTimeMillis()}.jpg"
                        )
                        dest.parentFile?.mkdirs()
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            dest.outputStream().use { output -> input.copyTo(output) }
                        }
                        val id = "file:${dest.absolutePath}"
                        background = id
                        MemoryBackgrounds.setCurrent(context, id)
                    },
                    onDefault = {
                        background = MemoryBackgrounds.DEFAULT_ID
                        MemoryBackgrounds.setCurrent(context, MemoryBackgrounds.DEFAULT_ID)
                    }
                )
            }
        }

        Spacer(Modifier.height(24.dp))
        SettingsGroup("记忆布局") {
            SettingsSwitchRow(
                title = "瀑布流",
                subtitle = "两列错落展示；关闭则单列列表",
                checked = waterfall,
                onCheckedChange = { on ->
                    waterfall = on
                    AgentPrefs.setWaterfallLayout(context, on)
                }
            )
        }

        Spacer(Modifier.height(24.dp))
        SettingsGroup("底栏与图标") {
            BottomBarSettings(
                tabs = tabs,
                onTabsChange = { next ->
                    tabs = next
                    AgentPrefs.setBottomBarTabs(
                        context,
                        next.joinToString(",") { it.name }
                    )
                }
            )
            SettingsDivider()
            AppIconRow(onOpenAppIcon)
        }
    }
}

/* ================================================================== */
/* 材质选择                                                            */
/* ================================================================== */

/** 材质三段选择：玻璃 / 磨砂 / 纯色。 */
@Composable
private fun MaterialSegmented(selected: String, onSelect: (String) -> Unit) {
    val colors = LocalSgColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SuperellipseShape(16.dp))
            .sgSurface(shape = SuperellipseShape(16.dp), pressed = true)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        AppearancePrefs.materialNames.forEach { (value, label) ->
            val isSel = selected == value
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(SuperellipseShape(13.dp))
                    .then(
                        if (isSel) {
                            Modifier.background(colors.surfaceVariant)
                        } else {
                            Modifier
                        }
                    )
                    .sgInteractive(
                        shape = SuperellipseShape(13.dp),
                        semanticRole = Role.RadioButton,
                        pressedScale = 0.96f,
                        onClick = { onSelect(value) }
                    )
                    .padding(vertical = 11.dp),
                contentAlignment = Alignment.Center
            ) {
                SgText(
                    label,
                    role = SgTextRole.Body,
                    color = if (isSel) colors.onSurface else colors.onSurfaceSecondary,
                    fontWeight = if (isSel) FontWeight.SemiBold else null
                )
            }
        }
    }
}

/* ================================================================== */
/* 底栏与图标                                                          */
/* ================================================================== */

/**
 * 底栏设置：实时预览 + 三个页签磁贴多选。
 * 底栏与图标合并为一组：先看到成品，再决定显示哪些页签。
 */
@Composable
private fun BottomBarSettings(
    tabs: List<MemoryPage>,
    onTabsChange: (List<MemoryPage>) -> Unit
) {
    val colors = LocalSgColors.current

    Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
        SgText("预览", role = SgTextRole.Label, color = colors.onSurfaceTertiary)
        Spacer(Modifier.height(8.dp))
        BottomBarPreview(tabs)
        Spacer(Modifier.height(16.dp))

        SgText("显示页签", role = SgTextRole.Label, color = colors.onSurfaceTertiary)
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MemoryPage.entries.forEach { page ->
                val selected = page in tabs
                val canToggle = !selected || tabs.size > 1
                TabTile(
                    page = page,
                    selected = selected,
                    enabled = canToggle,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        // 至少保留一个页签，避免底栏空掉
                        if (!canToggle) return@TabTile
                        val next = if (selected) tabs - page else tabs + page
                        onTabsChange(MemoryPage.entries.filter { it in next })
                    }
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        SgText(
            "点击底栏切页；至少保留 1 个页签",
            role = SgTextRole.Label,
            color = colors.onSurfaceTertiary
        )
    }
}

/** 底栏实时预览：缩放版胶囊，只展示当前选中的页签。 */
@Composable
private fun BottomBarPreview(tabs: List<MemoryPage>) {
    val colors = LocalSgColors.current
    Box(
        Modifier
            .fillMaxWidth()
            .clip(SuperellipseShape(20.dp))
            .sgSurface(shape = SuperellipseShape(20.dp), pressed = true)
            .padding(vertical = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .sgSurface(shape = SgShape.pill, elevation = 3.dp)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            SgIcon(SgIcons.AutoAwesome, null, tint = colors.onSurface, size = 18.dp)
            VerticalHairline(20.dp)
            tabs.forEach { page ->
                Column(
                    modifier = Modifier
                        .clip(SgShape.pill)
                        .background(
                            if (page == tabs.first()) colors.surfaceVariant else Color.Transparent
                        )
                        .padding(horizontal = 7.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    SgIcon(
                        page.icon,
                        null,
                        tint = if (page == tabs.first()) colors.onSurface else colors.onSurfaceSecondary,
                        size = 16.dp
                    )
                    SgText(
                        page.label.removeSuffix("事项"),
                        role = SgTextRole.Label,
                        color = if (page == tabs.first()) colors.onSurface else colors.onSurfaceSecondary,
                        modifier = Modifier.padding(top = 1.dp)
                    )
                }
            }
            VerticalHairline(20.dp)
            SgIcon(SgIcons.Add, null, tint = colors.onSurface, size = 18.dp)
        }
    }
}

/** 页签磁贴：图标 + 名称 + 选中角标。 */
@Composable
private fun TabTile(
    page: MemoryPage,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = LocalSgColors.current
    Box(
        modifier = modifier
            .heightIn(min = 86.dp)
            .clip(TabTileShape)
            .sgSurface(shape = TabTileShape, pressed = selected)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) colors.onSurface.copy(alpha = 0.35f) else Color.Transparent,
                shape = TabTileShape
            )
            .sgInteractive(
                enabled = enabled,
                shape = TabTileShape,
                semanticRole = Role.Tab,
                pressedScale = 0.96f,
                onClick = onClick
            )
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            SgIcon(
                page.icon,
                page.label,
                tint = if (selected) colors.onSurface else colors.onSurfaceTertiary,
                size = 22.dp
            )
            Spacer(Modifier.height(6.dp))
            SgText(
                page.label,
                role = SgTextRole.Label,
                color = if (selected) colors.onSurface else colors.onSurfaceSecondary
            )
        }
        // 右上角选中角标
        if (selected) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(15.dp)
                    .clip(SgShape.full)
                    .background(colors.onSurface),
                contentAlignment = Alignment.Center
            ) {
                SgIcon(SgIcons.Check, null, tint = colors.surface, size = 10.dp)
            }
        }
    }
}

/** 应用图标：自适应图标已内置单色图层，桌面主题图标可直接取用。 */
@Composable
private fun AppIconRow(onOpenAppIcon: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val colors = LocalSgColors.current
    val current = com.mt.pronto.SettingsPrefs.appIcon(context)
    val label = com.mt.pronto.SettingsPrefs.appIconNames.firstOrNull { it.first == current }?.second ?: "默认图标"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .sgInteractive(
                shape = SuperellipseShape(12.dp),
                semanticRole = null,
                onClick = onOpenAppIcon
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            SgText("应用图标", role = SgTextRole.BodyLarge, color = colors.onSurface)
            Spacer(Modifier.height(2.dp))
            SgText("当前使用：$label", role = SgTextRole.Label, color = colors.onSurfaceSecondary)
        }
        Spacer(Modifier.width(12.dp))
        SgIcon(SgIcons.ChevronRight, null, tint = colors.onSurfaceTertiary, size = 16.dp)
    }
}

@Composable
private fun VerticalHairline(height: Dp) {
    val colors = LocalSgColors.current
    Box(
        Modifier
            .padding(horizontal = 6.dp)
            .width(1.dp)
            .height(height)
            .background(colors.hairline)
    )
}

/** 解析底栏页签配置，非法值回退为全部。 */
private fun parseTabs(raw: String): List<MemoryPage> {
    val names = raw.split(',').map { it.trim() }.filter { it.isNotBlank() }.toSet()
    val parsed = MemoryPage.entries.filter { it.name in names }
    return if (parsed.isEmpty()) MemoryPage.entries.toList() else parsed
}

/* ================================================================== */
/* 记忆背景                                                            */
/* ================================================================== */

/**
 * 记忆背景选择器：默认渐变 / 6 纯色 / 4 风景 / 相册图。
 * 全部用同一套 18dp 超椭圆缩略块，选中态为强调色描边 + 角标。
 */
@Composable
private fun MemoryBackgroundPicker(
    selected: String,
    onSolid: (String) -> Unit,
    onScene: (String) -> Unit,
    onImage: (Uri) -> Unit,
    onDefault: () -> Unit
) {
    val colors = LocalSgColors.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val pickImage = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri -> if (uri != null) onImage(uri) }
    var sceneThumbs by remember {
        mutableStateOf(mapOf<String, android.graphics.Bitmap>())
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        sceneThumbs = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val map = mutableMapOf<String, android.graphics.Bitmap>()
            MemoryBackgrounds.scenes.forEach { scene ->
                // 走 loadSceneBitmap：实拍素材从 assets 解码，绘制兜底也能出图
                MemoryBackgrounds.loadSceneThumbnail(
                    context = context,
                    id = scene.id,
                    width = 232,
                    height = 256
                )?.let { map[scene.id] = it }
            }
            map
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 默认（流动渐变）：整行卡片
        val defaultSelected = selected == MemoryBackgrounds.DEFAULT_ID
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    1.dp,
                    if (defaultSelected) colors.onSurface.copy(alpha = 0.3f) else Color.Transparent,
                    SuperellipseShape(16.dp)
                )
                .sgInteractive(
                    shape = SuperellipseShape(16.dp),
                    semanticRole = Role.Button,
                    onClick = onDefault
                )
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(SuperellipseShape(11.dp))
                    .background(Brush.linearGradient(colors.bgGradient))
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                SgText("流动渐变", role = SgTextRole.BodyLarge, color = colors.onSurface)
                SgText(
                    "默认；页面底色缓慢流动",
                    role = SgTextRole.Label,
                    color = colors.onSurfaceSecondary
                )
            }
            SelectedMark(visible = defaultSelected)
        }

        // 大块柔和纹理（云海 / 海面 / 沙丘 / 晨曦）：主推背景，卡片化展示
        SgText("柔和纹理", role = SgTextRole.Label, color = colors.onSurfaceSecondary)
        SceneCards(
            scenes = MemoryBackgrounds.scenes,
            thumbs = sceneThumbs,
            selected = selected,
            onClick = onScene
        )

        // 相册自定义
        val imageSelected = selected.startsWith("file:")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    1.dp,
                    if (imageSelected) colors.onSurface.copy(alpha = 0.3f) else Color.Transparent,
                    SuperellipseShape(16.dp)
                )
                .sgInteractive(
                    shape = SuperellipseShape(16.dp),
                    semanticRole = Role.Button,
                    onClick = { pickImage.launch("image/*") }
                )
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(SuperellipseShape(11.dp))
                    .background(colors.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                SgIcon(SgIcons.Image, null, tint = colors.onSurfaceSecondary, size = 18.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                SgText("从相册选择", role = SgTextRole.BodyLarge, color = colors.onSurface)
                SgText(
                    if (imageSelected) "当前使用自定义图片" else "任意一张图作记忆页背景",
                    role = SgTextRole.Label,
                    color = colors.onSurfaceSecondary
                )
            }
            SelectedMark(visible = imageSelected)
            if (!imageSelected) {
                SgIcon(SgIcons.ChevronRight, null, tint = colors.onSurfaceTertiary, size = 18.dp)
            }
        }
    }
}

/** 大块柔和纹理卡片：横向 3 列，图片铺满 + 底部压暗写字，选中态发丝描边 + 角标。 */
@Composable
private fun SceneCards(
    scenes: List<MemoryBackgrounds.Scene>,
    thumbs: Map<String, android.graphics.Bitmap>,
    selected: String,
    onClick: (String) -> Unit
) {
    val colors = LocalSgColors.current
    val cardShape = SuperellipseShape(18.dp)
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        items(scenes, key = { it.id }) { scene ->
            val isSelected = selected == scene.id
            Box(
                modifier = Modifier
                    .size(width = 116.dp, height = 128.dp)
                    .clip(cardShape)
                    .then(
                        thumbs[scene.id]?.let { bmp ->
                            Modifier.paint(
                                androidx.compose.ui.graphics.painter.BitmapPainter(bmp.asImageBitmap()),
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop
                            )
                        } ?: Modifier.background(colors.surfaceVariant)
                    )
                    // 底部压暗保证名称可读
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.55f to Color(0x66000000),
                            1f to Color(0xBB000000)
                        )
                    )
                    .border(
                        width = if (isSelected) 2.dp else 1.dp,
                        color = if (isSelected) Color.White else Color.White.copy(alpha = 0.25f),
                        shape = cardShape
                    )
                    .sgInteractive(
                        shape = cardShape,
                        semanticRole = Role.Button,
                        pressedScale = 0.96f,
                        onClick = { onClick(scene.id) }
                    )
            ) {
                SgText(
                    scene.name,
                    role = SgTextRole.Body,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                )
                if (isSelected) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(18.dp)
                            .clip(SgShape.full)
                            .background(Color.White),
                        contentAlignment = Alignment.Center
                    ) {
                        SgIcon(SgIcons.Check, null, tint = colors.onSurface, size = 11.dp)
                    }
                }
            }
        }
    }
}

/** 行尾选中标记：强调色对勾，未选中时不占位。 */
@Composable
private fun SelectedMark(visible: Boolean) {
    val colors = LocalSgColors.current
    if (visible) {
        Box(
            Modifier
                .size(20.dp)
                .clip(SgShape.full)
                .background(colors.onSurface),
            contentAlignment = Alignment.Center
        ) {
            SgIcon(SgIcons.Check, null, tint = colors.surface, size = 12.dp)
        }
    }
}
