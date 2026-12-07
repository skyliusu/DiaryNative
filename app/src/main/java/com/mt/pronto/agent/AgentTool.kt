package com.mt.pronto.agent

import android.content.Context
import com.mt.pronto.AgentStore
import com.mt.pronto.snap.SnapMemoryStore
import org.json.JSONObject

/** 工具的自我描述：既用于提示词，也用于 UI 展示。 */
data class ToolSpec(
    val name: String,
    val description: String,
    val args: String
)

/** 工具执行时可见的能力边界（只暴露需要的存储与资源，不暴露整个 App）。 */
class AgentContext(
    val appContext: Context,
    val store: AgentStore,
    val snaps: SnapMemoryStore,
    /** 本次用户随目标附上的图片（已导入对话目录的本地路径）。 */
    val sharedImages: List<String> = emptyList()
)

interface AgentTool {
    val spec: ToolSpec

    /** 必填参数，缺失时在执行前就被拦截并反馈给模型。 */
    val requiredArgs: List<String> get() = emptyList()

    suspend fun run(args: JSONObject, ctx: AgentContext): ToolResult
}

/** 工具注册表：唯一的工具查找与参数校验入口，新增工具只需在这里登记。 */
class ToolRegistry(tools: List<AgentTool>) {

    private val map = tools.associateBy { it.spec.name }

    val specs: List<ToolSpec> get() = map.values.map { it.spec }

    fun get(name: String): AgentTool? = map[name]

    fun names(): Set<String> = map.keys

    /** 返回 null 表示可以执行；否则返回一句给模型看的错误说明。 */
    fun validate(call: AgentAction.ToolCall): String? {
        val tool = get(call.tool) ?: return "未知工具「${call.tool}」。可用工具：${names().joinToString("、")}"
        val missing = tool.requiredArgs.filter { key ->
            !call.args.has(key) || call.args.optString(key).isBlank()
        }
        if (missing.isNotEmpty()) {
            return "工具 ${call.tool} 缺少必填参数：${missing.joinToString("、")}；正确参数格式 ${tool.spec.args}"
        }
        return null
    }

    /** 把工具调用渲染成一行可读摘要（UI 与日志共用）。 */
    fun summarize(call: AgentAction.ToolCall): String {
        if (call.reason.isNotBlank()) return call.reason
        val args = call.args.keys().asSequence().joinToString("、") { key ->
            "$key=${call.args.opt(key)?.toString()?.take(40)}"
        }
        return if (args.isBlank()) call.tool else "${call.tool}（$args）"
    }
}
