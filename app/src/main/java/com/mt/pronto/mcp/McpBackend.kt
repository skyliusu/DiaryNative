package com.mt.pronto.mcp

import com.mt.pronto.agent.ToolResult
import org.json.JSONObject

/** MCP 工具目录的一行；与 Agent 的 ToolSpec 解耦，便于纯 JVM 测试协议层。 */
data class McpToolInfo(
    val name: String,
    val description: String,
    val inputSchema: JSONObject,
    val annotations: JSONObject
)

/**
 * MCP 资源目录的一行。与工具分开建模：资源是「按 URI 读一段文本」，
 * 没有参数、没有副作用，因此只需要一个挂起的读取函数。
 */
data class McpResourceInfo(
    val uri: String,
    val name: String,
    val description: String,
    val mimeType: String,
    val read: suspend () -> String,
)

/**
 * 协议层与业务层之间唯一的口子。
 *
 * 实现只有 [AppFunctionsBackend] 一个：工具与资源都走 AppFunctions，
 * 于是「写记忆固定 source=agent」「隐私/归档/回收站不可见」这两条规则
 * 在两条通道上天然一致，不会出现工具挡住了、资源漏出来的情况。
 *
 * 历史上这里还有一个走 Agent 内建工具注册表的 AndroidMcpBackend。
 * 那条路径的隐私过滤规则与 AppFunctions 是两套实现，容易漂移，
 * 而且它把 tools/call 直接接到了 ReAct 的 ToolCall 上，让外部 Agent
 * 有机会触发对话、识记这类不该由 MCP 暴露的动作。已删除。
 */
interface McpToolBackend {
    fun tools(): List<McpToolInfo>

    /** 没有资源的后端返回空列表，协议层据此不声明 resources 能力。 */
    fun resources(): List<McpResourceInfo> = emptyList()

    suspend fun call(name: String, arguments: JSONObject): ToolResult
}
