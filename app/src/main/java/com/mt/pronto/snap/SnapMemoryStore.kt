package com.mt.pronto.snap

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * 识记本地存储：全部数据存放在应用私有目录 `filesDir/snaps/`，
 * 不依赖任何外部数据库，也不做任何网络上传。
 *
 *  - memories/<id>.json  一条识记的结构化内容
 *  - images/<id>.jpg     识记附带的截图（手动识记无截图时为空）
 */
class SnapMemoryStore private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val rootDir: File by lazy { File(appContext.filesDir, "snaps").also { it.mkdirs() } }
    private val memoriesDir: File by lazy { File(rootDir, "memories").also { it.mkdirs() } }
    private val imagesDir: File by lazy { File(rootDir, "images").also { it.mkdirs() } }

    private val nextId = java.util.concurrent.atomic.AtomicLong(scanMaxId() + 1)

    // ── Room 数据层（识记已迁入数据库，图片文件仍在本目录）──
    private val snaps: com.mt.pronto.data.repository.SnapRepository by lazy {
        com.mt.pronto.data.repository.SnapRepository(
            com.mt.pronto.data.db.AppDatabase.get(appContext).snapDao()
        )
    }

    /** 旧同步签名 → suspend 仓储的桥接（阶段 C 后由 ViewModel 订阅 Flow 取代）。 */
    private fun <T> runIo(block: suspend () -> T): T =
        kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) { block() }

    private fun scanMaxId(): Long =
        (memoriesDir.listFiles() ?: emptyArray())
            .filter { it.name.endsWith(".json") }
            .mapNotNull { it.name.removeSuffix(".json").toLongOrNull() }
            .maxOrNull() ?: 0L

    // ── 写入 ──

    /** 保存一条新识记，返回入库 id。 */
    fun save(memory: SnapMemory): Long = runIo { snaps.save(memory) }

    /** 更新已有识记（分类 / 标签等）。 */
    fun update(memory: SnapMemory) = runIo { snaps.update(memory) }

    // ── 读取 ──

    fun all(): List<SnapMemory> = runIo { snaps.all() }

    /** 关键词检索：标题 / 正文 / 标签 / 来源应用名 全部命中。 */
    fun search(keyword: String, category: SnapCategory?, tag: String?): List<SnapMemory> =
        runIo { snaps.search(keyword, category?.name, tag) }

    /** 出现过的来源应用（包名 + 展示名），供过滤设置使用。 */
    fun recentSources(limit: Int = 30): List<Pair<String, String>> =
        runIo { snaps.recentSources(limit) }

    /** 全部标签及出现次数（降序）。 */
    fun tagCounts(): List<Pair<String, Int>> = runIo { snaps.tagCounts() }

    fun count(): Int = runIo { snaps.count() }

    /** 识记库占用空间（结构 JSON + 截图图片），供设置页展示。 */
    fun storageBytes(): Long {
        fun sizeOf(dir: File): Long =
            (dir.listFiles() ?: emptyArray()).sumOf { if (it.isFile) it.length() else 0L }
        return sizeOf(memoriesDir) + sizeOf(imagesDir)
    }

    /** 按保留策略清理：超过保留天数或超出条数上限的最旧识记（含其截图）。 */
    fun trim() {
        val days = SnapPrefs.retentionDays(appContext)
        val max = SnapPrefs.maxEntries(appContext)
        if (days <= 0 && max <= 0) return

        var list = all() // 已按 capturedAt 倒序（最新在前）
        if (days > 0) {
            val cutoff = System.currentTimeMillis() - days * 86_400_000L
            val expired = list.filter { it.capturedAt < cutoff }
            expired.forEach { delete(it.id) }
            list = list.filter { it.capturedAt >= cutoff }
        }
        if (max > 0 && list.size > max) {
            list.drop(max).forEach { delete(it.id) } // 尾部即最旧
        }
    }

    // ── 删除 ──

    fun delete(id: Long) = runIo {
        snaps.delete(id)
        // 数据库只管元数据，截图文件仍需同步清理
        imagesDir.listFiles()?.forEach { if (it.name.startsWith("${id}_")) it.delete() }
    }

    /** 清空全部识记与截图。 */
    fun clearAll() = runIo {
        snaps.clear()
        (imagesDir.listFiles() ?: emptyArray()).forEach { it.delete() }
    }

    // ── 截图管理 ──

    /** 把 takeScreenshot 得到的位图压缩落盘，返回本地路径。 */
    fun saveBitmap(bitmap: Bitmap, id: Long): String? = runCatching {
        val scaled = downscale(bitmap)
        val file = imagesDir.resolve("${id}_shot.jpg")
        FileOutputStream(file).use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
        }
        if (scaled != bitmap) scaled.recycle()
        file.absolutePath
    }.getOrNull()

    /** 把系统截图（MediaStore Uri）拷入应用私有目录。 */
    fun importImage(uri: Uri, id: Long): String? = runCatching {
        val file = imagesDir.resolve("${id}_shot.jpg")
        appContext.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(file).use { out -> input.copyTo(out) }
        } ?: return null
        file.absolutePath
    }.getOrNull()

    private fun downscale(bitmap: Bitmap): Bitmap {
        val maxEdge = 1440
        val w = bitmap.width
        val h = bitmap.height
        if (maxOf(w, h) <= maxEdge) return bitmap
        val scale = maxEdge.toFloat() / maxOf(w, h)
        return Bitmap.createScaledBitmap(
            bitmap,
            (w * scale).toInt().coerceAtLeast(1),
            (h * scale).toInt().coerceAtLeast(1),
            true
        )
    }

    // ── 序列化 ──

    private fun encode(m: SnapMemory): JSONObject = JSONObject().apply {
        put("id", m.id)
        put("title", m.title)
        put("summary", m.summary)
        put("content", m.content)
        put("category", m.category.name)
        put("tags", JSONArray().apply { m.tags.forEach { put(it) } })
        put("sourcePackage", m.sourcePackage)
        put("sourceLabel", m.sourceLabel)
        put("screenTitle", m.screenTitle)
        put("capturedAt", m.capturedAt)
        put("imagePath", m.imagePath ?: "")
        put("trigger", m.trigger)
        put(
            "elements",
            JSONArray().apply {
                m.elements.forEach { e ->
                    put(
                        JSONObject().apply {
                            put("text", e.text)
                            put("type", e.type)
                            put("clickable", e.clickable)
                            put("bounds", e.bounds)
                        }
                    )
                }
            }
        )
    }

    private fun decode(file: File): SnapMemory? = runCatching {
        val o = JSONObject(file.readText())
        val elements = mutableListOf<SnapElement>()
        val arr = o.optJSONArray("elements")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val e = arr.getJSONObject(i)
                elements.add(
                    SnapElement(
                        text = e.optString("text"),
                        type = e.optString("type"),
                        clickable = e.optBoolean("clickable"),
                        bounds = e.optString("bounds")
                    )
                )
            }
        }
        val tags = mutableListOf<String>()
        o.optJSONArray("tags")?.let { t ->
            for (i in 0 until t.length()) tags.add(t.optString(i))
        }
        val image = o.optString("imagePath")
        SnapMemory(
            id = o.optLong("id"),
            title = o.optString("title"),
            summary = o.optString("summary"),
            content = o.optString("content"),
            category = runCatching {
                SnapCategory.valueOf(o.optString("category"))
            }.getOrDefault(SnapCategory.OTHER),
            tags = tags,
            sourcePackage = o.optString("sourcePackage"),
            sourceLabel = o.optString("sourceLabel"),
            screenTitle = o.optString("screenTitle"),
            capturedAt = o.optLong("capturedAt"),
            imagePath = image.takeIf { it.isNotBlank() && File(it).exists() },
            elements = elements,
            trigger = o.optString("trigger").ifBlank { "manual" }
        )
    }.getOrNull()

    companion object {
        @Volatile
        private var INSTANCE: SnapMemoryStore? = null

        fun get(context: Context): SnapMemoryStore =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: SnapMemoryStore(context).also { INSTANCE = it }
            }
    }
}
