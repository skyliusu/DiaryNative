package com.mt.pronto.mcp

import android.content.Context
import com.mt.pronto.DiaryApplication
import com.mt.pronto.aiframework.mcp.McpConfig
import com.mt.pronto.aiframework.mcp.McpResourceCatalog
import com.mt.pronto.aiframework.mcp.McpToolRegistry
import com.mt.pronto.aiframework.mcp.ToolResult as NewToolResult
import com.mt.pronto.agent.ToolResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.json.JSONObject

/**
 * 把新架构的 [McpToolRegistry]（基于 AppFunctions，隐私规则单点收敛）
 * 适配到 MCP 协议层现有的 [McpToolBackend] 接口。
 *
 * 这样 Ktor + 官方 MCP SDK 的协议实现（Bearer / SSE / Streamable HTTP / 生命周期）
 * 保持不动，而工具执行全部经由 AppFunctions，外部 Agent 写入统一 source=agent，
 * 且隐私 / 归档 / 回收站记忆永不外泄。
 */
class AppFunctionsBackend(context: Context) : McpToolBackend {
    private val container = (context.applicationContext as DiaryApplication).container
    private val registry: McpToolRegistry = container.mcpToolRegistry
    private val resources: McpResourceCatalog = container.mcpResourceCatalog

    override fun tools(): List<McpToolInfo> = registry.definitions().map { tool ->
        McpToolInfo(
            name = tool.name,
            description = tool.description,
            inputSchema = JSONObject(tool.inputSchema.toString()),
            annotations = JSONObject(
                tool.annotations.toString().removeSuffix("}") +
                    ",\"title\":\"${titleOf(tool.name)}\"" +
                    ",\"idempotentHint\":${tool.name != "memory_save"}" +
                    ",\"openWorldHint\":false}"
            )
        )
    }

    /** 资源与工具同源：都经 AppFunctions，隐私/归档/回收站规则只有一份实现。 */
    override fun resources(): List<McpResourceInfo> = resources.definitions().map { resource ->
        McpResourceInfo(
            uri = resource.uri,
            name = resource.name,
            description = resource.description,
            mimeType = resource.mimeType,
            read = resource.read,
        )
    }

    override suspend fun call(name: String, arguments: JSONObject): ToolResult {
        val args = runCatching {
            Json.parseToJsonElement(arguments.toString()).jsonObject
        }.getOrElse { return ToolResult.error("参数格式错误：${it.message}") }

        return when (val result = registry.call(name, args)) {
            is NewToolResult.Ok -> ToolResult.ok(result.content)
            is NewToolResult.Error -> ToolResult.error(result.message)
        }
    }

    private fun titleOf(name: String): String = when (name) {
        "memory_search" -> "搜索记忆"
        "memory_list" -> "最近记忆"
        "memory_get" -> "读取记忆"
        else -> "保存记忆"
    }
}
