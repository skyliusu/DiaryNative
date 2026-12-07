package com.mt.pronto.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.ImageVector
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.kyant.shapes.RoundedRectangularShape

/**
 * 拾光的真实液态玻璃表面系统（Liquid Glass）——全应用唯一表面引擎。
 *
 * 3.15.0 起彻底重做：放弃「画几团渐变冒充磨砂」的 Mesh 假玻璃，改用
 * [androidx.compose.ui.Modifier] + [drawBackdrop] 真正采样页面背后的内容，
 * 走 AndroidLiquidGlass（backdrop 2.0.1）官方配方：
 *   vibrancy（饱和） + blur（高斯模糊） + lens（边缘折射 + 色散） + 顶部高光。
 *
 * 圆角走 Shapes 1.2.1 的连续曲率（[RoundedRectangle] / [Capsule]），
 * 这是 backdrop 原生 lens() 唯一能解析出圆角半径的自定义形状之一，
 * 于是卡片 / 按钮 / 底栏 / 弹层的折射都能统一走原生 lens，不再需要自绘 AGSL 兜底。
 *
 * 新旧调用点全部保留：[glassConvex] / [glassConcave] / [sgSurface] /
 * [sgSkeuSurface] / [sgSkeuWhite] / [SgSkeuBadge] 签名不变（tokens / elevation /
 * bgColor 等参数仍接受，仅作外观微调），改一处即全应用生效。
 */

/** 玻璃态令牌（默认浅色，深色组件内部自行替换为 [DarkGlassTokens]）。 */
val LocalGlassTokens = staticCompositionLocalOf { LightGlassTokens }

/** 玻璃态单枚光斑——历史兼容保留（真实玻璃不再逐枚绘制，仅用于取色）。 */
data class MeshSpot(
    val xFraction: Float,
    val yFraction: Float,
    val color: Color,
    val radiusFraction: Float
)

/** 玻璃态令牌集合——[tintConvex] / [tintConcave] 现在作为「玻璃表面的半透明覆膜」。 */
data class GlassTokens(
    val meshBase: Color,
    val meshSpots: List<MeshSpot>,
    /** 凸起玻璃的透亮覆膜。 */
    val tintConvex: Color,
    /** 凹陷玻璃的暗透覆膜。 */
    val tintConcave: Color,
    /** 渐变描边：上缘（亮）→ 下缘（暗）。 */
    val borderHi: Color,
    val borderLo: Color,
    /** 顶部内高光。 */
    val innerHighlight: Color
)

/** 浅色玻璃令牌：半透白覆膜 + 顶部内高光。 */
val LightGlassTokens = GlassTokens(
    meshBase = Color(0xFFF6F2EC),
    meshSpots = listOf(
        MeshSpot(0.15f, 0.10f, Color(0xFFFFB27A), 0.55f),
        MeshSpot(0.85f, 0.06f, Color(0xFFFFD7A8), 0.42f),
        MeshSpot(0.50f, 0.92f, Color(0xFFA9C1FF), 0.48f),
        MeshSpot(0.08f, 0.96f, Color(0xFFC4EEDC), 0.42f)
    ),
    tintConvex = Color(0x8AFFFFFF),
    tintConcave = Color(0x2B000000),
    borderHi = Color(0xFFFFFFFF),
    borderLo = Color(0x1A000000),
    innerHighlight = Color(0xE6FFFFFF)
)

/** 深色玻璃令牌：弱白覆膜 + 暗透凹陷。 */
val DarkGlassTokens = GlassTokens(
    meshBase = Color(0xFF14182A),
    meshSpots = listOf(
        MeshSpot(0.20f, 0.10f, Color(0xFFFF8A33), 0.50f),
        MeshSpot(0.80f, 0.14f, Color(0xFF5B8CFF), 0.46f),
        MeshSpot(0.50f, 0.90f, Color(0xFF9B6BFF), 0.50f)
    ),
    tintConvex = Color(0x1AFFFFFF),
    tintConcave = Color(0x33000000),
    borderHi = Color(0x4DFFFFFF),
    borderLo = Color(0x14000000),
    innerHighlight = Color(0x33FFFFFF)
)

/**
 * 把工程的任意形状映射成 backdrop 原生 lens() 能解析的形状：
 * - Shapes 自己的 [RoundedRectangularShape]（连续曲率）——直接用；
 * - 工程的 SuperellipseShape——按圆角半径换成 Shapes 的连续圆角矩形；
 * - 正圆 / 胶囊——换成 [Capsule]；
 * - 其它 CornerBasedShape（圆角矩形）——原生 lens 支持，原样保留；
 * - 兜底——一个 16dp 连续圆角矩形，保证 lens() 永远不会抛 UnsupportedOperationException。
 */
internal fun Shape.asGlassShape(): Shape {
    if (this is RoundedRectangularShape) return this
    if (this is SuperellipseShape) {
        return if (cornerRadius >= 999.dp) Capsule() else RoundedRectangle(cornerRadius)
    }
    if (this == CircleShape) return Capsule()
    if (this is CornerBasedShape) return this
    return RoundedRectangle(16.dp)
}

/**
 * 真实玻璃核心：采样页面背后的内容，做 vibrancy + blur + lens + 高光。
 *
 * @param glassShape 已经 [asGlassShape] 映射过的形状
 * @param backdrop 背景采样源；null 时按「调用方 > 页面真实背景层 > 合成底色副本」解析
 * @param concave 凹陷（输入框 / 已选中段）：覆膜更暗、折射更浅
 * @param film 半透明覆膜颜色
 * @param highlightColor 顶部内高光颜色
 * @param bgColor 覆盖色（深色 / 危险色按钮），非空时以它替代覆膜颜色
 */
@Suppress("UNUSED_PARAMETER")
private fun Modifier.realGlass(
    glassShape: Shape,
    backdrop: Backdrop?,
    concave: Boolean,
    film: Color,
    highlightColor: Color,
    bgColor: Color?,
    elevation: Dp
): Modifier = composed {
    val colors = LocalSgColors.current
    val dark = LocalSgDark.current
    val glassEnabled = LocalSgGlassEnabled.current
    val frosted = LocalSgFrosted.current
    val transitioning = LocalSgTransitioning.current
    val resolved = backdrop ?: LocalSgPageBackdrop.current ?: rememberSgGlassBackdrop()

    // 关闭液态玻璃：回落成实色表面，避免所有透明控件只剩一圈描边。
    if (!glassEnabled) {
        return@composed this.background(bgColor ?: colors.surface, glassShape)
    }

    val highlight = remember(dark) {
        Highlight.Default.copy(width = 1.dp, alpha = if (dark) 0.85f else 1f)
    }
    val noShadow = remember { Shadow.Default.copy(radius = 0.dp, alpha = 0f) }

    drawBackdrop(
        backdrop = resolved,
        shape = { glassShape },
        effects = {
            // 饱和度 150%（vibrancy）+ 高斯模糊；转场期间降低折射成本保帧率。
            // 磨砂材质（frost）只模糊、不做边缘折射。
            vibrancy()
            blur(if (transitioning()) 8f else if (concave) 8f else 12f)
            if (!transitioning() && !frosted) {
                lens(
                    refractionHeight = if (concave) 5f else 10f,
                    refractionAmount = if (concave) 8f else 16f,
                    chromaticAberration = false
                )
            }
        },
        highlight = { highlight },
        shadow = { noShadow },
        onDrawSurface = {
            // 半透明覆膜：让背后的模糊内容透出来，而不是铺一层实心色。
            val base = bgColor ?: film
            // 半透悬浮：覆膜只留薄薄一层，靠 blur + lens 采样出的真实背景撑起通透感
            drawRect(base, alpha = if (bgColor != null) 0.28f else 0.46f)
            drawRect(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (dark) 0.07f else 0.14f),
                        Color.Transparent,
                        Color.Black.copy(alpha = if (dark) 0.03f else 0.01f)
                    ),
                    startY = 0f,
                    endY = size.height
                )
            )
        },
        onDrawFront = {
            // 顶部一条内高光，读起来像玻璃的厚度。
            drawRect(
                Brush.verticalGradient(
                    colors = listOf(
                        highlightColor.copy(alpha = if (dark) 0.22f else 0.40f),
                        Color.Transparent
                    ),
                    startY = 0f,
                    endY = size.height * 0.09f
                )
            )
        }
    )
}

/**
 * 玻璃态「凸起」表面：真实采样 + 折射 + 高光。
 *
 * @param elevation 历史兼容参数，保留但不参与绘制。
 * @param bgColor 覆盖覆膜色（深色 / 危险色按钮等需要非默认底色时传入）。
 */
@Suppress("UNUSED_PARAMETER")
fun Modifier.glassConvex(
    shape: Shape = SgShape.large,
    tokens: GlassTokens? = null,
    elevation: Dp = 8.dp,
    bgColor: Color? = null
): Modifier = composed {
    val dark = LocalSgDark.current
    val t = tokens ?: if (dark) DarkGlassTokens else LightGlassTokens
    realGlass(
        glassShape = shape.asGlassShape(),
        backdrop = null,
        concave = false,
        film = t.tintConvex,
        highlightColor = t.innerHighlight,
        bgColor = bgColor,
        elevation = elevation
    )
}

/**
 * 玻璃态「凹陷」表面：覆膜更暗、折射更浅。
 */
@Suppress("UNUSED_PARAMETER")
fun Modifier.glassConcave(
    shape: Shape = SgShape.large,
    tokens: GlassTokens? = null,
    elevation: Dp = 8.dp,
    bgColor: Color? = null
): Modifier = composed {
    val dark = LocalSgDark.current
    val t = tokens ?: if (dark) DarkGlassTokens else LightGlassTokens
    realGlass(
        glassShape = shape.asGlassShape(),
        backdrop = null,
        concave = true,
        film = t.tintConcave,
        highlightColor = t.innerHighlight,
        bgColor = bgColor,
        elevation = elevation
    )
}

/**
 * 统一表面路由：全应用只有真实玻璃一种引擎。
 *
 * @param pressed true = 凹陷（输入框 / 已选中段），false = 凸起。
 */
@Suppress("UNUSED_PARAMETER")
fun Modifier.sgSurface(
    shape: Shape = SgShape.large,
    pressed: Boolean = false,
    elevation: Dp = 8.dp
): Modifier = composed {
    if (pressed) glassConcave(shape = shape, elevation = elevation)
    else glassConvex(shape = shape, elevation = elevation)
}

/**
 * 旧版悬浮拟物别名：转发到 [sgSurface]（凸起）。
 * 参数 [highlightAlpha]/[outline] 为历史兼容保留，不再参与绘制。
 */
@Suppress("UNUSED_PARAMETER")
fun Modifier.sgSkeuSurface(
    shape: Shape = SgShape.medium,
    elevation: Dp = 6.dp,
    highlightAlpha: Float = 0.9f,
    outline: Boolean = true
): Modifier = sgSurface(shape = shape, pressed = false, elevation = elevation)

/**
 * 旧版纯白悬浮别名：转发到 [sgSurface]（pressed 控制凸 / 凹）。
 */
fun Modifier.sgSkeuWhite(
    shape: Shape = SgShape.full,
    pressed: Boolean = false
): Modifier = sgSurface(shape = shape, pressed = pressed, elevation = 6.dp)

/**
 * 悬浮玻璃图标底座：凸起的小方块托着一枚图标。
 * 圆角按边长比例收敛（[size] / 3.2），与超椭圆观感一致。
 */
@Composable
fun SgSkeuBadge(
    icon: ImageVector,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    iconSize: Dp = 20.dp,
    tint: Color? = null,
    elevation: Dp = 5.dp
) {
    val colors = LocalSgColors.current
    Box(
        modifier = modifier
            .size(size)
            .sgSurface(shape = RoundedRectangle(size / 3.2f), elevation = elevation),
        contentAlignment = Alignment.Center
    ) {
        SgIcon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint ?: colors.onSurface,
            size = iconSize
        )
    }
}
