package com.mt.pronto.agent

import org.json.JSONObject

/**
 * Agent 运行阶段。状态单向推进：
 * IDLE → PLANNING → EXECUTING（多步循环）→ RESPONDING → COMPLETED；
 * 任意阶段可进入 FAILED / CANCELLED，二者都是终态。
 */
enum class AgentPhase { IDLE, PLANNING, EXECUTING, RESPONDING, COMPLETED, FAILED, CANCELLED }

enum class StepStatus { RUNNING, OK, ERROR }

/** 一次工具调用的可视化记录。 */
data class AgentStep(
    val index: Int,
    val tool: String,
    val summary: String,
    val status: StepStatus = StepStatus.RUNNING,
    val observation: String = "",
    val startedAt: Long = 0L,
    val durationMs: Long = 0L
)

/** Agent 一次完整运行的不可变快照，UI 只订阅它，不直接操作执行逻辑。 */
data class AgentRunState(
    val runId: Long = 0L,
    val phase: AgentPhase = AgentPhase.IDLE,
    val goal: String = "",
    val plan: List<String> = emptyList(),
    val steps: List<AgentStep> = emptyList(),
    val answer: String = "",
    val error: String = "",
    val iteration: Int = 0,
    val maxIterations: Int = 8,
    val startedAt: Long = 0L,
    val finishedAt: Long = 0L
) {
    val isActive: Boolean
        get() = phase == AgentPhase.PLANNING ||
            phase == AgentPhase.EXECUTING ||
            phase == AgentPhase.RESPONDING

    val isTerminal: Boolean
        get() = phase == AgentPhase.COMPLETED ||
            phase == AgentPhase.FAILED ||
            phase == AgentPhase.CANCELLED

    val elapsedMs: Long
        get() = if (startedAt == 0L) 0L else (if (finishedAt > 0) finishedAt else System.currentTimeMillis()) - startedAt
}

/**
 * 模型每一步的唯一输出。协议见 [AgentProtocol]：
 * plan（拆解目标）/ tool（调用一个工具）/ final（给出答复）/ Invalid（无法解析，可重试）。
 */
sealed class AgentAction {
    data class Plan(val steps: List<String>) : AgentAction()
    data class ToolCall(
        val tool: String,
        val args: JSONObject,
        val reason: String = ""
    ) : AgentAction()

    data class Final(val answer: String) : AgentAction()
    data class Invalid(val raw: String, val reason: String) : AgentAction()
}

/** 工具执行结果：output 会同时作为模型观察与 UI 展示内容。 */
data class ToolResult(
    val ok: Boolean,
    val output: String
) {
    fun observation(): String = if (ok) output else "ERROR: $output"

    companion object {
        fun ok(output: String) = ToolResult(true, output)
        fun error(message: String) = ToolResult(false, message)
    }
}
