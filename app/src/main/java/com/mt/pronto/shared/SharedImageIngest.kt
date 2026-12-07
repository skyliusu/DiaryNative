package com.mt.pronto.shared

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.mt.pronto.ALLOWED_CHAT_IMAGE_MIME
import com.mt.pronto.AgentStore
import com.mt.pronto.MAX_IMAGE_BYTES
import com.mt.pronto.MAX_IMAGE_EDGE
import com.mt.pronto.data.db.AppDatabase
import com.mt.pronto.data.db.MemoryEntity
import kotlinx.coroutines.runBlocking
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 「分享内容 → 记忆」归档模块（本地图片 / 图片链接 / 纯文本统一入口）。
 *
 * 流程：
 *  1. 接收与校验 —— 可读性 / MIME / 大小上限 / 可解码性，权限异常单独分类；
 *  2. 内容去重 —— 图片按 SHA-256 指纹、链接按 URL 查重，重复不重复保存；
 *  3. 空间预检 —— 剩余空间不足时明确拒绝，不写一半；
 *  4. 归档保存 —— 原图压缩 + 缩略图 + 元信息（来源 / 时间 / 指纹 / 缩略图 / 链接）
 *     合成**一条**记忆；纯文本或无图可存时也会保存文本记忆，**保证分享内容不丢**；
 *  5. 状态反馈 —— [Outcome] 汇总保存 / 重复 / 失败明细，[summarize] 生成用户可读提示。
 *
 * 所有 IO 由调用方在后台线程发起；模块本身无状态。
 */
object SharedImageIngest {

    /** 写入完成后设备至少要保留的剩余空间。 */
    private const val MIN_FREE_BYTES: Long = 32L * 1024 * 1024

    /** 缩略图最长边。 */
    private const val THUMB_EDGE = 256

    /** 单次分享最多尝试下载的链接数，避免恶意长文拖住处理。 */
    private const val MAX_LINK_DOWNLOADS = 4

    data class Outcome(
        val savedMemoryId: Long = 0L,
        val savedCount: Int = 0,
        val duplicateCount: Int = 0,
        val rejected: List<String> = emptyList(),
        val savedTitle: String = "",
        /** 仅记录了链接（非图片或下载失败但链接已保留）的数量。 */
        val savedLinks: Int = 0,
        /** 是否只保存了文本 / 链接（没有任何图片落盘）。 */
        val textOnly: Boolean = false
    ) {
        val hasMemory: Boolean get() = savedMemoryId > 0L
    }

    fun ingest(context: Context, uris: List<Uri>): Outcome =
        ingest(context, uris.map { it.toString() }, "", emptyList())

    /** 统一入口：本地图片 Uri 字符串 + 分享文本 + 文本中解析出的链接。 */
    fun ingest(
        context: Context,
        uris: List<String>,
        text: String,
        links: List<String>
    ): Outcome {
        if (uris.isEmpty() && text.isBlank() && links.isEmpty()) return Outcome()
        val appContext = context.applicationContext
        val store = AgentStore.get(appContext)
        val resolver = appContext.contentResolver
        val now = System.currentTimeMillis()

        val stagedImages = mutableListOf<String>()
        val stagedThumbs = mutableListOf<String>()
        val hashes = mutableListOf<String>()
        val metaLines = mutableListOf<String>()
        var duplicate = 0
        var savedLinks = 0
        val rejected = mutableListOf<String>()
        val keptLinks = mutableListOf<String>()

        /** 对一份图片字节做统一校验、去重与暂存。返回 true 表示已暂存。 */
        fun stage(label: String, raw: ByteArray, mime: String, link: String?): Boolean {
            if (raw.isEmpty()) {
                rejected.add("$label：内容为空")
                return false
            }
            if (raw.size > MAX_IMAGE_BYTES) {
                rejected.add("$label：超过 ${MAX_IMAGE_BYTES / 1024 / 1024}MB 上限")
                return false
            }
            if (mime.isNotBlank() && mime !in ALLOWED_CHAT_IMAGE_MIME) {
                rejected.add("$label：格式不支持（$mime）")
                return false
            }
            val hash = sha256(raw)
            store.findMemoryByImageHash(hash)?.let {
                duplicate++
                metaLines.add("$label：与记忆 #${it.id} 重复，已跳过")
                return false
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                rejected.add("$label：不是有效的图片数据")
                return false
            }
            val freeBytes = appContext.filesDir.usableSpace
            if (freeBytes < raw.size.toLong() + MIN_FREE_BYTES) {
                rejected.add("$label：存储空间不足（剩余 ${freeBytes / 1024 / 1024}MB）")
                return false
            }
            val staged = writeStaged(appContext, raw, MAX_IMAGE_EDGE, 88)
            if (staged == null) {
                rejected.add("$label：图片处理失败")
                return false
            }
            stagedImages.add(staged)
            writeStaged(appContext, raw, THUMB_EDGE, 80)?.let { stagedThumbs.add(it) }
            hashes.add(hash)
            metaLines.add("$label：指纹 ${hash.take(12)}" + (if (link != null) "，来自链接" else ""))
            return true
        }

        // ── 1. 本地图片（content:// 等）──
        uris.forEachIndexed { index, uriString ->
            val label = "第 ${index + 1} 张图片"
            val uri = Uri.parse(uriString)
            val raw = try {
                resolver.openInputStream(uri)?.use { it.readBytes() }
            } catch (e: SecurityException) {
                rejected.add("$label：没有读取权限，请重新分享或授予权限")
                return@forEachIndexed
            } catch (e: Exception) {
                rejected.add("$label：读取失败（${e.localizedMessage ?: "未知错误"}）")
                return@forEachIndexed
            }
            if (raw == null) {
                rejected.add("$label：无法读取（可能已被来源应用回收）")
                return@forEachIndexed
            }
            val mime = runCatching { resolver.getType(uri) }.getOrNull()?.lowercase().orEmpty()
            stage(label, raw, mime, null)
        }

        // ── 2. 文本中的链接：图片下载归档，非图片保留为链接 ──
        links.take(MAX_LINK_DOWNLOADS).forEachIndexed { index, link ->
            val label = "链接 ${index + 1}"
            store.findMemoryByLink(link)?.let {
                duplicate++
                metaLines.add("$label：已保存于记忆 #${it.id}，未重复下载")
                return@forEachIndexed
            }
            when (val result = ShareLinkFetcher.fetch(link)) {
                is ShareLinkFetcher.FetchResult.Success -> {
                    if (stage(label, result.bytes, result.mime, link)) keptLinks.add(link)
                }
                is ShareLinkFetcher.FetchResult.NotImage -> {
                    keptLinks.add(link)
                    savedLinks++
                    metaLines.add("$label：非图片内容（${result.contentType}），已保留链接")
                }
                is ShareLinkFetcher.FetchResult.Failure -> {
                    keptLinks.add(link)
                    savedLinks++
                    rejected.add("$label 下载失败：${result.reason}（链接已保留）")
                }
            }
        }
        if (links.size > MAX_LINK_DOWNLOADS) {
            links.drop(MAX_LINK_DOWNLOADS).forEach { keptLinks.add(it) }
            savedLinks += links.size - MAX_LINK_DOWNLOADS
            metaLines.add("其余 ${links.size - MAX_LINK_DOWNLOADS} 个链接仅保留地址，未下载")
        }

        val hasContent = stagedImages.isNotEmpty() || text.isNotBlank() || keptLinks.isNotEmpty()
        if (!hasContent) {
            (stagedImages + stagedThumbs).forEach { runCatching { File(it).delete() } }
            return Outcome(duplicateCount = duplicate, rejected = rejected)
        }

        // ── 3. 合成一条记忆（元信息写入正文，供搜索与 Agent 检索） ──
        val textOnly = stagedImages.isEmpty()
        val titlePrefix = when {
            !textOnly -> "分享图片"
            keptLinks.isNotEmpty() -> "分享链接"
            else -> "分享内容"
        }
        val title = titlePrefix + " · " +
            SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(now))
        val fullTime = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(now))
        val content = buildString {
            if (text.isNotBlank()) append(text.trim()).append("\n\n")
            append("来源：系统分享\n")
            append("接收时间：").append(fullTime).append('\n')
            append("图片：").append(stagedImages.size).append(" 张")
            if (keptLinks.isNotEmpty()) append("；链接：").append(keptLinks.size).append(" 个")
            append('\n')
            stagedThumbs.forEachIndexed { i, p ->
                append("缩略图 ").append(i + 1).append("：").append(File(p).name).append('\n')
            }
            if (keptLinks.isNotEmpty()) {
                append("链接清单：\n")
                keptLinks.forEach { append("- ").append(it).append('\n') }
            }
            metaLines.forEach { append(it).append('\n') }
            if (duplicate > 0) append("另有 $duplicate 项此前已保存，已跳过\n")
            if (rejected.isNotEmpty()) {
                append("异常记录：\n")
                rejected.forEach { append("- ").append(it).append('\n') }
            }
        }.trim()

        val id = runCatching {
            if (textOnly) {
                store.saveMemory(
                    title = title,
                    content = content,
                    source = "shared",
                    links = keptLinks
                )
            } else {
                store.saveSharedMemory(
                    title = title,
                    content = content,
                    stagedImages = stagedImages,
                    stagedThumbnails = stagedThumbs,
                    imageHashes = hashes,
                    links = keptLinks
                )
            }
        }.getOrElse { e ->
            (stagedImages + stagedThumbs).forEach { p -> runCatching { File(p).delete() } }
            return Outcome(
                duplicateCount = duplicate,
                rejected = rejected + "保存失败：${e.message ?: "存储写入异常，请检查剩余空间"}"
            )
        }

        // 同步写入 Room：新记忆列表 / 提醒 / 对话上下文都以 Room 为数据源。
        // 分享处理由前台服务在后台线程执行，这里用 runBlocking 确保写入完成后再返回结果。
        runCatching {
            val legacy = store.getMemory(id)
            if (legacy != null) {
                val dao = AppDatabase.get(appContext).memoryDao()
                runBlocking {
                    dao.insert(
                        MemoryEntity(
                            id = dao.nextId(),
                            title = legacy.title,
                            content = legacy.content,
                            createdAt = legacy.createdAt,
                            updatedAt = legacy.updatedAt,
                            images = legacy.images,
                            source = "shared",
                            imageHashes = legacy.imageHashes,
                            links = legacy.links,
                            category = "note"
                        )
                    )
                }
            }
        }

        return Outcome(
            savedMemoryId = id,
            savedCount = stagedImages.size,
            duplicateCount = duplicate,
            rejected = rejected,
            savedTitle = title,
            savedLinks = savedLinks,
            textOnly = textOnly
        )
    }

    /** 把归档结果转成一句给用户看的状态提示。 */
    fun summarize(outcome: Outcome): String {
        val parts = mutableListOf<String>()
        if (outcome.savedCount > 0) parts.add("已保存 ${outcome.savedCount} 张分享图片到记忆")
        if (outcome.textOnly && outcome.hasMemory) parts.add("已保存分享内容到记忆")
        if (outcome.savedLinks > 0 && !outcome.textOnly) {
            parts.add("记录 ${outcome.savedLinks} 个链接")
        }
        if (outcome.duplicateCount > 0) parts.add("${outcome.duplicateCount} 项此前已保存，已跳过")
        if (outcome.rejected.isNotEmpty()) {
            parts.add("${outcome.rejected.size} 项异常（${outcome.rejected.first()}）")
        }
        if (parts.isEmpty()) return "没有可保存的分享内容"
        return parts.joinToString("；")
    }

    /* ── 内部工具 ── */

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    /** 解码并压缩为 JPEG 暂存到 cache 目录（保存成功后由 AgentStore 移入正式目录）。 */
    private fun writeStaged(context: Context, raw: ByteArray, maxEdge: Int, quality: Int): String? =
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            var sample = 1
            var max = maxOf(bounds.outWidth, bounds.outHeight)
            while (max > maxEdge) {
                max /= 2
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bitmap = BitmapFactory.decodeByteArray(raw, 0, raw.size, opts)
                ?: return@runCatching null
            val dir = File(context.cacheDir, "shared_staging").also { it.mkdirs() }
            val file = File(dir, "staged_${System.currentTimeMillis()}_${(0..9999).random()}_$maxEdge.jpg")
            file.outputStream().use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) {
                    bitmap.recycle()
                    return@runCatching null
                }
            }
            bitmap.recycle()
            file.absolutePath
        }.getOrNull()
}
