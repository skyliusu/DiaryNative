package com.mt.pronto.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.colorControls
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.runtimeShaderEffect
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow

/**
 * 首页底栏专用玻璃的边缘折射褶皱 AGSL。
 *
 * 思路（对应「SVG 位移滤镜做边缘折射褶皱」）：
 * 先用圆角矩形 SDF 算出当前像素离边界的距离，只在边缘一带（band）对采样坐标
 * 叠加一个正弦扰动的位移，再用 content.eval(位移后坐标) 取背景。
 * 视觉上就是玻璃边缘有一圈被「揉皱」的折射纹，越靠外越明显，中间保持清晰。
 *
 * 只画折缝、不投阴影；API 33 以下 runtimeShaderEffect 自动跳过，仅保留模糊与饱和度。
 */
private const val NavEdgeRefractionShader = """
uniform shader content;
uniform float2 size;
uniform float4 cornerRadii;
uniform float2 offset;
uniform float edgeWidth;
uniform float waveAmplitude;
uniform float waveFrequency;

float radiusAt(float2 coord, float4 radii) {
    if (coord.x >= 0.0) {
        if (coord.y <= 0.0) return radii.y;
        else return radii.z;
    } else {
        if (coord.y <= 0.0) return radii.x;
        else return radii.w;
    }
}

float sdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    float outside = length(max(cornerCoord, 0.0)) - radius;
    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);
    return outside + inside;
}

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centeredCoord = (coord + offset) - halfSize;
    float radius = radiusAt(coord, cornerRadii);
    float sd = sdRoundedRect(centeredCoord, halfSize, radius);
    float band = clamp(1.0 - (-sd) / edgeWidth, 0.0, 1.0);
    float wave = sin(coord.y * waveFrequency) * waveAmplitude * band;
    float2 displaced = coord + float2(wave, wave * 0.25);
    return content.eval(displaced);
}
"""

/**
 * 拾光的 Liquid Glass 材质。
 *
 * 使用 Backdrop 2.0.1 的 DrawBackdrop：vibrancy + 高斯模糊 + 边缘折射 + 高光 + 阴影。
 * 背景使用页面同一套渐变生成 CanvasBackdrop，不额外截屏或占用全屏图层；
 * Android 13 以下没有 RuntimeShader 时，库会自动降级为半透明玻璃表面。
 */
object SgGlassShape {
    val card: Shape = RoundedCornerShape(22.dp)
    val popup: Shape = RoundedCornerShape(30.dp)
    val sheet: Shape = RoundedCornerShape(30.dp)
}

/**
 * 当前页面**真实背景层**（由各页面骨架注入）。
 *
 * 玻璃采样它才能对「背后真正画着的东西」做高斯模糊，而不是采样一张合成的底色副本；
 * 层内只放背景、不放卡片，避免卡片采到自己（自引用）。
 */
val LocalSgPageBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/**
 * 容器变换是否正在进行（读取函数，不是取值）。
 *
 * 玻璃的边缘折射（lens）与投影每帧都要跑 runtime shader，开销随**覆盖面积**增长；
 * 而容器变换正是从小卡片放大到全屏——面积在这一段里持续变大，成本峰值恰好落在
 * 动画收尾，于是就有了「最后卡一下」。转场期间降级为「只模糊、不折射、轻投影」。
 *
 * 用 lambda 而不是 Boolean：sgGlass 只在绘制阶段读它，动画期间不会触发重组。
 */
val LocalSgTransitioning = staticCompositionLocalOf<() -> Boolean> { { false } }

@Composable
fun rememberSgGlassBackdrop(): Backdrop {
    val colors = LocalSgColors.current
    val onDraw: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit =
        remember(colors) {
            {
                // 只保留页面本身的中性底色，不再叠加橙色径向光；
                // 之前那层 7% 橙色会在白玻璃上合成明显的暖米色。
                drawRect(colors.bg)
                drawRect(
                    Brush.linearGradient(
                        colors = colors.bgGradient,
                        start = Offset.Zero,
                        end = Offset(1200f, 2400f)
                    )
                )
            }
        }
    return rememberCanvasBackdrop(onDraw = onDraw)
}

/**
 * 顶栏模糊基底层（HyperOS 风）：全出血矩形 + 实时内容模糊（整条全强度）。
 * 渐进效果由 [Modifier.sgTopBarFeatherMask] 的 alpha 掩码实现，不用 AGSL
 * —— 因为 runtimeShaderEffect 的 content uniform 在真机上可能绑定失败，
 * 导致 shader 输出全零、整层透明（表现就是「完全没有模糊」）。
 * - 不折射（全出血无圆角，lens 无意义）；
 * - backdrop 必须传「背景 + 滚动内容」整层，内容滚到栏下才被实时模糊。
 */
fun Modifier.sgTopBarGlass(
    backdrop: Backdrop?,
    blurRadius: Dp = 48.dp
): Modifier = composed {
    val colors = LocalSgColors.current
    // 关闭液态玻璃时回落到实体表面（顶栏读作一条实色工具条）
    if (!LocalSgGlassEnabled.current) {
        return@composed this.background(colors.surface, RectangleShape)
    }
    val resolved = backdrop ?: LocalSgPageBackdrop.current ?: rememberSgGlassBackdrop()
    val transitioning = LocalSgTransitioning.current
    // 顶栏不做边缘高光：1dp 亮线横贯整幅宽度，读作「白线」，置零（参数占位保留）
    val highlight = remember { Highlight.Default.copy(width = 0.dp, alpha = 0f) }
    val noShadow = remember { Shadow.Default.copy(radius = 0.dp, alpha = 0f) }
    // 纯模糊、无白雾：顶栏只把滚到栏下的内容糊掉，不加任何表面罩层
    val tintTop = Color.Transparent
    drawBackdrop(
        backdrop = resolved,
        shape = { RectangleShape },
        effects = {
            // 转场期间（弹层从卡片长到整屏的那 300~450ms）顶栏要做的不是「稍微糊一点」，
            // 而是「几乎不花钱」：全宽 48dp 半径的高斯是这一层最贵的部分，
            // 而这时整页正在被缩放、底栏折射也在跑，三者叠加就是「动画变卡」。
            // 半径从 48dp 直接降到 10dp（成本约与半径成正比，≈5 倍），
            // 并跳过 vibrancy 的色彩矩阵——转场中顶栏上方还压着 30% 的遮罩，
            // 这点色差肉眼不可见；转场结束的下一帧自动恢复原状（绘制期读取，不重组）。
            val fast = transitioning()
            if (!fast) vibrancy()
            val blurPx = blurRadius.toPx()
            blur(if (fast) 10.dp.toPx() else blurPx)
        },
        highlight = { highlight },
        shadow = { noShadow },
        // 表面色层：纯模糊、无白雾（想恢复轻底色改 tintTop 即可）
        onDrawSurface = { if (tintTop.isSpecified) drawRect(tintTop) },
        // onDrawFront 留空：原顶部 8% 白色渐变亮缘与 1dp 高光同属「白线」，按反馈移除
        onDrawFront = {}
    )
}

/**
 * 顶栏渐进掩码：把上一步画出的模糊层按「顶部不透明 → 底部透明」的竖直渐变裁掉 alpha。
 * 底部透明处露出下方的页面清晰内容，于是整条顶栏读作「越靠上越糊、越往下越清」。
 *
 * 关键：必须 `CompositingStrategy.Offscreen`，否则 `BlendMode.DstIn` 会作用到
 * 父级已画好的背景与卡片上，把页面本身擦掉。
 *
 * @param blurRamp 渐变带占条高的比例（自底向上）；1.0 = 整条渐变，0 = 全模糊无过渡
 * @param minOpaqueHeight 「满强度模糊带」的最小高度。顶栏高度只有 56dp，而状态栏
 *   往往就有 24~48dp —— 只按比例算的话，状态栏区只有上半段是满强度，读起来是
 *   半透明、不够沉浸。传入状态栏高度后，这段一律按满强度模糊裁切，再往下渐隐。
 */
fun Modifier.sgTopBarFeatherMask(
    blurRamp: Float = 0.55f,
    minOpaqueHeight: Dp = 0.dp
): Modifier = composed {
    val ramp = blurRamp.coerceIn(0f, 1f)
    val minOpaquePx = with(LocalDensity.current) { minOpaqueHeight.toPx() }
    this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val total = size.height
            if (total <= 0f) return@drawWithContent
            // 满强度带下沿 = max(按比例算的位置, 状态栏高度+额外)，但不越过整条
            val opaqueEdge = (total * (1f - ramp))
                .coerceAtLeast(minOpaquePx)
                .coerceAtMost(total)
            // 渐变带用 smoothstep 而不是线性：线性渐变在满强度带下沿处斜率突变，
            // 人眼会把那条「折角」读成一条横线（正是状态栏下方那条线的成因之一）。
            // smoothstep 在起点导数为 0，与上面的满强度带无缝相接。
            val edgeT = if (total <= 0f) 1f else (opaqueEdge / total).coerceIn(0f, 1f)
            val span = 1f - edgeT
            val stops = arrayListOf(
                0f to Color.Black,
                edgeT to Color.Black
            )
            if (span > 0.001f) {
                for (step in 1..5) {
                    val u = step / 6f
                    val t = edgeT + span * u
                    // smoothstep(0→1) 取反：alpha 从 1 平滑降到 0
                    val alpha = 1f - (3f * u * u - 2f * u * u * u)
                    stops.add(t.coerceAtMost(1f) to Color.Black.copy(alpha = alpha))
                }
            }
            stops.add(1f to Color.Transparent)
            drawRect(
                brush = Brush.verticalGradient(
                    colorStops = stops.toTypedArray(),
                    startY = 0f,
                    endY = total
                ),
                blendMode = BlendMode.DstIn
            )
        }
}

/**
 * 把材质挂到任意形状上：先画背景折射 / 模糊，再画半透明玻璃表面，最后画内容。
 * 传入的形状必须是 CornerBasedShape（圆角矩形 / 胶囊 / 圆形），边缘折射才有效。
 */
fun Modifier.sgGlass(
    shape: Shape,
    tint: Color = Color.Unspecified,
    surfaceAlpha: Float = 0f,
    blurRadius: Dp = 20.dp,
    lensRadius: Dp = 28.dp,
    backdropOverride: Backdrop? = null
): Modifier = composed {
    val colors = LocalSgColors.current
    val dark = LocalSgDark.current
    val glassEnabled = LocalSgGlassEnabled.current
    // 3.15.0：统一映射到 Shapes 连续圆角，原生 lens() 能解析圆角半径并做边缘折射。
    val glassShape = shape.asGlassShape()
    // 优先级：调用方显式传入 > 页面真实背景层 > 合成底色副本
    val backdrop = backdropOverride ?: LocalSgPageBackdrop.current ?: rememberSgGlassBackdrop()

    val highlight = remember(dark) {
        Highlight.Default.copy(
            width = 1.dp,
            alpha = if (dark) 0.85f else 1f
        )
    }
    // 全局无阴影：玻璃只保留高光与边缘折射，不再投下任何外阴影。
    val noShadow = remember { Shadow.Default.copy(radius = 0.dp, alpha = 0f) }
    val canLens = glassShape is com.kyant.shapes.RoundedRectangularShape ||
        glassShape is CornerBasedShape

    // 关闭液态玻璃时回落到实体表面，避免所有透明控件变成“只有一圈描边”
    if (!glassEnabled) {
        return@composed this.background(colors.surface, glassShape)
    }

    // 容器变换进行中：只保留 vibrancy + 模糊，跳过折射与投影。
    // 这段动画里玻璃图层的覆盖面积从一张卡片涨到整屏，折射的逐像素成本也同步涨到峰值，
    // 那一下正好压在动画收尾——也就是用户感受到的「最后卡一下」。
    // 通过 lambda 在绘制阶段读取，动画结束的最后一帧自然恢复折射与投影，无需重组。
    val transitioning = LocalSgTransitioning.current
    val frosted = LocalSgFrosted.current
    val canLensNow = canLens && lensRadius > 0.dp

    drawBackdrop(
        backdrop = backdrop,
        shape = { glassShape },
        effects = {
            vibrancy()
            // 高斯模糊恒开（3.14.9 起去掉独立开关）：转场期间降到 60% 半径保帧率
            blur(if (transitioning()) blurRadius.toPx() * 0.6f else blurRadius.toPx())
            if (canLensNow && !transitioning() && !frosted) {
                lens(
                    refractionHeight = lensRadius.toPx(),
                    refractionAmount = lensRadius.toPx() * 1.45f,
                    chromaticAberration = false
                )
            }
        },
        highlight = { highlight },
        shadow = { noShadow },
        onDrawSurface = {
            // 透明玻璃：不铺白色 / 深色底，只保留非常轻的镜面高光。
            if (surfaceAlpha > 0f) {
                val base = if (tint.isSpecified) tint else colors.surface
                drawRect(base, alpha = surfaceAlpha)
            }
            drawRect(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (dark) 0.08f else 0.16f),
                        Color.Transparent,
                        Color.Black.copy(alpha = if (dark) 0.04f else 0.012f)
                    ),
                    startY = 0f,
                    endY = size.height
                )
            )
        },
        onDrawFront = {
            // 顶部一条更亮的内缘高光，增强玻璃厚度
            drawRect(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (dark) 0.18f else 0.34f),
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
 * 首页底栏专用玻璃：28px 背景模糊 + 170% 饱和 + 10% 透明白底 + 1dp 内白亮边，
 * 再用 [NavEdgeRefractionShader] 给边缘做一圈「位移折射褶皱」（API 33+，低版本自动降级）。
 *
 * 与通用 [sgGlass] 的区别：
 * - 饱和度固定 1.7（vibrancy 是 1.5），底栏对背后背景的颜色更敏感、更有通透感；
 * - 模糊固定 28px；
 * - 折射不用内置 lens（它只认 CornerBasedShape，而底栏是 SuperellipseShape），
 *   改用自绘 AGSL，圆角半径由 [cornerRadius] 转成像素直接传入，绕过 shape 解析；
 * - 固定 10% 白色底 + 1dp 内高光，读起来是一块悬浮的白瓷玻璃。
 */
fun Modifier.sgNavGlass(
    shape: Shape,
    backdrop: Backdrop?,
    cornerRadius: Dp,
    enabled: Boolean = true
): Modifier = composed {
    val colors = LocalSgColors.current
    val dark = LocalSgDark.current
    val pageBackdrop = LocalSgPageBackdrop.current
    val resolvedBackdrop = backdrop ?: pageBackdrop ?: rememberSgGlassBackdrop()
    val cornerRadiusPx = with(androidx.compose.ui.platform.LocalDensity.current) { cornerRadius.toPx() }
    // 切页 / 弹层转场期间降级：底栏采样的是整页 backdrop，转场时内容逐帧剧变，
    // 若仍全功率跑 28px 模糊 + AGSL 折射，每帧都要重算 renderEffect，是掉帧主因。
    val transitioning = LocalSgTransitioning.current
    // 组合期读取一次以订阅状态：底栏不处于详情 / 弹层的 progress lambda 作用域，
    // 只有「切页开始 / 结束」两次 true/false 变化，不会逐帧重组，放心读。
    val isTransitioning = transitioning()
    // 磨砂材质：保留模糊但跳过 AGSL 折射褶皱。
    val frostedNav = LocalSgFrosted.current

    if (!enabled) {
        return@composed this.background(colors.surface, shape)
    }

    val highlight = remember(dark) {
        Highlight.Default.copy(width = 1.dp, alpha = if (dark) 0.85f else 1f)
    }
    val noShadow = remember { Shadow.Default.copy(radius = 0.dp, alpha = 0f) }

    drawBackdrop(
        backdrop = resolvedBackdrop,
        shape = { shape },
        effects = {
            // 170% 饱和（vibrancy 仅 150%）
            colorControls(saturation = 1.7f)
            // backdrop 的 blur() 单位是物理像素，28f 在 3x 屏上只相当于约 9dp，
            // 几乎看不出磨砂——按 density 换算，让不同屏幕上都是「28px 设计稿」的观感。
            // 转场期间底栏采样的是整页 backdrop，内容逐帧剧变：全功率 28px 模糊 + AGSL
            // 折射每帧都要重算 renderEffect，是掉帧主因。降级为 8px 模糊并跳过最贵的 AGSL。
            if (isTransitioning) {
                blur(8f * density)
            } else {
                blur(16f * density)
                // 磨砂材质：只保留模糊，不做边缘折射褶皱。
                if (!frostedNav) {
                    // SVG 位移滤镜式边缘折射褶皱；低版本 runtimeShaderEffect 自动跳过
                    runtimeShaderEffect(
                        key = "SgNavEdgeRefraction",
                        shaderString = NavEdgeRefractionShader,
                        uniformShaderName = "content"
                    ) {
                        setFloatUniform("size", size.width, size.height)
                        setFloatUniform("cornerRadii", cornerRadiusPx, cornerRadiusPx, cornerRadiusPx, cornerRadiusPx)
                        setFloatUniform("offset", -padding, -padding)
                        setFloatUniform("edgeWidth", 8f * density)
                        setFloatUniform("waveAmplitude", 1.6f * density)
                        setFloatUniform("waveFrequency", 0.045f / density)
                    }
                }
            }
        },
        highlight = { highlight },
        shadow = { noShadow },
        onDrawSurface = {
            // 10% 透明白底：亮色下压白，暗色下压一层弱表面色
            drawRect(if (dark) colors.surface else Color.White, alpha = 0.1f)
        },
        onDrawFront = {
            // 顶部一条内白亮边（1dp 高光已由 Highlight 提供，这里再叠一条加强厚度）
            drawRect(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (dark) 0.16f else 0.30f),
                        Color.Transparent
                    ),
                    startY = 0f,
                    endY = size.height * 0.08f
                )
            )
        }
    )
}
