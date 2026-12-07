package com.mt.pronto.agent

import org.json.JSONObject

/**
 * Agent 与模型之间的「单 JSON」协议。
 *
 * 设计取舍：不依赖 OpenAI 原生 function calling（各兼容端点支持程度不一），
 * 改用「提示词约束 + 容错解析」的文本协议，任何能对话的 OpenAI 兼容端点都能用。
 * 本类只做字符串处理，不碰 Android，便于 JVM 单元测试。
 */
object AgentProtocol {

    /** 单次工具观察注入上下文的最大长度，避免上下文无限膨胀。 */
    const val MAX_OBSERVATION_CHARS = 2400

    /** 历史对话每条注入的最大长度。 */
    const val MAX_HISTORY_CHARS = 300

    /** 生成系统提示词：工具清单 + 输出协议 + 行为约束 + 当前上下文。 */
    fun instructions(tools: List<ToolSpec>, contextDigest: String): String = buildString {
        append("你是「拾光」应用内的智能体（Agent），能理解用户目标、拆解任务并调用工具完成。\n")
        append("工作方式：理解目标 → 需要多步时先输出计划 → 每一步只调用一个工具 → ")
        append("根据工具返回的观察继续 → 信息足够后输出最终答复。\n\n")
        append("【输出协议】每次回复只能输出一个 JSON 对象，不要任何额外文字，不要 Markdown 代码块：\n")
        append("1) 规划：{\"action\":\"plan\",\"steps\":[\"步骤一\",\"步骤二\"]}（仅多步任务使用，最多 5 步）\n")
        append("2) 调用工具：{\"action\":\"tool\",\"tool\":\"工具名\",\"args\":{...},\"reason\":\"调用原因\"}\n")
        append("3) 结束：{\"action\":\"final\",\"answer\":\"给用户的中文答复，可用 Markdown 排版\"}\n\n")
        append("【可用工具】\n")
        if (tools.isEmpty()) append("（无可用工具，直接回答）\n")
        tools.forEach { append("- ").append(it.name).append("：").append(it.description)
            .append("；参数 ").append(it.args).append('\n') }
        append("\n【规则】\n")
        append("- 只能使用上面列出的工具，不要编造工具名、记忆内容或检索结果。\n")
        append("- 用户要求“记住 / 保存 / 归档”时必须调用 memory_save；用户问“我之前 / 还记得”时先检索再回答。\n")
        append("- 工具返回 ERROR 时，根据原因调整参数或换工具；同一失败调用不要原样重复。\n")
        append("- 检索不到就如实说明，并给出可行建议；不要假装已经查过。\n")
        append("- 尽量在 6 步以内完成；信息足够就直接 final，不要为凑步骤调用工具。\n")
        append("- 答复中引用记忆时，用「记忆 #id」标注来源，方便用户回看。\n")
        if (contextDigest.isNotBlank()) {
            append("\n【当前上下文】\n").append(contextDigest)
        }
    }

    /**
     * 容错解析模型输出。
     * - 完全没有 JSON：视为模型直接作答，降级为 [AgentAction.Final]，保证用户一定有反馈；
     * - 有 JSON 但协议字段非法：返回 [AgentAction.Invalid]，由运行时要求模型重试。
     */
    fun parseAction(raw: String): AgentAction {
        val text = raw.trim()
        if (text.isEmpty()) return AgentAction.Invalid(raw, "空响应")
        val jsonText = extractJson(text) ?: return AgentAction.Final(text)
        val obj = try {
            JSONObject(jsonText)
        } catch (e: Exception) {
            return AgentAction.Invalid(raw, "JSON 解析失败：${e.message}")
        }
        return when (obj.optString("action").trim().lowercase()) {
            "plan" -> {
                val steps = mutableListOf<String>()
                obj.optJSONArray("steps")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { steps.add(it) }
                    }
                }
                if (steps.isEmpty()) AgentAction.Invalid(raw, "plan 缺少 steps")
                else AgentAction.Plan(steps.take(5))
            }

            "tool", "call", "tool_call" -> {
                val name = obj.optString("tool").ifBlank { obj.optString("name") }.trim()
                if (name.isEmpty()) {
                    AgentAction.Invalid(raw, "缺少工具名")
                } else {
                    val args = obj.optJSONObject("args")
                        ?: obj.optJSONObject("arguments")
                        ?: JSONObject()
                    AgentAction.ToolCall(name, args, obj.optString("reason").take(120))
                }
            }

            "final", "answer", "finish" -> {
                val answer = obj.optString("answer").ifBlank { obj.optString("content") }.trim()
                if (answer.isEmpty()) AgentAction.Invalid(raw, "final 缺少 answer")
                else AgentAction.Final(answer)
            }

            else -> AgentAction.Invalid(raw, "未知 action：${obj.optString("action")}")
        }
    }

    /**
     * 从模型输出中提取第一个平衡的 JSON 对象：
     * 兼容 ```json 围栏、前后解释性文字、字符串内的花括号与转义引号。
     */
    fun extractJson(text: String): String? {
        val fenced = Regex("```(?:json)?\\s*([\\s\\S]*?)```").find(text)?.groupValues?.get(1)
        val candidate = fenced ?: text
        val start = candidate.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until candidate.length) {
            val c = candidate[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return candidate.substring(start, i + 1)
                }
            }
        }
        return null
    }

    /** 把历史对话压缩为可注入的上下文文本。 */
    fun historyDigest(history: List<Pair<String, String>>): String =
        history.takeLast(6).joinToString("\n") { (role, content) ->
            val who = if (role == "user") "用户" else "拾光"
            "$who：${content.replace('\n', ' ').take(MAX_HISTORY_CHARS)}"
        }
}
