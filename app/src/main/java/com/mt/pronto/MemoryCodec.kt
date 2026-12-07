package com.mt.pronto

import com.mt.pronto.data.db.MemoryEntity
import org.json.JSONArray
import org.json.JSONObject

/**
 * 记忆的 JSON 编解码（唯一格式入口）。
 *
 * 与存储分离的意义：
 * - 旧数据兼容（缺字段回落到默认值）只在一处处理；
 * - 文件存在性过滤通过 [exists] 注入，便于在测试中用纯内存模拟；
 * - 编码结果稳定，便于备份与跨版本迁移。
 */
object MemoryCodec {

    fun encode(memory: MemoryEntity): String = JSONObject().apply {
        put("id", memory.id)
        put("title", memory.title)
        put("content", memory.content)
        put("createdAt", memory.createdAt)
        put("updatedAt", memory.updatedAt)
        put("images", JSONArray().apply { memory.images.forEach { put(it) } })
        put("source", memory.source)
        put("thumbnail", memory.thumbnailPath ?: "")
        put("imageHashes", JSONArray().apply { memory.imageHashes.forEach { put(it) } })
        put("links", JSONArray().apply { memory.links.forEach { put(it) } })
        put("tags", JSONArray().apply { memory.tags.forEach { put(it) } })
        put("imageLabels", JSONArray().apply { memory.imageLabels.forEach { put(it) } })
    }.toString()

    /**
     * 解析一条记忆；json 非法时返回 null（调用方据此跳过损坏文件，不影响其他记忆）。
     * @param exists 判断图片路径是否仍存在，默认全部保留
     */
    fun decode(json: String, exists: (String) -> Boolean = { true }): MemoryEntity? = runCatching {
        val o = JSONObject(json)
        MemoryEntity(
            id = o.optLong("id"),
            title = o.optString("title"),
            content = o.optString("content"),
            createdAt = o.optLong("createdAt"),
            updatedAt = o.optLong("updatedAt"),
            images = o.strings("images").filter(exists),
            source = o.optString("source").ifBlank { "manual" },
            thumbnailPath = o.optString("thumbnail")
                .takeIf { it.isNotBlank() && exists(it) },
            imageHashes = o.strings("imageHashes"),
            links = o.strings("links"),
            tags = o.strings("tags"),
            imageLabels = o.strings("imageLabels")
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
