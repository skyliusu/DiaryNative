package com.mt.pronto.ui

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.mt.pronto.AppearancePrefs
import com.mt.pronto.SettingsPrefs
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/* ------------------------------------------------------------------ */
/* 主题入口                                                            */
/* ------------------------------------------------------------------ */

/** 当前调色板（由 SgTheme 提供）。 */
val LocalSgColors = staticCompositionLocalOf { shiGuangPalette(false) }

/** 当前是否深色模式（由 SgTheme 提供）。 */
val LocalSgDark = staticCompositionLocalOf { false }

/** 液态玻璃总开关（由 SgTheme 提供）。材质选「纯色」时也为 false。 */
val LocalSgGlassEnabled = staticCompositionLocalOf { true }

/** 磨砂材质：玻璃开启但**关闭边缘折射**（只保留模糊 + 覆膜）。 */
val LocalSgFrosted = staticCompositionLocalOf { false }

/**
 * MIUIx 主题：小米澎湃 OS（HyperOS）视觉语言——
 * 浅灰底 + 纯白卡片 + 单一「小米橙」强调色，超椭圆圆角、扁平无渐变、柔和投影。
 * 深色模式：设置内开启则强制深色，否则跟随系统，即时生效。
 */
@Composable
fun SgTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val prefs = remember {
        context.applicationContext
            .getSharedPreferences("agentdai_settings", Context.MODE_PRIVATE)
    }
    var themeMode by remember { mutableStateOf(AppearancePrefs.themeMode(context)) }
    var glassEnabled by remember { mutableStateOf(AppearancePrefs.glassEnabled(context)) }
    var material by remember { mutableStateOf(AppearancePrefs.material(context)) }
    var monetEnabled by remember { mutableStateOf(AppearancePrefs.monetEnabled(context)) }
    var themeColor by remember { mutableStateOf(SettingsPrefs.themeColor(context)) }

    DisposableEffect(prefs) {
        val listener =
            SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                when (key) {
                    AppearancePrefs.KEY_THEME_MODE,
                    AppearancePrefs.KEY_DARK -> themeMode = AppearancePrefs.themeMode(context)
                    AppearancePrefs.KEY_GLASS -> glassEnabled = AppearancePrefs.glassEnabled(context)
                    AppearancePrefs.KEY_MATERIAL -> material = AppearancePrefs.material(context)
                    AppearancePrefs.KEY_MONET -> monetEnabled = AppearancePrefs.monetEnabled(context)
                    SettingsPrefs.KEY_THEME_COLOR -> themeColor = SettingsPrefs.themeColor(context)
                }
            }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    // 三态主题：跟随系统 / 浅色 / 深色
    val systemDark = isSystemInDarkTheme()
    val dark = when (themeMode) {
        AppearancePrefs.THEME_DARK -> true
        AppearancePrefs.THEME_LIGHT -> false
        else -> systemDark
    }
    // 材质：玻璃 = 模糊 + 折射；磨砂 = 只模糊不折射；纯色 = 实色面
    val glassy = glassEnabled && material != AppearancePrefs.MATERIAL_SOLID
    val frosted = material == AppearancePrefs.MATERIAL_FROST
    val monet = monetEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val colors = remember(dark, monet, themeColor, context) {
        val base = if (monet) monetPalette(context, dark) else shiGuangPalette(dark)
        // 莫奈取色优先：开启时不再套主题色，避免系统取色被覆盖
        if (monet) base else shiGuangPaletteWithThemeColor(base, themeColor, dark)
    }
    // 点击原点：根容器记录、弹层读取，保证「从点击处展开」在同一窗口内可用
    val tapOrigin = remember { SgTapOriginState() }

    // 用拾光调色板喂给 Miuix：让库组件（按钮 / 卡片 / 开关 / 导航栏）跟随深浅色与莫奈取色。
    val miuixColors = remember(colors, dark) {
        val base = if (dark) darkColorScheme() else lightColorScheme()
        base.copy(
            primary = colors.accent,
            onPrimary = colors.onAccent,
            background = colors.bg,
            onBackground = colors.onSurface,
            surface = colors.surface,
            onSurface = colors.onSurface,
            surfaceVariant = colors.surfaceVariant,
            onSurfaceSecondary = colors.onSurfaceSecondary,
            outline = colors.hairline,
            dividerLine = colors.hairline,
            error = colors.danger,
        )
    }

    CompositionLocalProvider(
        LocalSgColors provides colors,
        LocalSgDark provides dark,
        LocalSgGlassEnabled provides glassy,
        LocalSgFrosted provides frosted,
        LocalSgTapOrigin provides tapOrigin,
        LocalGlassTokens provides if (dark) DarkGlassTokens else LightGlassTokens
    ) {
        val view = LocalView.current
        if (!view.isInEditMode) {
            // 无顶栏：页面顶部为纸底 / 暖底，状态栏与导航栏图标均随主题深浅。
            SideEffect {
                val window = (view.context as? Activity)?.window ?: return@SideEffect
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !dark
                controller.isAppearanceLightNavigationBars = !dark
            }
        }
        MiuixTheme(colors = miuixColors) {
            content()
        }
    }
}

/* ------------------------------------------------------------------ */
/* 设计令牌 · 色彩                                                     */
/* ------------------------------------------------------------------ */

/**
 * MIUIx 调色板：浅灰底 + 纯白卡片 + 单一「小米橙」强调色（澎湃 OS）。
 * 全应用唯一取色来源；浅色 / 深色双版。
 */
data class ShiGuangPalette(
    /** 页面底色（MIUI 标准浅灰窗熹） */
    val bg: Color,
    /** 卡片 / 导航等实体表面 */
    val surface: Color,
    /** 输入框等弱表面 */
    val surfaceVariant: Color,
    /** 主文字（墨） */
    val onSurface: Color,
    /** 次级文字 */
    val onSurfaceSecondary: Color,
    /** 三级文字（时间戳等弱信息） */
    val onSurfaceTertiary: Color,
    /** 强调色：按钮 / 发送键 / 选中态填充 */
    val accent: Color,
    /** 强调色上的内容色 */
    val onAccent: Color,
    /** 强调色文字（链接 / 值 / 标签） */
    val accentText: Color,
    /** 强调色浅底（选中胶囊 / 图标容器） */
    val accentSoft: Color,
    /** 品牌渐变（记忆助手 logo / 顶栏）：橙 → 深橙 */
    val brandFrom: Color,
    val brandTo: Color,
    /** 危险操作 */
    val danger: Color,
    val dangerDeep: Color,
    val dangerSoft: Color,
    /** 发丝线（卡片描边 / 分隔线） */
    val hairline: Color,
    /** 投影（仅浅色主题使用，深色用发丝线表达层次） */
    val shadow: Color,
    /** 页面背景渐变（低对比，保证墨色文字 ≥ 15:1） */
    val bgGradient: List<Color>,
    /** 卡片渐变（极浅，读性优先） */
    val cardGradient: List<Color>,
    /** 主按钮 / 发送键渐变（与 onAccent 文字 ≥ 4.5:1） */
    val accentGradient: List<Color>,
    /** 用户气泡渐变（与 onAccent 文字 ≥ 4.5:1） */
    val bubbleGradient: List<Color>,
    /** 语义动作色：主按钮 / 选中态填充。莫奈关=onSurface（保持黑白），莫奈开=accent（壁纸色） */
    val action: Color = onSurface,
    /** 动作色上的内容色。莫奈关=surface，莫奈开=onAccent */
    val onAction: Color = surface,
    /**
     * 卡片实色底（去玻璃后）：浅色纯白、深色近黑。
     *
     * 为什么不复用 [surface]：浅色主题里 surface 与 bg 都是 0xFFEEF0F4，
     * 白卡片贴在浅灰页面上会直接「消失」；深色主题里 surface 又太亮，
     * 需要单独一档比 bg 略亮的近黑来表达层次。
     */
    val cardSurface: Color = Color.White,
    /**
     * 记忆详情 / 新建弹层的页面底：浅色纯白，与首页冷灰底刻意区分。
     *
     * 用户明确要求「记忆里的背景变成纯白、不和首页背景一致」：
     * 首页保留冷灰 + 背景图，进入记忆后是一片干净白纸。
     */
    val detailSurface: Color = Color.White
)

fun shiGuangPalette(dark: Boolean): ShiGuangPalette = if (dark) ShiGuangPalette(
    bg = Color(0xFF0E0E10),
    surface = Color(0xFF1B1B1E),
    surfaceVariant = Color(0xFF252528),
    onSurface = Color(0xFFF3F3F5),
    onSurfaceSecondary = Color(0xFF9C9CA3),
    onSurfaceTertiary = Color(0xFF6E6E76),
    accent = Color(0xFFFF8A33),
    onAccent = Color(0xFF1A1005),
    accentText = Color(0xFFFF9E52),
    accentSoft = Color(0xFF3A2517),
    brandFrom = Color(0xFFFFA04D),
    brandTo = Color(0xFFFF6A18),
    danger = Color(0xFFFF6B66),
    dangerDeep = Color(0xFFE5484D),
    dangerSoft = Color(0xFF3A2226),
    hairline = Color(0xFF2C2C31),
    shadow = Color.Transparent,
    // 深色：近黑 → 深灰，明度差拉开；保留一点点暖调呼应品牌橙
    bgGradient = listOf(Color(0xFF111114), Color(0xFF16161A), Color(0xFF0E0E11)),
    cardGradient = listOf(Color(0xFF202024), Color(0xFF191A1D)),
    // 深色：亮橙 → 深橙 + 深底文字
    accentGradient = listOf(Color(0xFFFF8A33), Color(0xFFF26A0F)),
    bubbleGradient = listOf(Color(0xFFFF8A33), Color(0xFFF26A0F)),
    // 深色：卡片比页面底略亮一档；记忆页用比 bg 稍亮的近黑，避免纯白刺眼
    cardSurface = Color(0xFF1B1B1E),
    detailSurface = Color(0xFF131315)
) else ShiGuangPalette(
    // 玻璃态浅灰底：页面用冷灰、玻璃卡用暖米白网格底（LightGlassTokens），
    // 冷暖对比让磨砂玻璃浮层从页面里"浮"出来；层次由 Mesh 光斑 + 渐变描边承担。
    bg = Color(0xFFEEF0F4),
    surface = Color(0xFFEEF0F4),
    surfaceVariant = Color(0xFFE3E6EC),
    onSurface = Color(0xFF2B2D33),
    onSurfaceSecondary = Color(0xFF6A6E78),
    onSurfaceTertiary = Color(0xFF9AA0AB),
    accent = Color(0xFFFF6900),
    onAccent = Color.White,
    // 橙色作为文字时用加深版本，保证浅灰底 ≥ 4.5:1
    accentText = Color(0xFFC24E00),
    accentSoft = Color(0xFFFBE8D8),
    brandFrom = Color(0xFFFF8A1F),
    brandTo = Color(0xFFF54F00),
    danger = Color(0xFFE5342A),
    dangerDeep = Color(0xFFC42A21),
    dangerSoft = Color(0xFFFBE3E1),
    hairline = Color(0xFFD8DCE3),
    shadow = Color(0x331A1A1C),
    // 浅色：浅灰底，低对比背景渐变（新拟态参照底色）
    bgGradient = listOf(Color(0xFFF1F3F6), Color(0xFFEBEDF2), Color(0xFFF1F3F6)),
    cardGradient = listOf(Color(0xFFF3F4F7), Color(0xFFECEEF3)),
    // 浅色：小米橙 → 深橙 + 白字（MIUI 主按钮 / 气泡）
    accentGradient = listOf(Color(0xFFFF7A1A), Color(0xFFF25C00)),
    bubbleGradient = listOf(Color(0xFFFF7A1A), Color(0xFFF25C00)),
    // 浅色：去玻璃后卡片是真白卡片，靠发丝线 + 极浅投影分层
    cardSurface = Color.White,
    detailSurface = Color.White
)

/**
 * 莫奈取色：Android 12+ 的系统动态色。
 *
 * 不引入 Material Components，而是直接读取 `android.R.color.system_*` 资源；
 * 用 system_accent1 系列做强调色，system_neutral1 系列做页面 / 卡片 / 文字。
 * 资源缺失或系统低于 Android 12 时逐项回落到拾光橙。
 */
fun monetPalette(context: Context, dark: Boolean): ShiGuangPalette {
    val fallback = shiGuangPalette(dark)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return fallback

    fun systemColor(name: String): Color? = runCatching {
        val id = context.resources.getIdentifier(name, "color", "android")
        if (id == 0) null else Color(context.getColor(id))
    }.getOrNull()

    fun color(name: String, fallbackColor: Color): Color =
        systemColor(name) ?: fallbackColor

    val bg: Color
    val surface: Color
    val surfaceVariant: Color
    val onSurface: Color
    val onSurfaceSecondary: Color
    val onSurfaceTertiary: Color
    val accent: Color
    val accentText: Color
    val accentSoft: Color
    val hairline: Color
    val brandFrom: Color
    val brandTo: Color

    if (dark) {
        bg = color("system_neutral1_900", fallback.bg)
        surface = color("system_neutral1_800", fallback.surface)
        surfaceVariant = color("system_neutral1_700", fallback.surfaceVariant)
        onSurface = color("system_neutral1_50", fallback.onSurface)
        onSurfaceSecondary = color("system_neutral1_300", fallback.onSurfaceSecondary)
        onSurfaceTertiary = color("system_neutral1_500", fallback.onSurfaceTertiary)
        accent = color("system_accent1_200", fallback.accent)
        accentText = color("system_accent1_200", fallback.accentText)
        accentSoft = color("system_accent1_900", fallback.accentSoft)
        hairline = color("system_neutral1_700", fallback.hairline)
        brandFrom = color("system_accent1_300", fallback.brandFrom)
        brandTo = color("system_accent1_500", fallback.brandTo)
    } else {
        // 莫奈取色：浅灰底（新拟态参照底色），取色作用于强调色与文字
        bg = color("system_neutral1_200", fallback.bg)
        surface = color("system_neutral1_200", fallback.surface)
        surfaceVariant = color("system_neutral1_100", fallback.surfaceVariant)
        onSurface = color("system_neutral1_900", fallback.onSurface)
        onSurfaceSecondary = color("system_neutral1_700", fallback.onSurfaceSecondary)
        onSurfaceTertiary = color("system_neutral1_500", fallback.onSurfaceTertiary)
        accent = color("system_accent1_600", fallback.accent)
        accentText = color("system_accent1_700", fallback.accentText)
        accentSoft = color("system_accent1_50", fallback.accentSoft)
        hairline = color("system_neutral1_200", fallback.hairline)
        brandFrom = color("system_accent1_500", fallback.brandFrom)
        brandTo = color("system_accent1_700", fallback.brandTo)
    }

    val onAccent =
        if (accent.luminance() > 0.5f) Color(0xFF1A1A1C) else Color.White
    val gradient = listOf(brandFrom, brandTo)

    return fallback.copy(
        bg = bg,
        surface = surface,
        surfaceVariant = surfaceVariant,
        onSurface = onSurface,
        onSurfaceSecondary = onSurfaceSecondary,
        onSurfaceTertiary = onSurfaceTertiary,
        accent = accent,
        onAccent = onAccent,
        // 莫奈开启时让壁纸色真正贯穿界面：动作色 = 强调色
        action = accent,
        onAction = onAccent,
        accentText = accentText,
        accentSoft = accentSoft,
        brandFrom = brandFrom,
        brandTo = brandTo,
        hairline = hairline,
        shadow = if (dark) Color.Transparent else Color.Black.copy(alpha = 0.07f),
        bgGradient = if (dark) listOf(bg, surfaceVariant, bg) else listOf(bg, surfaceVariant, bg),
        cardGradient = listOf(surface, surface),
        accentGradient = gradient,
        bubbleGradient = gradient
    )
}

/* ------------------------------------------------------------------ */
/* 主题色（设置 → 显示与主题 → 主题色）                                */
/* ------------------------------------------------------------------ */

/**
 * 主题色覆盖：只替换强调色一组字段，底/面/文字保持不变，保证可读性不塌。
 *
 * 与莫奈取色互斥——莫奈开启时以系统取色为准，这里不再覆盖。
 */
fun shiGuangPaletteWithThemeColor(base: ShiGuangPalette, themeColor: String, dark: Boolean): ShiGuangPalette {
    if (themeColor == SettingsPrefs.THEME_ORANGE) return base

    // 每套主题色给出：强调色、其上内容色、文字用加深版、浅底、渐变三档
    val accent: Color
    val accentText: Color
    val accentSoft: Color
    val brandFrom: Color
    val brandTo: Color
    when (themeColor) {
        SettingsPrefs.THEME_BLUE -> {
            accent = if (dark) Color(0xFF5AA9FF) else Color(0xFF1B6FD6)
            accentText = if (dark) Color(0xFF7CBBFF) else Color(0xFF12539F)
            accentSoft = if (dark) Color(0xFF16283C) else Color(0xFFDDEBFC)
            brandFrom = if (dark) Color(0xFF66B2FF) else Color(0xFF3D8BEA)
            brandTo = if (dark) Color(0xFF2B7BD6) else Color(0xFF1355AB)
        }
        SettingsPrefs.THEME_GREEN -> {
            accent = if (dark) Color(0xFF66C79A) else Color(0xFF1E8A5F)
            accentText = if (dark) Color(0xFF86D6B0) else Color(0xFF146B49)
            accentSoft = if (dark) Color(0xFF172C24) else Color(0xFFDDEFE6)
            brandFrom = if (dark) Color(0xFF74D2A6) else Color(0xFF2E9E70)
            brandTo = if (dark) Color(0xFF3E9E74) else Color(0xFF157A50)
        }
        SettingsPrefs.THEME_PURPLE -> {
            accent = if (dark) Color(0xFFB694F0) else Color(0xFF6E45C4)
            accentText = if (dark) Color(0xFFC7ABF5) else Color(0xFF57329F)
            accentSoft = if (dark) Color(0xFF271F3A) else Color(0xFFEDE4FB)
            brandFrom = if (dark) Color(0xFFC2A4F4) else Color(0xFF7F58D4)
            brandTo = if (dark) Color(0xFF8E6AD8) else Color(0xFF5C36AC)
        }
        SettingsPrefs.THEME_PINK -> {
            accent = if (dark) Color(0xFFF286A8) else Color(0xFFC23D68)
            accentText = if (dark) Color(0xFFF7A3BD) else Color(0xFFA02D53)
            accentSoft = if (dark) Color(0xFF37222A) else Color(0xFFFCE3EA)
            brandFrom = if (dark) Color(0xFFF794B2) else Color(0xFFD14E78)
            brandTo = if (dark) Color(0xFFD0698A) else Color(0xFFAB3159)
        }
        SettingsPrefs.THEME_GRAPHITE -> {
            accent = if (dark) Color(0xFFB9BDC6) else Color(0xFF454A54)
            accentText = if (dark) Color(0xFFCDD1D8) else Color(0xFF33373F)
            accentSoft = if (dark) Color(0xFF26272B) else Color(0xFFE2E5EA)
            brandFrom = if (dark) Color(0xFFC6CAD2) else Color(0xFF5A606B)
            brandTo = if (dark) Color(0xFF9AA0AB) else Color(0xFF3B404A)
        }
        else -> return base
    }

    val onAccent = if (accent.luminance() > 0.5f) Color(0xFF1A1A1C) else Color.White
    val gradient = listOf(brandFrom, brandTo)
    return base.copy(
        accent = accent,
        onAccent = onAccent,
        accentText = accentText,
        accentSoft = accentSoft,
        brandFrom = brandFrom,
        brandTo = brandTo,
        accentGradient = gradient,
        bubbleGradient = gradient
    )
}

/** 品牌渐变（记忆助手 logo / 顶栏）：水平两停，跟随当前调色板。 */
fun brandBarBrush(colors: ShiGuangPalette): Brush {
    return Brush.horizontalGradient(listOf(colors.brandFrom, colors.brandTo))
}

/* ------------------------------------------------------------------ */
/* 响应式                                                              */
/* ------------------------------------------------------------------ */

/** 是否宽屏（平板 / 横屏 / 桌面窗口）。>= 600dp 视为宽屏。 */
@Composable
fun isWideScreen(): Boolean {
    return LocalConfiguration.current.screenWidthDp >= 600
}
