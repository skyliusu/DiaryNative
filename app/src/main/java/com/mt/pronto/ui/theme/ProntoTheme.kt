package com.mt.pronto.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.LocalSgDark
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.SgTheme
import com.mt.pronto.ui.ShiGuangPalette

/**
 * 重构后的统一主题入口。
 *
 * 仍然原样委托给现有的 [SgTheme]，完整保留自研调色板、玻璃令牌、Miuix 外壳
 * 与所有 CompositionLocal（LocalSgColors / LocalSgDark / LocalSgGlassEnabled /
 * LocalSgFrosted / LocalSgTapOrigin / LocalGlassTokens），因此既有视觉与行为零变化。
 *
 * 在 SgTheme 之上再套一层 Material3 的 [MaterialTheme] 壳：把 [ShiGuangPalette]
 * 映射进 ColorScheme（[colorSchemeFromPalette]）、把 SgTextRole 映射进 Typography
 * （[sgTypography]），让后续逐页迁移时 M3 组件能直接吃到同一套令牌；
 * 调色板里 Material3 没有的字段（4 组渐变 / hairline / brand 等）继续走 LocalSgColors。
 */
@Composable
fun ProntoTheme(content: @Composable () -> Unit) {
    SgTheme {
        // SgTheme 的 CompositionLocalProvider 在此 lambda 之前生效，
        // 因此这里能读到当前（含莫奈 / 主题色覆盖后的）调色板与深浅色。
        val colors = LocalSgColors.current
        val dark = LocalSgDark.current
        val colorScheme = remember(colors, dark) { colorSchemeFromPalette(colors, dark) }
        val typography = remember { sgTypography() }
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            content = content
        )
    }
}

/**
 * 把 [ShiGuangPalette] 映射到 Material3 [ColorScheme]。
 *
 * 映射关系与 Miuix 侧（SgTheme 里的 miuixColors）保持同一取色逻辑；
 * ColorScheme 里没有对应来源的字段（tertiary、container 系、inverse 系、
 * surfaceContainer 系等）保留 Material3 深/浅色基线默认值。
 * 调色板中 ColorScheme 放不下的 4 组渐变、hairline、brand、shadow 等
 * 继续由 LocalSgColors 提供，不在此处丢弃。
 */
fun colorSchemeFromPalette(colors: ShiGuangPalette, dark: Boolean): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = colors.accent,
        onPrimary = colors.onAccent,
        primaryContainer = colors.accentSoft,
        onPrimaryContainer = colors.accentText,
        secondary = colors.surfaceVariant,
        onSecondary = colors.onSurface,
        background = colors.bg,
        onBackground = colors.onSurface,
        surface = colors.surface,
        onSurface = colors.onSurface,
        surfaceVariant = colors.surfaceVariant,
        onSurfaceVariant = colors.onSurfaceSecondary,
        error = colors.danger,
        onError = colors.onAccent,
        outline = colors.hairline,
        outlineVariant = colors.hairline,
    )
}

/**
 * 把 SgTextRole 字阶映射到 Material3 [Typography]。
 *
 * SgTextRole 没有 Caption 角色，最接近的 [SgTextRole.BodySmall] 映射到 labelSmall。
 * 未列出的 M3 槽位（headlineSmall、titleMedium、bodySmall 等）保留默认值。
 */
fun sgTypography(): Typography {
    fun style(role: SgTextRole): TextStyle = TextStyle(
        fontSize = role.fontSize,
        lineHeight = role.lineHeight,
        fontWeight = role.fontWeight,
    )
    return Typography(
        displayLarge = style(SgTextRole.Hero),
        headlineLarge = style(SgTextRole.TitleXLarge),
        headlineMedium = style(SgTextRole.TitleLarge),
        titleLarge = style(SgTextRole.TitleMedium),
        bodyLarge = style(SgTextRole.BodyLarge),
        bodyMedium = style(SgTextRole.Body),
        labelMedium = style(SgTextRole.Label),
        labelSmall = style(SgTextRole.BodySmall),
    )
}
