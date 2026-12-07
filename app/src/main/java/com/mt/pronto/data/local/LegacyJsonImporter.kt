package com.mt.pronto.data.local

import android.content.Context
import com.mt.pronto.MemoryCodec
import com.mt.pronto.data.db.AppDatabase
import com.mt.pronto.data.db.MemoryEntity
import com.mt.pronto.data.db.MessageEntity
import com.mt.pronto.data.db.SessionEntity
import com.mt.pronto.data.db.SnapEntity
import com.mt.pronto.helper.AppLogger
import com.mt.pronto.snap.SnapCategory
import com.mt.pronto.snap.SnapElement
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 历史 JSON → Room 的一次性导入器。
 *
 * 规则：
 * - 只导入一次（`filesDir/agentdai/.room_imported` 标记文件）；
 * - 旧 JSON 文件**不删除**，便于回滚与人工核对；
 * - 图片文件仍留在原目录，数据库只接管元数据与路径；
 * - 单条记录解析失败只跳过该条，不影响其余数据。
 */
object LegacyJsonImporter {

    suspend fun runOnce(context: Context, db: AppDatabase) {
        val root = File(context.filesDir, "agentdai")
        val flag = File(root, ".room_imported")
        if (flag.exists()) return
        val report = migrate(context, db)
        AppLogger.i("LegacyJsonImporter", report)
        runCatching { flag.createNewFile() }
    }

    private suspend fun migrate(context: Context, db: AppDatabase): String {
        val filesDir = context.filesDir
        var memories = 0
        var sessions = 0
        var messages = 0
        var snaps = 0

        // ── 记忆 ──
        val memoriesDir = File(filesDir, "agentdai/memories")
        (memoriesDir.listFiles() ?: emptyArray())
            .filter { it.name.endsWith(".json") }
            .forEach { file ->
                val memory = runCatching {
                    MemoryCodec.decode(file.readText()) { File(it).exists() }
                }.getOrNull() ?: return@forEach
                db.memoryDao().insert(memory)
                memories++
            }

        // ── 会话 + 消息 ──
        val sessionsDir = File(filesDir, "agentdai/sessions")
        (sessionsDir.listFiles() ?: emptyArray())
            .filter { it.name.endsWith(".json") }
            .forEach { file ->
                val o = runCatching { JSONObject(file.readText()) }.getOrNull()
                    ?: return@forEach
                val id = o.optLong("id")
                if (id <= 0L) return@forEach
                db.sessionDao().insert(
                    SessionEntity(
                        id = id,
                        title = o.optString("title"),
                        createdAt = o.optLong("createdAt"),
                        updatedAt = o.optLong("updatedAt")
                    )
                )
                sessions++
                val arr = o.optJSONArray("messages")
                if (arr != null) {
                    val records = mutableListOf<MessageEntity>()
                    for (i in 0 until arr.length()) {
                        val m = arr.optJSONObject(i) ?: continue
                        records.add(
                            MessageEntity(
                                sessionId = id,
                                role = m.optString("role"),
                                content = m.optString("content"),
                                sortOrder = m.optInt("sortOrder"),
                                images = strings(m.optJSONArray("images"))
                            )
                        )
                    }
                    if (records.isNotEmpty()) {
                        db.messageDao().insertAll(records)
                        messages += records.size
                    }
                }
            }

        // ── 识记 ──
        val snapsDir = File(filesDir, "snaps/memories")
        (snapsDir.listFiles() ?: emptyArray())
            .filter { it.name.endsWith(".json") }
            .forEach { file ->
                val o = runCatching { JSONObject(file.readText()) }.getOrNull()
                    ?: return@forEach
                val id = o.optLong("id")
                if (id <= 0L) return@forEach
                val image = o.optString("imagePath")
                db.snapDao().insert(
                    SnapEntity(
                        id = id,
                        title = o.optString("title"),
                        summary = o.optString("summary"),
                        content = o.optString("content"),
                        category = runCatching {
                            SnapCategory.valueOf(o.optString("category"))
                        }.getOrDefault(SnapCategory.OTHER),
                        tags = strings(o.optJSONArray("tags")),
                        sourcePackage = o.optString("sourcePackage"),
                        sourceLabel = o.optString("sourceLabel"),
                        screenTitle = o.optString("screenTitle"),
                        capturedAt = o.optLong("capturedAt"),
                        imagePath = image.takeIf { it.isNotBlank() && File(it).exists() },
                        elements = elements(o.optJSONArray("elements")),
                        trigger = o.optString("trigger").ifBlank { "manual" }
                    )
                )
                snaps++
            }

        return "导入完成：记忆 $memories / 会话 $sessions / 消息 $messages / 识记 $snaps"
    }

    private fun strings(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { out.add(it) }
        return out
    }

    private fun elements(arr: JSONArray?): List<SnapElement> {
        if (arr == null) return emptyList()
        val out = mutableListOf<SnapElement>()
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            out.add(
                SnapElement(
                    text = e.optString("text"),
                    type = e.optString("type"),
                    clickable = e.optBoolean("clickable"),
                    bounds = e.optString("bounds")
                )
            )
        }
        return out
    }
}
