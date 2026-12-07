package com.mt.pronto.ui.memory

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.Color
import com.mt.pronto.AppearancePrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 记忆页背景：内置纯色 + 程序生成风景照。
 *
 * 风景照不是照片素材，而是开机时用 Bitmap 程序绘制的天空 / 山脉 / 海面渐变；
 * 文件随 APK 分发无版权问题，也避免 res/drawable 里塞几百 KB 的 JPEG。
 *
 * id 规则：`solid:<name>` / `scene:<name>` / `file:<absolute path>`（用户相册选图）。
 */
object MemoryBackgrounds {
    data class Solid(val id: String, val name: String, val color: Color, val darkColor: Color)

    /**
     * 风景壁纸。
     *
     * @param fileName 磁盘缓存文件名（改版时改这个名字即可绕过旧缓存）
     * @param asset 随 APK 打包的真实照片（assets/ 下）；为 null 时退回程序绘制
     */
    data class Scene(
        val id: String,
        val name: String,
        val fileName: String,
        val asset: String? = null
    )

    /** 纯色背景：拾光品牌色系 + 中性色。 */
    val solids: List<Solid> = listOf(
        Solid("solid:paper", "纸白", Color(0xFFF6F6F4), Color(0xFF1A1A1C)),
        Solid("solid:gray", "浅灰", Color(0xFFF2F3F6), Color(0xFF111114)),
        Solid("solid:cream", "奶油", Color(0xFFF8F2E7), Color(0xFF1C1913)),
        Solid("solid:sky", "天蓝", Color(0xFFE3EEF9), Color(0xFF0E1622)),
        Solid("solid:sage", "豆沙绿", Color(0xFFE8F0E6), Color(0xFF121812)),
        Solid("solid:blush", "绯粉", Color(0xFFF9E9E6), Color(0xFF1D1311))
    )

    /**
     * 风景壁纸：真实照片素材（assets/backgrounds，1080×1920）。
     *
     * 3.15.1 起内置壁纸换成实拍/渲染图，不再用程序绘制的渐变冒充风景；
     * 照片质感、层次与色彩都远好于 Canvas 拼出来的大色块，也符合「大块柔和纹理、
     * 别用细碎杂乱」的要求——海浪、云层、沙丘的明暗过渡都是连续的大面积渐变。
     * 文件名带 _v3 是为了绕过旧磁盘缓存（旧版本已缓存过 _v2 的绘制结果）。
     * 三张与内置风景一一对应；`asset` 缺失时 [drawScene] 仍有绘制兜底。
     */
    val scenes: List<Scene> = listOf(
        Scene("scene:cloudsea", "云海", "bg_cloudsea_v3.jpg", "backgrounds/bg_cloudsea_v3.jpg"),
        Scene("scene:ocean", "海面", "bg_ocean_v3.jpg", "backgrounds/bg_ocean_v3.jpg"),
        Scene("scene:dune", "沙丘", "bg_dune_v3.jpg", "backgrounds/bg_dune_v3.jpg")
    )

    const val DEFAULT_ID = "gradient"

    fun current(context: Context): String = AppearancePrefs.memoryBackground(context)

    fun setCurrent(context: Context, id: String) {
        AppearancePrefs.setMemoryBackground(context, id)
    }

    /** 当前背景的显示名；未匹配到列表时回退「默认」。 */
    fun nameOf(id: String): String = when {
        id == DEFAULT_ID -> "默认"
        id.startsWith("solid:") -> solids.firstOrNull { it.id == id }?.name ?: "纯色"
        id.startsWith("scene:") -> scenes.firstOrNull { it.id == id }?.name ?: "风景"
        id.startsWith("file:") -> "自定义图片"
        else -> "默认"
    }

    /** 纯色背景是否对深色模式有专用色。 */
    fun solidFor(id: String, dark: Boolean): Color? =
        solids.firstOrNull { it.id == id }?.let { if (dark) it.darkColor else it.color }

    /** 解析风景照为 assets 文件名。 */
    fun sceneFile(id: String): String? =
        scenes.firstOrNull { it.id == id }?.fileName

    /** 用户自定义图片的本地路径。 */
    fun filePath(id: String): String? =
        if (id.startsWith("file:")) id.removePrefix("file:") else null

    /**
     * 已解码风景背景的内存缓存。
     *
     * 1080×1920 的 ARGB 位图约 8MB，每次 `decodeFile` + 首帧纹理上传都要几十毫秒；
     * 之前记忆页、详情页、新建记忆各自解码一次，解码完成的时间点经常正好落在
     * 展开动画的收尾几帧，表现就是「动画最后卡一下」。这里做一层进程内缓存，
     * 第二次开始直接命中，动画期间不再有解码与纹理上传。
     */
    private val sceneCache = android.util.LruCache<String, Bitmap>(2)

    /**
     * 同步窥探缓存里已解码的风景位图（可能为 null）。
     *
     * 只读一次 LruCache，不触发任何解码，因此可以在组合阶段调用。用途是让页面把
     * 「按下时已预热好的位图」直接当首帧背景画出来——否则首帧 sceneBitmap 必然是
     * null，图片类背景只能退化成近白的 paletteBg 底色，展开动画期间就是一块白板
     * 从小长到整屏，也就是用户看到的「白色窗口」。
     */
    fun peekScene(id: String): Bitmap? = runCatching { sceneCache.get(id) }.getOrNull()

    /** 预热：把马上要用的图片背景提前解码进缓存（风景照与自定义图片都覆盖）。主线程不可调用。 */
    suspend fun prewarmScene(context: Context, id: String) {
        // 自定义图片（file:）与风景照共用同一个缓存，键都是背景 id。
        if (sceneFile(id) == null && filePath(id) == null) return
        if (sceneCache.get(id) != null) return
        loadSceneBitmap(context, id)
    }

    /**
     * 取到已解码的风景 Bitmap；内存缓存 → 磁盘缓存 → assets 素材 → 现场绘制。
     * 主线程不可调用。
     */
    suspend fun loadSceneBitmap(context: Context, id: String): Bitmap? {
        // 自定义图片走独立分支：没有 scene 元数据，直接按 1600px 上限采样解码。
        // 以前这里对 file: id 直接 return null，于是自定义图片背景永远进不了缓存，
        // 便宜首帧只能画近白 paletteBg——和风景照是同一个白板问题。
        val customPath = filePath(id)
        if (customPath != null) {
            sceneCache.get(id)?.let { return it }
            return withContext(Dispatchers.IO) {
                sceneCache.get(id)?.let { return@withContext it }
                val bitmap = runCatching { decodeCapped(customPath, USER_IMAGE_MAX_EDGE) }.getOrNull()
                if (bitmap != null) sceneCache.put(id, bitmap)
                bitmap
            }
        }
        val scene = scenes.firstOrNull { it.id == id } ?: return null
        sceneCache.get(id)?.let { return it }
        return withContext(Dispatchers.IO) {
            // 并发进入时可能已被别的协程填好
            sceneCache.get(id)?.let { return@withContext it }
            val file = File(context.filesDir, "backgrounds/${scene.fileName}")
            val bitmap = when {
                file.exists() -> BitmapFactory.decodeFile(file.absolutePath)
                // 真实照片素材直接从 APK 解码，不落磁盘，省一份重复存储
                scene.asset != null -> runCatching {
                    context.assets.open(scene.asset).use { BitmapFactory.decodeStream(it) }
                }.getOrNull()
                else -> null
            } ?: drawScene(scene.fileName)?.also { drawn ->
                // 仅程序绘制的兜底结果需要写缓存（assets 素材本身就随包分发）
                runCatching {
                    file.parentFile?.mkdirs()
                    file.outputStream().use {
                        drawn.compress(Bitmap.CompressFormat.JPEG, 88, it)
                    }
                }
            }
            if (bitmap != null) sceneCache.put(id, bitmap)
            bitmap
        }
    }

    /** 自定义图片背景的解码边长上限（与 UserImageBackground 保持一致）。 */
    private const val USER_IMAGE_MAX_EDGE = 1600

    /** 按最大边长采样解码本地图片，避免整张巨图直出。 */
    private fun decodeCapped(path: String, maxEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxEdge || bounds.outHeight / (sample * 2) >= maxEdge) {
            sample *= 2
        }
        return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /** 内存紧张时释放缓存；显示中的位图仍由 Compose 节点持有，不会提前回收。 */
    fun trimSceneCache(evictAll: Boolean) {
        runCatching { if (evictAll) sceneCache.evictAll() else sceneCache.trimToSize(1) }
    }

    /**
     * 背景选择器用的缩略图：从完整背景缩到 [width]×[height]。
     * 走 [loadSceneBitmap]，所以实拍素材与绘制兜底都能出图。主线程不可调用。
     */
    suspend fun loadSceneThumbnail(
        context: Context,
        id: String,
        width: Int,
        height: Int
    ): Bitmap? {
        val full = loadSceneBitmap(context, id) ?: return null
        if (full.width <= width && full.height <= height) return full
        return android.graphics.Bitmap.createScaledBitmap(full, width, height, true)
    }

    /**
     * 程序绘制风景背景：宽 1080、高 1920（略超主流分辨率，向下裁切）。
     * 4 种大块柔和纹理：云海 / 海面 / 沙丘 / 晨曦。
     * 原则是「大面积平滑渐变 + 少量柔和形状」，不放细碎元素（针叶林、小船等），
     * 底部统一压一层暗色，保证叠在其上的白色文字始终可读。
     *
     * 3.15.1 起这只是 [loadSceneBitmap] 在 assets 素材缺失时的兜底，
     * 选择器与页面渲染都优先用 `assets/backgrounds/` 里的实拍图。
     */
    fun drawScene(fileName: String): Bitmap? {
        val w = 1080
        val h = 1920
        // assets 素材缺失时的兜底：把 _v3 素材名映射回 _v2 的绘制版本
        val drawName = fileName.replace("_v3.jpg", "_v2.jpg")
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        when (drawName) {
            "bg_cloudsea_v2.jpg" -> drawCloudSea(canvas, w, h)
            "bg_ocean_v2.jpg" -> drawOcean(canvas, w, h)
            "bg_dune_v2.jpg" -> drawDune(canvas, w, h)
            "bg_dawn_v2.jpg" -> drawDawn(canvas, w, h)
            else -> return null
        }
        // 底部压暗：让白字在任意背景下都有足够对比度
        val bottom = android.graphics.LinearGradient(
            0f, h * 0.55f, 0f, h.toFloat(),
            intArrayOf(0x00000000, 0x33000000, 0x99000000.toInt()),

            floatArrayOf(0f, 0.55f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, h * 0.55f, w.toFloat(), h.toFloat(),
            android.graphics.Paint().apply { shader = bottom })
        return bitmap
    }

    /** 云海：大块层叠的云带 + 柔和天空渐变，无细碎元素。 */
    private fun drawCloudSea(canvas: android.graphics.Canvas, w: Int, h: Int) {
        val sky = android.graphics.LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            intArrayOf(
                0xFF8FB8DE.toInt(), 0xFFB9D4EA.toInt(),
                0xFFDCE9F2.toInt(), 0xFFEFF3F6.toInt()
            ),
            floatArrayOf(0f, 0.35f, 0.7f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(),
            android.graphics.Paint().apply { shader = sky })
        // 三层横向云带：用极宽的椭圆拼出柔和云海，越靠下越大越白
        cloudBand(canvas, w, h * 0.42f, h * 0.10f, 0x66FFFFFF.toInt())
        cloudBand(canvas, w, h * 0.60f, h * 0.14f, 0x99FFFFFF.toInt())
        cloudBand(canvas, w, h * 0.80f, h * 0.18f, 0xCCFFFFFF.toInt())
    }

    /** 晨曦：暖色天空 + 柔和光晕 + 大块远山剪影，底部由公共暗层压暗。 */
    private fun drawDawn(canvas: android.graphics.Canvas, w: Int, h: Int) {
        val sky = android.graphics.LinearGradient(
            0f, 0f, 0f, h * 0.75f,
            intArrayOf(
                0xFF3B3A63.toInt(), 0xFF8A6794.toInt(),
                0xFFE29A83.toInt(), 0xFFF8CFA8.toInt()
            ),
            floatArrayOf(0f, 0.38f, 0.72f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(),
            android.graphics.Paint().apply { shader = sky })
        // 柔和光晕（非硬边太阳）
        val glow = android.graphics.Paint().apply {
            shader = android.graphics.RadialGradient(
                w * 0.5f, h * 0.52f, w * 0.34f,
                intArrayOf(0x66FDE9B0.toInt(), 0x00FDE9B0.toInt()),
                floatArrayOf(0f, 1f), android.graphics.Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(w * 0.5f, h * 0.52f, w * 0.34f, glow)
        softHill(canvas, w, h * 0.64f, 0x66413A5C.toInt(), 150f)
        softHill(canvas, w, h * 0.72f, 0x8830272C.toInt(), 110f)
    }

    /** 海面：天空 + 远浅近深的海，只用一层柔和反光，去掉小船等细碎元素。 */
    private fun drawOcean(canvas: android.graphics.Canvas, w: Int, h: Int) {
        val sky = android.graphics.LinearGradient(
            0f, 0f, 0f, h * 0.50f,
            intArrayOf(0xFF7FBCE6.toInt(), 0xFFCFE8F6.toInt()),
            null,
            android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w.toFloat(), h * 0.50f,
            android.graphics.Paint().apply { shader = sky })
        val sea = android.graphics.LinearGradient(
            0f, h * 0.50f, 0f, h.toFloat(),
            intArrayOf(
                0xFF4E9CC7.toInt(), 0xFF2A6D96.toInt(),
                0xFF164A6B.toInt(), 0xFF0E334A.toInt()
            ),
            floatArrayOf(0f, 0.4f, 0.75f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, h * 0.50f, w.toFloat(), h.toFloat(),
            android.graphics.Paint().apply { shader = sea })
        // 柔和反光带
        val glow = android.graphics.Paint().apply {
            shader = android.graphics.RadialGradient(
                w * 0.5f, h * 0.52f, w * 0.36f,
                intArrayOf(0x55FFF1CF.toInt(), 0x00FFF1CF.toInt()),
                floatArrayOf(0f, 1f), android.graphics.Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, h * 0.50f, w.toFloat(), h * 0.86f, glow)
    }

    /** 沙丘：大块平滑 S 形曲线，配色偏暖但整体压暗保文字可读。 */
    private fun drawDune(canvas: android.graphics.Canvas, w: Int, h: Int) {
        val sky = android.graphics.LinearGradient(
            0f, 0f, 0f, h * 0.58f,
            intArrayOf(
                0xFFD9A24E.toInt(), 0xFFEBBF7A.toInt(),
                0xFFF6DCAE.toInt()
            ),
            floatArrayOf(0f, 0.6f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(),
            android.graphics.Paint().apply { shader = sky })
        dune(canvas, w, h * 0.52f, h * 0.24f, 0xFFC98F45.toInt(), 1.4f)
        dune(canvas, w, h * 0.66f, h * 0.22f, 0xFFA97436.toInt(), -1.1f)
        dune(canvas, w, h * 0.80f, h * 0.20f, 0xFF7E5228.toInt(), 1.0f)
    }

    /** 柔和云带：一串重叠的大椭圆，边缘靠 alpha 自然化开。 */
    private fun cloudBand(
        canvas: android.graphics.Canvas, w: Int,
        centerY: Float, height: Float, color: Int
    ) {
        val paint = android.graphics.Paint().apply {
            this.color = color
            isAntiAlias = true
        }
        var x = -w * 0.2f
        while (x < w * 1.2f) {
            canvas.drawOval(
                x, centerY - height / 2, x + w * 0.7f, centerY + height / 2, paint
            )
            x += w * 0.42f
        }
    }

    /** 柔和远山：二次曲线起伏的剪影，替代原来的锯齿 random 折线。 */
    private fun softHill(
        canvas: android.graphics.Canvas, w: Int, baseY: Float, color: Int, amp: Float
    ) {
        val paint = android.graphics.Paint().apply { this.color = color; isAntiAlias = true }
        val path = android.graphics.Path()
        path.moveTo(0f, baseY + amp)
        path.quadTo(w * 0.25f, baseY - amp, w * 0.5f, baseY + amp * 0.3f)
        path.quadTo(w * 0.75f, baseY - amp * 0.8f, w.toFloat(), baseY + amp * 0.5f)
        path.lineTo(w.toFloat(), hEnd(baseY))
        path.lineTo(0f, hEnd(baseY))
        path.close()
        canvas.drawPath(path, paint)
    }

    private fun hEnd(baseY: Float): Float = baseY + 800f

    /** 沙丘：两条交叠的平滑曲线。 */
    private fun dune(canvas: android.graphics.Canvas, w: Int, baseY: Float, amp: Float, color: Int, lean: Float) {
        val paint = android.graphics.Paint().apply { this.color = color; isAntiAlias = true }
        val path = android.graphics.Path()
        path.moveTo(0f, baseY + amp * lean)
        path.cubicTo(w * 0.3f, baseY - amp, w * 0.7f, baseY + amp * 0.4f, w.toFloat(), baseY - amp * 0.3f)
        path.lineTo(w.toFloat(), baseY + 600f)
        path.lineTo(0f, baseY + 600f)
        path.close()
        canvas.drawPath(path, paint)
    }

    /** 缓存目录：外部仅用于清理。 */
    fun cacheDir(context: Context): File = File(context.filesDir, "backgrounds")
}

/**
 * 容器变换弹层（新建记忆 / 详情）的背景淡入绘制：
 * 按「记忆背景」选择渲染（默认渐变 / 纯色 / 风景 / 自定义图片），
 * 仍在 drawBehind 里按进度画，保持 0 重组的转场。
 *
 * **不要在内部读 SharedPreferences**：这个函数每帧都会被调用，
 * 每帧做一次同步 prefs 读取会明显拖慢动画收尾。背景 id 由调用方在组合阶段取好再传入。
 *
 * 图片背景在转场期间先铺 paletteBg 淡入（真实图片由层内 Image 绘制），
 * 避免在 DrawScope 里同步解码大图。
 */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawMemoryBackgroundWithAlpha(
    backgroundId: String,
    dark: Boolean,
    paletteBg: androidx.compose.ui.graphics.Color,
    paletteGradient: List<androidx.compose.ui.graphics.Color>,
    alpha: Float,
    image: androidx.compose.ui.graphics.ImageBitmap? = null
) {
    if (alpha <= 0f) return
    val solid = MemoryBackgrounds.solidFor(backgroundId, dark)
    when {
        // alpha 走 drawRect 的独立参数而不是 copy(alpha=…)：
        // copy 每次都要分配一个新的 Color，120Hz 下转场一秒就是上百次分配，
        // 而这些分配全部发生在绘制阶段，正好落在最容易掉帧的那一帧上。
        solid != null -> drawRect(color = solid, alpha = alpha)
        // 图片背景：把已解码的位图直接画出来。
        // 之前这里无条件 drawRect(paletteBg)（浅色主题下 0xFFEEF0F4 近白），
        // 首帧就是一块近白矩形随容器长成整屏，真实照片要等异步解码完成才出现，
        // 观感正是「点开记忆弹出一个白色窗口」。
        MemoryBackgrounds.filePath(backgroundId) != null ||
            MemoryBackgrounds.sceneFile(backgroundId) != null -> {
            if (image != null) {
                drawImage(
                    image = image,
                    dstSize = androidx.compose.ui.unit.IntSize(
                        size.width.toInt().coerceAtLeast(1),
                        size.height.toInt().coerceAtLeast(1)
                    ),
                    alpha = alpha,
                    filterQuality = androidx.compose.ui.graphics.FilterQuality.Low
                )
            } else {
                drawRect(color = paletteBg, alpha = alpha)
            }
        }
        else -> {
            drawRect(color = paletteBg, alpha = alpha)
            drawRect(
                brush = linearGradientCached(paletteGradient, size),
                alpha = alpha
            )
        }
    }
}

/**
 * 渐变 Brush 的复用缓存。
 *
 * `Brush.linearGradient(...)` 每次调用都会新建一个 Shader 描述对象，而渐变分支在
 * 容器转场的每一帧都会被走到。Shader 本身由绘制层缓存，但 Kotlin 侧的 Brush 对象
 * 与颜色数组是逐帧新建的，在高刷设备上会直接被计入帧预算。
 *
 * 缓存键取「颜色列表内容 + 画布尺寸」：背景色变化或旋转导致尺寸变化时自然失效，
 * 其余情况复用同一个 Brush。绘制只发生在 UI 线程，因此用普通 var 即可。
 */
private var gradientCacheColors: List<androidx.compose.ui.graphics.Color>? = null
private var gradientCacheWidth = 0f
private var gradientCacheHeight = 0f
private var gradientCacheBrush: androidx.compose.ui.graphics.Brush? = null

internal fun linearGradientCached(
    colors: List<androidx.compose.ui.graphics.Color>,
    size: androidx.compose.ui.geometry.Size
): androidx.compose.ui.graphics.Brush {
    val cached = gradientCacheBrush
    if (cached != null &&
        colors === gradientCacheColors &&
        size.width == gradientCacheWidth &&
        size.height == gradientCacheHeight
    ) {
        return cached
    }
    val brush = androidx.compose.ui.graphics.Brush.linearGradient(
        colors = colors,
        start = androidx.compose.ui.geometry.Offset.Zero,
        end = androidx.compose.ui.geometry.Offset(size.width, size.height)
    )
    gradientCacheColors = colors
    gradientCacheWidth = size.width
    gradientCacheHeight = size.height
    gradientCacheBrush = brush
    return brush
}
