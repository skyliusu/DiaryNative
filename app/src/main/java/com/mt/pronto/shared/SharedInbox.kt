package com.mt.pronto.shared

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 分享收件箱：把每一次系统分享**先落盘、再处理**。
 *
 * 为什么需要它：分享目标 Activity 可能随时被系统回收，下载也可能失败。
 * 只要先入队，数据就不会因为处理失败、应用被杀而丢失；
 * 待处理项可在下次启动时续跑，失败项可在设置里手动重试。
 *
 * 仅依赖 File + org.json，方便 JVM 单元测试。
 */
class SharedInbox(private val dir: File) {

    enum class Status { PENDING, PROCESSING, DONE, FAILED }

    data class InboxItem(
        val id: String,
        val createdAt: Long,
        val uris: List<String> = emptyList(),
        val text: String = "",
        val links: List<String> = emptyList(),
        val status: Status = Status.PENDING,
        val attempts: Int = 0,
        val lastError: String = "",
        val memoryId: Long = 0L,
        val note: String = "",
        val signature: String = ""
    )

    init {
        dir.mkdirs()
    }

    /** 入队（同步落盘）。相同内容的分享若已在队列中，直接返回原条目。 */
    @Synchronized
    fun enqueue(payload: SharePayload, now: Long = System.currentTimeMillis()): InboxItem? {
        if (payload.isEmpty) return null
        val signature = payload.signature()
        list().firstOrNull { it.signature == signature && it.status != Status.DONE }?.let { return it }
        val item = InboxItem(
            id = "share_${now}_${(1000..9999).random()}",
            createdAt = now,
            uris = payload.imageUris,
            text = payload.text,
            links = payload.links,
            signature = signature
        )
        write(item)
        return item
    }

    @Synchronized
    fun list(): List<InboxItem> =
        (dir.listFiles() ?: emptyArray())
            .filter { it.name.endsWith(".json") }
            .mapNotNull { read(it) }
            .sortedBy { it.createdAt }

    fun get(id: String): InboxItem? = list().firstOrNull { it.id == id }

    /** 需要继续处理的条目：待处理 + 上次处理中被杀死的条目。 */
    fun pending(): List<InboxItem> =
        list().filter { it.status == Status.PENDING || it.status == Status.PROCESSING }

    fun failed(): List<InboxItem> = list().filter { it.status == Status.FAILED }

    fun counts(): Pair<Int, Int> {
        val all = list()
        return all.count { it.status == Status.PENDING || it.status == Status.PROCESSING } to
            all.count { it.status == Status.FAILED }
    }

    @Synchronized
    fun update(item: InboxItem) = write(item)

    fun markProcessing(item: InboxItem): InboxItem {
        val updated = item.copy(status = Status.PROCESSING, attempts = item.attempts + 1)
        update(updated)
        return updated
    }

    fun markDone(item: InboxItem, memoryId: Long, note: String) {
        update(
            item.copy(
                status = Status.DONE,
                memoryId = memoryId,
                note = note,
                lastError = ""
            )
        )
    }

    fun markFailed(item: InboxItem, error: String) {
        update(item.copy(status = Status.FAILED, lastError = error.take(400)))
    }

    /** 清理已完成的旧记录（默认保留 30 天），不影响待处理与失败项。 */
    @Synchronized
    fun prune(keepDays: Int = 30, now: Long = System.currentTimeMillis()): Int {
        val cutoff = now - keepDays.toLong() * 24 * 60 * 60 * 1000
        var removed = 0
        (dir.listFiles() ?: emptyArray())
            .filter { it.name.endsWith(".json") }
            .forEach { file ->
                val item = read(file) ?: return@forEach
                if (item.status == Status.DONE && item.createdAt < cutoff) {
                    if (file.delete()) removed++
                }
            }
        return removed
    }

    private fun fileFor(id: String) = File(dir, "$id.json")

    /** 原子写入：先写临时文件再重命名，避免中途被杀留下半截 JSON。 */
    private fun write(item: InboxItem) {
        dir.mkdirs()
        val tmp = File(dir, "${item.id}.tmp")
        val json = JSONObject().apply {
            put("id", item.id)
            put("createdAt", item.createdAt)
            put("uris", JSONArray().apply { item.uris.forEach { put(it) } })
            put("text", item.text)
            put("links", JSONArray().apply { item.links.forEach { put(it) } })
            put("status", item.status.name)
            put("attempts", item.attempts)
            put("lastError", item.lastError)
            put("memoryId", item.memoryId)
            put("note", item.note)
            put("signature", item.signature)
        }
        tmp.writeText(json.toString())
        val target = fileFor(item.id)
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    private fun read(file: File): InboxItem? = runCatching {
        val o = JSONObject(file.readText())
        InboxItem(
            id = o.optString("id"),
            createdAt = o.optLong("createdAt"),
            uris = o.strings("uris"),
            text = o.optString("text"),
            links = o.strings("links"),
            status = runCatching { Status.valueOf(o.optString("status")) }
                .getOrDefault(Status.PENDING),
            attempts = o.optInt("attempts"),
            lastError = o.optString("lastError"),
            memoryId = o.optLong("memoryId"),
            note = o.optString("note"),
            signature = o.optString("signature")
        )
    }.getOrNull()

    private fun JSONObject.strings(key: String): List<String> {
        val arr = optJSONArray(key) ?: return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            arr.optString(i).takeIf { it.isNotBlank() }?.let { out.add(it) }
        }
        return out
    }
}
