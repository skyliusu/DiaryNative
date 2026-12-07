package com.mt.pronto.ui.memory

import android.content.Context
import android.net.Uri
import com.mt.pronto.data.db.AppDatabase
import com.mt.pronto.data.db.GroupEntity
import com.mt.pronto.data.db.MemoryEntity
import org.json.JSONArray
import org.json.JSONObject

/**
 * 纯文本（JSON）导入导出。
 *
 * 3.16.1 起「数据管理」页被移除，但这份**未加密的 JSON 导出**是有用的兜底手段
 * （对方没有拾光、或加密备份密码丢了时，还能用文本把记忆捞出来），
 * 所以把它搬到「备份与迁移」页底部，而不是跟着页面一起删掉。
 *
 * 与加密备份的分工：
 * - 加密备份（`.sgbk` / WebDAV）：密码保护、可含图片、用于换机恢复；
 * - 这里的 JSON：明文、不含图片、只用于导出来看或迁移到别的工具。
 */
internal suspend fun exportMemoriesJson(context: Context): String {
    val db = AppDatabase.get(context)
    val root = JSONObject().apply {
        put("app", "diary")
        put("version", 1)
        put("exportedAt", System.currentTimeMillis())
    }
    val mems = JSONArray()
    db.memoryDao().all().forEach { m ->
        mems.put(
            JSONObject().apply {
                put("title", m.title)
                put("content", m.content)
                put("createdAt", m.createdAt)
                put("updatedAt", m.updatedAt)
                put("category", m.category)
                put("groupId", m.groupId)
                put("source", m.source)
                put("privacy", m.privacy)
                put("tags", JSONArray().apply { m.tags.forEach { put(it) } })
                put("imageLabels", JSONArray().apply { m.imageLabels.forEach { put(it) } })
            }
        )
    }
    root.put("memories", mems)
    val groups = JSONArray()
    db.groupDao().all().forEach { g ->
        groups.put(JSONObject().apply { put("name", g.name) })
    }
    root.put("groups", groups)
    return root.toString(2)
}

internal suspend fun importMemoriesJson(context: Context, uri: Uri): Boolean =
    runCatching {
        val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            ?: return@runCatching false
        val root = JSONObject(text)
        val db = AppDatabase.get(context)
        val memDao = db.memoryDao()
        val groupDao = db.groupDao()
        val mems = root.optJSONArray("memories") ?: return@runCatching false
        for (i in 0 until mems.length()) {
            val o = mems.optJSONObject(i) ?: continue
            val now = System.currentTimeMillis()
            memDao.insert(
                MemoryEntity(
                    id = memDao.nextId(),
                    title = o.optString("title"),
                    content = o.optString("content"),
                    createdAt = o.optLong("createdAt", now),
                    updatedAt = o.optLong("updatedAt", now),
                    source = o.optString("source", "manual"),
                    category = o.optString("category", "note"),
                    groupId = o.optLong("groupId", 0L),
                    privacy = o.optBoolean("privacy", false),
                    tags = o.optJSONArray("tags")?.let { arr ->
                        (0 until arr.length()).mapNotNull { idx ->
                            arr.optString(idx).takeIf { it.isNotBlank() }
                        }
                    }.orEmpty(),
                    imageLabels = o.optJSONArray("imageLabels")?.let { arr ->
                        (0 until arr.length()).mapNotNull { idx ->
                            arr.optString(idx).takeIf { it.isNotBlank() }
                        }
                    }.orEmpty()
                )
            )
        }
        val groups = root.optJSONArray("groups")
        if (groups != null) {
            for (i in 0 until groups.length()) {
                val name = groups.optJSONObject(i)?.optString("name").orEmpty()
                if (name.isNotBlank()) groupDao.insert(
                    GroupEntity(id = groupDao.nextId(), name = name)
                )
            }
        }
        true
    }.getOrDefault(false)
