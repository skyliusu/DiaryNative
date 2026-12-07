package com.mt.pronto.aiframework.mcp

import com.mt.pronto.aiframework.tools.AppFunctions
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 统一的 JSON 编解码器：忽略未知字段，便于外部 Agent 传额外参数。 */
private val json = Json { ignoreUnknownKeys = true }

// ── 参数解析工具：任何类型不符都转成异常，由各工具的 invoke 统一转成 ToolResult.Error ──
// 注意：Json.decodeFromJsonElement 的首参是 DeserializationStrategy，
// 这里不采用它，而是直接用 JsonElement.jsonPrimitive.content + Kotlin 标准库转换，避免参数顺序歧义。

private fun JsonObject.string(key: String): String {
    val el = this[key] ?: throw IllegalArgumentException("缺少必填参数: $key")
    return try {
        el.jsonPrimitive.content
    } catch (e: Exception) {
        throw IllegalArgumentException("$key 必须是字符串", e)
    }
}

private fun JsonObject.optionalString(key: String): String? {
    val el = this[key] ?: return null
    if (el is JsonNull) return null
    return try {
        el.jsonPrimitive.content
    } catch (e: Exception) {
        throw IllegalArgumentException("$key 必须是字符串", e)
    }
}

private fun JsonObject.intOrDefault(key: String, default: Int): Int {
    val el = this[key] ?: return default
    return try {
        el.jsonPrimitive.content.toInt()
    } catch (e: Exception) {
        throw IllegalArgumentException("$key 必须是整数", e)
    }
}

private fun JsonObject.long(key: String): Long {
    val el = this[key] ?: throw IllegalArgumentException("缺少必填参数: $key")
    return try {
        el.jsonPrimitive.content.toLong()
    } catch (e: Exception) {
        throw IllegalArgumentException("$key 必须是整数", e)
    }
}

/** 快照 -> JSON 对象（隐私过滤已在 AppFunctions 完成）。 */
private fun AppFunctions.MemorySnapshot.toJsonObject(): JsonObject = buildJsonObject {
    put("id", JsonPrimitive(id))
    put("title", JsonPrimitive(title))
    put("content", JsonPrimitive(content))
    put("category", JsonPrimitive(category))
    put("updatedAt", JsonPrimitive(updatedAt))
    put("links", buildJsonArray { links.forEach { add(JsonPrimitive(it)) } })
}

// ── 工具定义 ──

private class MemorySearchTool(private val functions: AppFunctions) : McpTool {
    override val name = "memory_search"
    override val description = "搜索记忆：按关键词检索标题、正文或链接；隐私、归档和已删除记忆不会返回。"
    override val inputSchema: JsonObject = buildJsonObject {
        put("type", JsonPrimitive("object"))
        put("properties", buildJsonObject {
            put("query", buildJsonObject {
                put("type", JsonPrimitive("string"))
                put("description", JsonPrimitive("搜索关键词；支持标题、正文、链接"))
            })
            put("limit", buildJsonObject {
                put("type", JsonPrimitive("integer"))
                put("description", JsonPrimitive("最多返回几条（1-10，默认 5）"))
                put("default", JsonPrimitive(5))
            })
        })
        put("required", buildJsonArray { add(JsonPrimitive("query")) })
        put("additionalProperties", JsonPrimitive(false))
    }
    override val annotations: JsonObject = buildJsonObject {
        put("readOnlyHint", JsonPrimitive(true))
    }

    override suspend fun invoke(args: JsonObject): ToolResult = try {
        val query = args.string("query")
        val limit = args.intOrDefault("limit", 5)
        val array = buildJsonArray {
            functions.search(query, limit).forEach { add(it.toJsonObject()) }
        }
        ToolResult.Ok(json.encodeToString(JsonArray.serializer(), array))
    } catch (e: Exception) {
        ToolResult.Error(e.message ?: "memory_search 调用失败")
    }
}

private class MemoryListTool(private val functions: AppFunctions) : McpTool {
    override val name = "memory_list"
    override val description = "最近记忆：列出最近的可见记忆；隐私、归档和已删除记忆不会返回。"
    override val inputSchema: JsonObject = buildJsonObject {
        put("type", JsonPrimitive("object"))
        put("properties", buildJsonObject {
            put("limit", buildJsonObject {
                put("type", JsonPrimitive("integer"))
                put("description", JsonPrimitive("最多返回几条（1-20，默认 8）"))
                put("default", JsonPrimitive(8))
            })
        })
        put("required", buildJsonArray {})
        put("additionalProperties", JsonPrimitive(false))
    }
    override val annotations: JsonObject = buildJsonObject {
        put("readOnlyHint", JsonPrimitive(true))
    }

    override suspend fun invoke(args: JsonObject): ToolResult = try {
        val limit = args.intOrDefault("limit", 8)
        val array = buildJsonArray {
            functions.list(limit).forEach { add(it.toJsonObject()) }
        }
        ToolResult.Ok(json.encodeToString(JsonArray.serializer(), array))
    } catch (e: Exception) {
        ToolResult.Error(e.message ?: "memory_list 调用失败")
    }
}

private class MemoryGetTool(private val functions: AppFunctions) : McpTool {
    override val name = "memory_get"
    override val description = "读取记忆：按 id 读取单条可见记忆；隐私、归档和已删除记忆不可读取。"
    override val inputSchema: JsonObject = buildJsonObject {
        put("type", JsonPrimitive("object"))
        put("properties", buildJsonObject {
            put("id", buildJsonObject {
                put("type", JsonPrimitive("integer"))
                put("description", JsonPrimitive("记忆 id"))
            })
        })
        put("required", buildJsonArray { add(JsonPrimitive("id")) })
        put("additionalProperties", JsonPrimitive(false))
    }
    override val annotations: JsonObject = buildJsonObject {
        put("readOnlyHint", JsonPrimitive(true))
    }

    override suspend fun invoke(args: JsonObject): ToolResult = try {
        val id = args.long("id")
        val snapshot = functions.get(id)
        if (snapshot == null) {
            ToolResult.Error("未找到记忆 id=$id，或该记忆不可见")
        } else {
            ToolResult.Ok(json.encodeToString(JsonObject.serializer(), snapshot.toJsonObject()))
        }
    } catch (e: Exception) {
        ToolResult.Error(e.message ?: "memory_get 调用失败")
    }
}

private class MemorySaveTool(private val functions: AppFunctions) : McpTool {
    override val name = "memory_save"
    override val description = "保存记忆：以 agent 来源写入一条新记忆，不会写入隐私或归档标记。"
    override val inputSchema: JsonObject = buildJsonObject {
        put("type", JsonPrimitive("object"))
        put("properties", buildJsonObject {
            put("content", buildJsonObject {
                put("type", JsonPrimitive("string"))
                put("description", JsonPrimitive("要保存的正文"))
            })
            put("title", buildJsonObject {
                put("type", JsonPrimitive("string"))
                put("description", JsonPrimitive("可选标题；不填会从正文生成"))
            })
            put("link", buildJsonObject {
                put("type", JsonPrimitive("string"))
                put("description", JsonPrimitive("可选来源链接"))
            })
        })
        put("required", buildJsonArray { add(JsonPrimitive("content")) })
        put("additionalProperties", JsonPrimitive(false))
    }
    override val annotations: JsonObject = buildJsonObject {
        put("readOnlyHint", JsonPrimitive(false))
        put("destructiveHint", JsonPrimitive(false))
    }

    override suspend fun invoke(args: JsonObject): ToolResult = try {
        val content = args.string("content")
        val title = args.optionalString("title")
        val link = args.optionalString("link")
        val id = functions.save(content, title, link)
        ToolResult.Ok(
            json.encodeToString(
                JsonObject.serializer(),
                buildJsonObject { put("id", JsonPrimitive(id)) }
            )
        )
    } catch (e: Exception) {
        ToolResult.Error(e.message ?: "memory_save 调用失败")
    }
}

/** MCP 工具注册表：对外提供定义列表与按名称的受控调用（未知工具返回 Error）。 */
class McpToolRegistry(private val functions: AppFunctions) {
    private val tools: List<McpTool> = listOf(
        MemorySearchTool(functions),
        MemoryListTool(functions),
        MemoryGetTool(functions),
        MemorySaveTool(functions)
    )

    fun definitions(): List<McpTool> = tools

    suspend fun call(name: String, args: JsonObject): ToolResult =
        tools.firstOrNull { it.name == name }?.invoke(args)
            ?: ToolResult.Error("未知工具: $name")
}
