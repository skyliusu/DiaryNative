package com.mt.pronto.data.bridge

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.room.withTransaction
import com.mt.pronto.core.AppContainer
import com.mt.pronto.data.db.Converters
import com.mt.pronto.data.db.GroupEntity
import com.mt.pronto.data.db.MemoryEntity
import com.mt.pronto.data.db.MessageEntity
import com.mt.pronto.data.db.SessionEntity
import com.mt.pronto.data.db.SnapEntity
import com.mt.pronto.notification.ReminderScheduler
import com.mt.pronto.snap.SnapCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.json.JSONObject
import java.io.File

/**
 * P2-7 跨进程命令消费端（正式版 = Room 的唯一写入者）。
 *
 * 数据流：
 * ```
 * app-rs（Rust UI）写 files/command_queue.json
 *   → CommandBridgeProvider（com.diary.app.rs.commands，签名级只读）
 *   → 本类：query 取命令 → 单事务落 Room → call("ack") 删除
 * ```
 *
 * 幂等：ack 之前崩溃会重放，所以每条 `requestId` 都记进 SharedPreferences，
 * 重放时跳过但照样 ack。失败的命令**不 ack**，留在队列里等下一轮。
 *
 * 协议见 `docs/rust/P2-write-ownership.md` §5.1。
 */
class RustCommandClient(
    private val context: Context,
    private val container: AppContainer,
) {

    /** 一轮消费的结果，给日志 / 探针用。 */
    data class Report(
        val fetched: Int = 0,
        val applied: Int = 0,
        val skipped: Int = 0,
        val failed: Int = 0,
        val remaining: Int = -1,
        val error: String? = null,
    ) {
        val ok: Boolean get() = error == null && failed == 0
    }

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val applyMutex = Mutex()
    private val converters = Converters()

    suspend fun pullAndApply(limit: Int = DEFAULT_LIMIT): Report = withContext(Dispatchers.IO) {
        applyMutex.withLock {
            var totalFetched = 0
            var totalApplied = 0
            var totalSkipped = 0
            var totalFailed = 0
            var lastRemaining = -1
            for (batch in 0 until MAX_BATCHES) {
                val single = pullAndApplySingleBatch(limit)
                if (single.error != null) {
                    return@withLock if (batch == 0) {
                        single
                    } else {
                        Report(
                            fetched = totalFetched,
                            applied = totalApplied,
                            skipped = totalSkipped,
                            failed = totalFailed,
                            remaining = lastRemaining,
                            error = single.error,
                        )
                    }
                }
                totalFetched += single.fetched
                totalApplied += single.applied
                totalSkipped += single.skipped
                totalFailed += single.failed
                lastRemaining = single.remaining
                if (single.fetched == 0 || single.remaining <= 0 || single.failed > 0) {
                    break
                }
            }
            Report(
                fetched = totalFetched,
                applied = totalApplied,
                skipped = totalSkipped,
                failed = totalFailed,
                remaining = lastRemaining,
            )
        }
    }

    private suspend fun pullAndApplySingleBatch(limit: Int): Report {
        val fetched = fetch(limit) ?: return Report(error = "provider-unavailable")
        if (fetched.commands.isEmpty()) {
            return Report(fetched = 0, remaining = fetched.pending)
        }
        val db = container.database
        val memoryDao = db.memoryDao()
        val groupDao = db.groupDao()
        val sessionDao = db.sessionDao()
        val messageDao = db.messageDao()
        val snapDao = db.snapDao()
        val applied = ArrayList<String>(fetched.commands.size)
        var skipped = 0
        var failed = 0
        val reminders = ArrayList<Long>()

        try {
            db.withTransaction {
                for (command in fetched.commands) {
                    val requestId = command.optString("requestId")
                    if (requestId.isEmpty()) {
                        failed++ // 没有幂等键的命令无法安全重放，直接留队列
                        continue
                    }
                    if (prefs.getBoolean("applied:$requestId", false)) {
                        skipped++
                        applied += requestId
                        continue
                    }
                    val handled = try {
                        applyOne(command, memoryDao, groupDao, sessionDao, messageDao, snapDao, reminders)
                    } catch (e: Exception) {
                        Log.w(TAG, "apply $requestId (${command.optString("kind")}) failed: $e")
                        false
                    }
                    if (handled) {
                        prefs.edit().putBoolean("applied:$requestId", true).apply()
                        applied += requestId
                    } else {
                        failed++
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "transaction failed: $e")
            return Report(
                fetched = fetched.commands.size,
                applied = applied.size - skipped,
                skipped = skipped,
                failed = failed,
                remaining = fetched.pending,
                error = e.javaClass.simpleName,
            )
        }

        // 提醒要出事务再排（AlarmManager 与数据库事务无关）
        reminders.distinct().forEach { id -> rescheduleReminder(id) }

        val remaining = if (applied.isEmpty()) fetched.pending else ack(fetched.commands, applied)
        if (applied.isNotEmpty()) {
            Log.i(TAG, "applied=${applied.size} skipped=$skipped failed=$failed remaining=$remaining")
        }
        return Report(
            fetched = fetched.commands.size,
            applied = applied.size - skipped,
            skipped = skipped,
            failed = failed,
            remaining = remaining,
        )
    }

    // ── 单条命令 → DAO ──

    private suspend fun applyOne(
        command: JSONObject,
        memoryDao: com.mt.pronto.data.db.MemoryDao,
        groupDao: com.mt.pronto.data.db.GroupDao,
        sessionDao: com.mt.pronto.data.db.SessionDao,
        messageDao: com.mt.pronto.data.db.MessageDao,
        snapDao: com.mt.pronto.data.db.SnapDao,
        reminders: MutableList<Long>,
    ): Boolean {
        val kind = command.optString("kind")
        val now = System.currentTimeMillis()
        return when (kind) {
            KIND_MEMORY_CREATE, KIND_MEMORY_UPDATE -> {
                val rawMemory = memoryOf(command.optJSONObject("memory")) ?: return false
                val migratedImages = rawMemory.images.map { importCrossPackageImage(it) }
                val migratedThumb = rawMemory.thumbnailPath
                    ?.takeIf { it.isNotBlank() }
                    ?.let { importCrossPackageImage(it) }
                    ?: migratedImages.firstOrNull()
                val memory = rawMemory.copy(
                    images = migratedImages,
                    thumbnailPath = migratedThumb,
                )
                val existing = memoryDao.byId(memory.id)
                if (existing == null) {
                    // Rust 分配的 id 可能与会话内已存在的数据撞车，撞了就换新 id
                    val id = if (memoryDao.byId(memory.id) == null) memory.id else memoryDao.nextId()
                    memoryDao.insert(memory.copy(id = id))
                } else {
                    memoryDao.update(memory)
                }
                if (memory.reminderAt > 0L) reminders += memory.id
                true
            }

            KIND_MEMORY_SOFT_DELETE -> {
                val id = command.optLong("id", -1L)
                if (id < 0L) return false
                val at = command.optLong("at", now)
                memoryDao.softDelete(id, at)
                true
            }

            KIND_MEMORY_RESTORE -> {
                val id = command.optLong("id", -1L)
                if (id < 0L) return false
                memoryDao.restore(id)
                true
            }

            KIND_MEMORY_PURGE -> {
                val id = command.optLong("id", -1L)
                if (id < 0L) return false
                memoryDao.delete(id)
                true
            }

            KIND_MEMORY_SET_REMINDER -> {
                val id = command.optLong("id", -1L)
                if (id < 0L) return false
                val patch = command.optJSONObject("reminder")
                val at = patch?.optLong("at", 0L) ?: 0L
                val lead = patch?.optInt("leadMin", 0) ?: 0
                val repeat = patch?.optInt("repeat", 0) ?: 0
                memoryDao.setReminderSchedule(id, at, lead, repeat, now)
                reminders += id
                true
            }

            KIND_GROUP_CREATE -> {
                val group = groupOf(command.optJSONObject("group")) ?: return false
                val id = if (groupDao.byId(group.id) == null) group.id else groupDao.nextId()
                groupDao.insert(group.copy(id = id))
                true
            }

            KIND_GROUP_RENAME -> {
                val id = command.optLong("id", -1L)
                val name = command.optString("name")
                if (id < 0L || name.isEmpty()) return false
                val existing = groupDao.byId(id) ?: return false
                groupDao.update(existing.copy(name = name))
                true
            }

            KIND_GROUP_DELETE -> {
                val id = command.optLong("id", -1L)
                if (id < 0L) return false
                memoryDao.all().asSequence()
                    .filter { it.groupId == id }
                    .forEach { memoryDao.setGroup(it.id, 0L, now) }
                groupDao.delete(id)
                true
            }

            KIND_SNAP_CREATE -> {
                val snapObj = command.optJSONObject("snap") ?: return false
                val requestedId = snapObj.optLong("id", 0L)
                val id = if (requestedId > 0L && snapDao.byId(requestedId) == null) {
                    requestedId
                } else {
                    snapDao.nextId()
                }
                val category = runCatching {
                    SnapCategory.valueOf(snapObj.optString("category", "OTHER"))
                }.getOrDefault(SnapCategory.OTHER)
                val tags = converters.toStringList(snapObj.optJSONArray("tags")?.toString())
                val elements = converters.toElements(snapObj.optJSONArray("elements")?.toString())
                val rawImage = snapObj.optString("imagePath", "").takeIf { it.isNotBlank() }
                val imagePath = rawImage?.let { importCrossPackageImage(it) }
                snapDao.insert(
                    SnapEntity(
                        id = id,
                        title = snapObj.optString("title", ""),
                        summary = snapObj.optString("summary", ""),
                        content = snapObj.optString("content", ""),
                        category = category,
                        tags = tags,
                        sourcePackage = snapObj.optString("sourcePackage", ""),
                        sourceLabel = snapObj.optString("sourceLabel", ""),
                        screenTitle = snapObj.optString("screenTitle", ""),
                        capturedAt = snapObj.optLong("capturedAt", now).takeIf { it > 0L } ?: now,
                        imagePath = imagePath,
                        elements = elements,
                        trigger = snapObj.optString("trigger", "manual").ifBlank { "manual" },
                    ),
                )
                true
            }

            KIND_SESSION_UPSERT -> {
                val sessionObj = command.optJSONObject("session") ?: return false
                val requestedId = sessionObj.optLong("id", 0L)
                val id = if (requestedId > 0L) requestedId else sessionDao.nextId()
                val createdAt = sessionObj.optLong("createdAt", now).takeIf { it > 0L } ?: now
                val updatedAt = sessionObj.optLong("updatedAt", createdAt).takeIf { it > 0L } ?: createdAt
                val entity = SessionEntity(
                    id = id,
                    title = sessionObj.optString("title", ""),
                    createdAt = createdAt,
                    updatedAt = updatedAt,
                )
                if (sessionDao.byId(id) == null) {
                    sessionDao.insert(entity)
                } else {
                    sessionDao.update(entity)
                    messageDao.deleteOf(id)
                }
                val msgs = sessionObj.optJSONArray("messages")
                if (msgs != null && msgs.length() > 0) {
                    val list = ArrayList<MessageEntity>(msgs.length())
                    for (i in 0 until msgs.length()) {
                        val m = msgs.optJSONObject(i) ?: continue
                        val rawImgs = converters.toStringList(m.optJSONArray("images")?.toString())
                        list += MessageEntity(
                            sessionId = id,
                            role = m.optString("role", "user").ifBlank { "user" },
                            content = m.optString("content", ""),
                            sortOrder = m.optInt("sortOrder", i),
                            images = rawImgs.map { importCrossPackageImage(it) },
                            createdAt = m.optLong("createdAt", updatedAt).takeIf { it > 0L } ?: updatedAt,
                        )
                    }
                    if (list.isNotEmpty()) {
                        messageDao.insertAll(list)
                    }
                }
                true
            }

            KIND_SESSION_DELETE -> {
                val id = command.optLong("id", -1L)
                if (id <= 0L) return false
                messageDao.deleteOf(id)
                sessionDao.delete(id)
                true
            }

            else -> {
                Log.w(TAG, "unknown kind=$kind")
                false
            }
        }
    }

    private suspend fun rescheduleReminder(id: Long) {
        try {
            val memory = container.database.memoryDao().byId(id) ?: return
            // 并存期 AlarmManager 的唯一所有者是 app-rs：Rust UI 写入 reminders.json 后
            // 会立即请求 ReminderSync.sync。主包消费写命令时只取消旧 Alarm，避免双通知。
            ReminderScheduler.cancel(context, id)
        } catch (e: Exception) {
            Log.w(TAG, "reschedule $id failed: $e")
        }
    }

    // ── 跨进程读写 ──

    private data class Envelope(val pending: Int, val commands: List<JSONObject>)

    private fun fetch(limit: Int): Envelope? {
        return try {
            val uri = Uri.parse("content://$AUTHORITY/$PATH_PENDING").buildUpon()
                .appendQueryParameter("limit", limit.toString())
                .build()
            val cursor = context.contentResolver.query(uri, null, null, null, null)
                ?: return null
            cursor.use { c ->
                if (!c.moveToFirst()) return null
                val idx = c.getColumnIndex(COLUMN_PAYLOAD)
                if (idx < 0) return null
                val raw = c.getString(idx) ?: return null
                val obj = JSONObject(raw)
                val version = obj.optInt("protocolVersion", PROTOCOL_VERSION)
                if (version != PROTOCOL_VERSION) {
                    Log.w(TAG, "protocol mismatch: $version")
                    return null
                }
                val array = obj.optJSONArray("commands")
                val commands = buildList {
                    for (i in 0 until (array?.length() ?: 0)) {
                        array?.optJSONObject(i)?.let { add(it) }
                    }
                }
                Envelope(pending = obj.optInt("pending", commands.size), commands = commands)
            }
        } catch (e: Exception) {
            Log.w(TAG, "fetch failed: $e")
            null
        }
    }

    /** 返回 Rust 侧剩余 pending；-1 = 无法确认。 */
    private fun ack(fetched: List<JSONObject>, applied: List<String>): Int {
        return try {
            val uri = contentResolverUri()
            val ids = applied.joinToString(prefix = "[", postfix = "]") { "\"$it\"" }
            val extras = Bundle().apply { putString(KEY_REQUEST_IDS, ids) }
            val result = context.contentResolver.call(uri, METHOD_ACK, null, extras)
            val remaining = result?.getInt(KEY_REMAINING, -1) ?: -1
            if (remaining > 0) Log.i(TAG, "ack left $remaining of ${fetched.size}")
            remaining
        } catch (e: Exception) {
            Log.w(TAG, "ack failed: $e")
            -1
        }
    }

    private fun contentResolverUri(): Uri = Uri.parse("content://$AUTHORITY/$PATH_PENDING")

    /**
     * 若图片路径位于 `com.diary.app.rs` 沙箱且主包无法直读，则经 `CommandBridgeProvider.openFile`
     * 拷入主包 `filesDir/backup_images/` 并返回新路径；失败或已是主包路径则原样返回。
     */
    private fun importCrossPackageImage(rawPath: String): String {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty()) return trimmed
        val local = File(trimmed)
        val myRoot = context.filesDir.parentFile?.absolutePath.orEmpty()
        if (myRoot.isNotEmpty() && trimmed.startsWith(myRoot) && local.isFile) {
            return trimmed
        }
        if (!trimmed.contains("com.diary.app.rs")) {
            return trimmed
        }
        return try {
            val uri = Uri.parse("content://$AUTHORITY/file")
                .buildUpon()
                .appendQueryParameter("path", trimmed)
                .build()
            val dir = File(context.filesDir, "backup_images").apply { mkdirs() }
            val safeName = File(trimmed).name
                .ifBlank { "restored.jpg" }
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
            val dest = File(dir, "${System.currentTimeMillis()}_$safeName")
            context.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            } ?: return trimmed
            if (dest.isFile && dest.length() > 0L) dest.absolutePath else trimmed
        } catch (e: Exception) {
            Log.w(TAG, "importCrossPackageImage failed for $trimmed: $e")
            trimmed
        }
    }

    private fun memoryOf(obj: JSONObject?): MemoryEntity? {
        if (obj == null) return null
        return try {
            json.decodeFromString(MemoryEntity.serializer(), obj.toString())
        } catch (e: Exception) {
            Log.w(TAG, "decode memory failed: $e")
            null
        }
    }

    private fun groupOf(obj: JSONObject?): GroupEntity? {
        if (obj == null) return null
        return try {
            json.decodeFromString(GroupEntity.serializer(), obj.toString())
        } catch (e: Exception) {
            Log.w(TAG, "decode group failed: $e")
            null
        }
    }

    companion object {
        private const val TAG = "RustCommandClient"
        private const val PREFS_NAME = "rust_bridge_applied"
        private const val DEFAULT_LIMIT = 64
        private const val MAX_BATCHES = 16

        const val AUTHORITY = "com.diary.app.rs.commands"
        const val PATH_PENDING = "pending"
        const val COLUMN_PAYLOAD = "payload"
        const val METHOD_ACK = "ack"
        const val KEY_REQUEST_IDS = "requestIds"
        const val KEY_REMAINING = "remaining"
        const val PROTOCOL_VERSION = 1

        const val KIND_MEMORY_CREATE = "memory.create"
        const val KIND_MEMORY_UPDATE = "memory.update"
        const val KIND_MEMORY_SOFT_DELETE = "memory.softDelete"
        const val KIND_MEMORY_RESTORE = "memory.restore"
        const val KIND_MEMORY_PURGE = "memory.purge"
        const val KIND_MEMORY_SET_REMINDER = "memory.setReminder"
        const val KIND_GROUP_CREATE = "group.create"
        const val KIND_GROUP_RENAME = "group.rename"
        const val KIND_GROUP_DELETE = "group.delete"
        const val KIND_SNAP_CREATE = "snap.create"
        const val KIND_SESSION_UPSERT = "session.upsert"
        const val KIND_SESSION_DELETE = "session.delete"
    }
}
