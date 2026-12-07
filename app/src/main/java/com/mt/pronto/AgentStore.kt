package com.mt.pronto

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import com.mt.pronto.data.db.AppDatabase
import com.mt.pronto.data.repository.MemoryRepository
import com.mt.pronto.data.repository.SessionRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * agentdai 自带的数据存储：以 JSON 文件持久化「对话会话」与「记忆」（替代原日记数据库）。
 * 不依赖任何外部数据库框架，全部存放在应用私有 files 目录下。
 */
class AgentStore(private val context: Context) {

    private val rootDir: File by lazy {
        File(context.filesDir, "agentdai").also { it.mkdirs() }
    }
    private val sessionsDir: File by lazy { File(rootDir, "sessions").also { it.mkdirs() } }
    private val memoriesDir: File by lazy { File(rootDir, "memories").also { it.mkdirs() } }
    private val imagesDir: File by lazy { File(rootDir, "images").also { it.mkdirs() } }
    private val thumbsDir: File by lazy { File(rootDir, "thumbs").also { it.mkdirs() } }
    private val draftsDir: File by lazy { File(rootDir, "drafts").also { it.mkdirs() } }
    private val chatImagesDir: File by lazy { File(rootDir, "chat").also { it.mkdirs() } }
    private val metaFile: File get() = File(rootDir, "meta.json")
    private val nextId = AtomicLong(loadNextId())

    private fun loadNextId(): Long =
        runCatching { JSONObject(metaFile.readText()).optLong("nextId", 1L) }.getOrDefault(1L)

    private fun saveNextId() =
        runCatching { metaFile.writeText(JSONObject().put("nextId", nextId.get()).toString()) }

    private fun newId(): Long {
        val id = nextId.getAndIncrement()
        saveNextId()
        return id
    }

    // ── Room 数据层（记忆与会话已迁入数据库）──
    private val database: AppDatabase get() = AppDatabase.get(context)
    private val memories: MemoryRepository by lazy { MemoryRepository(database.memoryDao()) }
    private val sessionsRepo: SessionRepository by lazy {
        SessionRepository(database.sessionDao(), database.messageDao())
    }

    /**
     * 旧同步签名 → suspend 仓储的桥接。
     * 过渡期使用：阶段 C 起由 ViewModel 订阅 Flow，届时本类整体移除。
     */
    private fun <T> runIo(block: suspend () -> T): T = runBlocking(Dispatchers.IO) { block() }

    companion object {
        @Volatile
        private var INSTANCE: AgentStore? = null

        /**
         * 全局单例：多个实例各自 loadNextId() 会产出重复 id，
         * 导致记忆/会话文件被覆盖或列表 key 冲突崩溃，因此统一入口。
         */
        fun get(context: Context): AgentStore =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: AgentStore(context.applicationContext).also { INSTANCE = it }
            }
    }

    // ── 对话会话 ──

    private fun sessionFile(id: Long) = File(sessionsDir, "$id.json")

    fun createSession(title: String): Long = runIo { sessionsRepo.create(title) }

    fun appendMessage(
        sessionId: Long,
        role: String,
        content: String,
        sortOrder: Int,
        images: List<String> = emptyList()
    ) = runIo { sessionsRepo.appendMessage(sessionId, role, content, sortOrder, images) }

    fun getSessions(): List<ChatSession> = runIo { sessionsRepo.all() }

    fun getMessageCount(sessionId: Long): Int = runIo { sessionsRepo.messageCount(sessionId) }

    fun getMessages(sessionId: Long): List<ChatMessageRecord> =
        runIo { sessionsRepo.messages(sessionId) }

    fun deleteSession(sessionId: Long) = runIo { sessionsRepo.delete(sessionId) }

    /** 重命名会话（保留消息与时间，仅改标题）。 */
    fun renameSession(sessionId: Long, title: String) =
        runIo { sessionsRepo.rename(sessionId, title) }

    /** 跨类型搜索会话：标题或任意一条消息正文命中即可。 */
    fun searchSessions(keyword: String): List<ChatSession> = runIo { sessionsRepo.search(keyword) }

    // ── 记忆（替代日记）──

    fun saveMemory(
        title: String,
        content: String,
        images: List<String> = emptyList(),
        source: String = "manual",
        links: List<String> = emptyList()
    ): Long = runIo {
        val id = memories.nextId()
        val now = System.currentTimeMillis()
        // 草稿图片正式归档到 images/<memoryId>_<index>.jpg
        val committed = commitDraftImages(images, id)
        memories.save(
            AgentMemory(
                id = id,
                title = title,
                content = content,
                createdAt = now,
                updatedAt = now,
                images = committed,
                source = source,
                links = links
            )
        )
        id
    }

    /**
     * 保存一条「分享图片」记忆：图片与缩略图已由调用方暂存落盘，
     * 这里负责移入正式目录并记录元信息（来源 / 缩略图 / 内容指纹）。
     * @param stagedImages 原图暂存路径（移入 images/<id>_<i>.jpg）
     * @param stagedThumbnails 缩略图暂存路径（移入 thumbs/<id>_<i>.jpg）
     * @param imageHashes 每张图的内容 SHA-256，用于后续去重
     */
    fun saveSharedMemory(
        title: String,
        content: String,
        stagedImages: List<String>,
        stagedThumbnails: List<String>,
        imageHashes: List<String>,
        links: List<String> = emptyList()
    ): Long = runIo {
        val id = memories.nextId()
        val now = System.currentTimeMillis()
        val committed = commitDraftImages(stagedImages, id)
        val thumbs = stagedThumbnails.mapIndexedNotNull { i, path ->
            runCatching {
                val src = File(path)
                if (!src.exists()) return@mapIndexedNotNull null
                val dst = File(thumbsDir, "${id}_$i.jpg")
                src.copyTo(dst, overwrite = true)
                src.delete()
                dst.absolutePath
            }.getOrNull()
        }
        memories.save(
            AgentMemory(
                id = id,
                title = title,
                content = content,
                createdAt = now,
                updatedAt = now,
                images = committed,
                source = "shared",
                thumbnailPath = thumbs.firstOrNull(),
                imageHashes = imageHashes,
                links = links
            )
        )
        id
    }

    /** 按图片内容指纹查重：命中返回已存在的那条记忆。 */
    fun findMemoryByImageHash(hash: String): AgentMemory? =
        runIo { memories.byImageHash(hash) }

    /** 按来源链接查重：同一链接已归档过则直接复用，避免重复下载与重复记忆。 */
    fun findMemoryByLink(link: String): AgentMemory? =
        runIo { memories.byLink(link) }

    fun getMemory(id: Long): AgentMemory? = runIo { memories.byId(id) }

    fun getMemories(): List<AgentMemory> = runIo { memories.all() }

    fun deleteMemory(id: Long) = runIo {
        memories.delete(id)
        deleteImagesOf(id)
        (thumbsDir.listFiles() ?: emptyArray())
            .filter { it.name.startsWith("${id}_") }
            .forEach { runCatching { it.delete() } }
    }

    /** 更新记忆的标题与正文（图片、来源、指纹、链接保持不变）。 */
    fun updateMemory(id: Long, title: String, content: String) =
        runIo { memories.update(id, title, content) }

    /** 搜索记忆：标题或正文命中即可。 */
    fun searchMemories(keyword: String): List<AgentMemory> =
        runIo { memories.search(keyword) }

    /* ── 记忆图片 ── */

    /** 单张图片最大字节（超出则拒绝，避免占用过大存储）。 */
    val maxImageBytes: Long get() = MAX_IMAGE_BYTES

    /**
     * 导入一张相册图片：解码并按最长边 ≤ 1600px 采样压缩后写入草稿目录。
     * @return 草稿文件绝对路径；失败（过大 / 无法解码 / IO 异常）返回 null。
     */
    fun importPickedImage(uri: Uri): String? = runCatching {
        val size = querySize(uri)
        if (size != null && size > MAX_IMAGE_BYTES) return null

        context.contentResolver.openInputStream(uri)?.use { input ->
            val raw = input.readBytes()
            if (raw.size > MAX_IMAGE_BYTES) return null

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, MAX_IMAGE_EDGE)
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bitmap = BitmapFactory.decodeByteArray(raw, 0, raw.size, opts) ?: return null

            val draft = File(draftsDir, "draft_${System.currentTimeMillis()}_${raw.size}.jpg")
            draft.outputStream().use { out ->
                val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
                if (!ok) return null
            }
            bitmap.recycle()
            draft.absolutePath
        }
    }.getOrNull()

    /** 草稿图片归档到正式目录（按 memoryId 命名，便于整条删除时清理）。 */
    private fun commitDraftImages(paths: List<String>, memoryId: Long): List<String> =
        paths.mapIndexedNotNull { index, path ->
            runCatching {
                val src = File(path)
                if (!src.exists()) return@mapIndexedNotNull null
                val dst = File(imagesDir, "${memoryId}_$index.jpg")
                src.copyTo(dst, overwrite = true)
                src.delete()
                dst.absolutePath
            }.getOrNull()
        }

    /** 放弃编辑时清理草稿图片。 */
    fun discardDraftImages(paths: List<String>) {
        paths.forEach { runCatching { File(it).delete() } }
    }

    private fun deleteImagesOf(memoryId: Long) {
        (imagesDir.listFiles() ?: emptyArray())
            .filter { it.name.startsWith("${memoryId}_") }
            .forEach { runCatching { it.delete() } }
    }

    /* ── 对话图片 ── */

    /** 读取 URI 的 mime 与字节大小，用于发送前的格式/大小校验。 */
    fun probeChatImage(uri: Uri): Pair<String?, Long> {
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        val size = querySize(uri) ?: runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.available().toLong() }
        }.getOrNull() ?: -1L
        return mime to size
    }

    /**
     * 导入一张对话图片：原样拷贝字节到 chat 目录（保留 png 透明通道与 gif/webp 动画）。
     * 大小与格式由调用方先用 [probeChatImage] 校验。
     */
    fun importChatImage(uri: Uri, ext: String): String? = runCatching {
        val safeExt = ext.takeIf { it.isNotBlank() } ?: "jpg"
        val file = File(chatImagesDir, "msg_${System.currentTimeMillis()}_${(0..9999).random()}.$safeExt")
        context.contentResolver.openInputStream(uri)?.use { input ->
            file.outputStream().use { out -> input.copyTo(out) }
        } ?: return null
        file.absolutePath
    }.getOrNull()

    private fun querySize(uri: Uri): Long? = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.SIZE)
            if (idx >= 0 && c.moveToFirst()) c.getLong(idx) else null
        }
    }.getOrNull()

    private fun computeInSampleSize(width: Int, height: Int, maxEdge: Int): Int {
        var sample = 1
        var max = maxOf(width, height)
        while (max > maxEdge) {
            max /= 2
            sample *= 2
        }
        return sample
    }
}

/**
 * 一条保存的记忆：实体即领域模型（与澎湃记 OrderEntity 思路一致），
 * 直接复用 Room 的 MemoryEntity，避免双份模型与映射代码。
 * source：manual（手动新建）/ chat（对话保存）/ shared（系统分享归档）/ agent（Agent 保存）。
 */
typealias AgentMemory = com.mt.pronto.data.db.MemoryEntity

/** 记忆图片限制：最多 6 张、单张 ≤ 8MB、最长边压缩到 1600px。 */
const val MAX_MEMORY_IMAGES = 6
const val MAX_IMAGE_BYTES = 8L * 1024 * 1024
const val MAX_IMAGE_EDGE = 1600

/** 对话图片限制：单次最多 9 张、单张 ≤ 5MB、仅常见格式。 */
const val MAX_CHAT_IMAGES = 9
const val MAX_CHAT_IMAGE_BYTES = 5L * 1024 * 1024
val ALLOWED_CHAT_IMAGE_MIME = setOf(
    "image/png",
    "image/jpeg",
    "image/jpg",
    "image/gif",
    "image/webp"
)
