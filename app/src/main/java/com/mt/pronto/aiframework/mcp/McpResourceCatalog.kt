package com.mt.pronto.aiframework.mcp

import com.mt.pronto.aiframework.tools.AppFunctions
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject

/** 一个可读资源的声明；[read] 负责在协议层请求时生成文本负载。 */
class McpResource(
    val uri: String,
    val name: String,
    val description: String,
    val mimeType: String,
    val read: suspend () -> String,
)

/**
 * MCP 资源目录：融合自独立工程的 Resources.kt。
 *
 * 独立工程里资源读的是静态示例笔记；搬进 App 后改成读 **AppFunctions**，
 * 于是 resources/read 与 tools/call 走同一套隐私规则——归档、回收站、
 * 隐私记忆在任何一条通道上都不会出现，不会出现「工具挡住、资源漏出」的口子。
 */
class McpResourceCatalog(
    private val functions: AppFunctions,
    private val config: () -> McpConfig,
) {

    fun definitions(): List<McpResource> = listOf(
        McpResource(
            uri = WELCOME_URI,
            name = "使用说明",
            description = "服务能力与调用方式说明",
            mimeType = "text/markdown",
            read = ::welcome,
        ),
        McpResource(
            uri = INDEX_URI,
            name = "记忆索引",
            description = "最近可见记忆的 id / 标题 / 分类索引，先看这里再决定读哪条",
            mimeType = "application/json",
            read = ::index,
        ),
        McpResource(
            uri = CONFIG_URI,
            name = "生效配置",
            description = "当前进程实际使用的服务配置摘要",
            mimeType = "application/json",
            read = ::configSummary,
        ),
    )

    /** 说明文本不写死端口与地址：配置会随设置页变化，写死只会误导客户端。 */
    private fun welcome(): String = """
        # 拾光 MCP

        拾光的本地记忆库，通过 MCP 协议对外提供只读查询与受控写入。

        - tools/list 发现工具：memory_search / memory_list / memory_get / memory_save
        - resources/list 与 resources/read 读取 memory:// 资源
        - memory_save 以 source="agent" 写入，永远不会把记忆标成隐私或归档
        - 隐私、归档、回收站中的记忆对所有通道一律不可见

        建议顺序：先读 memory://index 拿索引，再用 memory_get 读正文，避免逐条盲查。
    """.trimIndent()

    private suspend fun index(): String {
        val items = functions.list(INDEX_LIMIT)
        return buildJsonArray {
            items.forEach { snapshot ->
                add(
                    buildJsonObject {
                        put("id", JsonPrimitive(snapshot.id))
                        put("title", JsonPrimitive(snapshot.title))
                        put("category", JsonPrimitive(snapshot.category))
                        put("updatedAt", JsonPrimitive(snapshot.updatedAt))
                    }
                )
            }
        }.toString()
    }

    private fun configSummary(): String {
        val active = config()
        return buildJsonObject {
            put("serverName", JsonPrimitive(active.serverName))
            put("serverVersion", JsonPrimitive(active.serverVersion))
            put("transport", JsonPrimitive("streamable-http"))
            put("httpHost", JsonPrimitive(active.httpHost))
            put("httpPort", JsonPrimitive(active.httpPort))
            put("httpPath", JsonPrimitive(active.httpPath))
            put("allowLan", JsonPrimitive(active.allowLan))
            put("logLevel", JsonPrimitive(active.logLevel.name.lowercase()))
            put("tools", JsonPrimitive(TOOL_COUNT))
            put("resources", JsonPrimitive(RESOURCE_COUNT))
        }.toString()
    }

    companion object {
        const val WELCOME_URI = "memory://welcome"
        const val INDEX_URI = "memory://index"
        const val CONFIG_URI = "memory://config"

        /** 与 AppFunctions.list 的上限一致：索引是概览，不是全量导出。 */
        const val INDEX_LIMIT = 20
        const val TOOL_COUNT = 4
        const val RESOURCE_COUNT = 3

        /** 编解码统一走这里，避免各工具各自建 Json 实例导致行为不一致。 */
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

        /** 资源索引里每一项都要能被 JSON 序列化，这里显式转换成数组以便测试断言。 */
        fun asArray(raw: String): JsonArray =
            json.parseToJsonElement(raw) as JsonArray

        /** 配置摘要同理；解析失败直接抛，说明生成端有 bug。 */
        fun asObject(raw: String): JsonObject =
            json.parseToJsonElement(raw) as JsonObject
    }
}
