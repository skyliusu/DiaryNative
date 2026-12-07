package com.mt.pronto.aiframework.mcp

import kotlinx.serialization.json.JsonObject

/** 工具调用结果：Ok 携带文本负载，Error 携带错误信息。 */
sealed interface ToolResult {
    data class Ok(val content: String) : ToolResult
    data class Error(val message: String) : ToolResult
}

/** MCP 工具契约：名称、描述、输入 JSON Schema、行为注解与调用入口。 */
interface McpTool {
    val name: String
    val description: String
    val inputSchema: JsonObject
    val annotations: JsonObject   // readOnlyHint / destructiveHint 等
    suspend fun invoke(args: JsonObject): ToolResult
}
