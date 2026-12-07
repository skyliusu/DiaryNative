package com.mt.pronto.agent

import android.content.Context
import com.mt.pronto.AiAgent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Agent 执行引擎（ReAct 循环）：
 *
 * 目标 →（可选）计划 → 调用工具 → 观察 → 再决策 → … → 最终答复。
 *
 * 可靠性约束：
 * - 步数上限 [maxIterations] + 整体超时 [overallTimeoutMs]，杜绝无限循环；
 * - 模型输出解析失败可重试，重试仍失败则把原文作为答复降级返回，保证有反馈；
 * - 工具抛出的任何异常都被转成观察文本回喂给模型，而不是让整次运行崩溃；
 * - 取消通过协程取消实现，网络层与工具层的 CancellationException 都会被重新抛出。
 *
 * 状态只通过 [state] 暴露，UI 不持有任何执行逻辑。
 */
class AgentRuntime(
    private val environment: AgentEnvironment,
    private val llm: AgentLlm,
    private val maxIterations: Int = 8,
    private val overallTimeoutMs: Long = 300_000L
) {

    /** 生产环境入口：真实存储 + 真实模型。 */
    constructor(context: Context) : this(
        environment = AndroidAgentEnvironment(context),
        llm = AndroidAgentLlm(context)
    )

    private val _state = MutableStateFlow(AgentRunState(maxIterations = maxIterations))
    val state: StateFlow<AgentRunState> = _state.asStateFlow()

    private var job: Job? = null

    fun reset() {
        if (!_state.value.isActive) _state.value = AgentRunState(maxIterations = maxIterations)
    }

    fun cancel() {
        job?.cancel()
        if (_state.value.isActive) {
            _state.update {
                it.copy(phase = AgentPhase.CANCELLED, finishedAt = System.currentTimeMillis())
            }
        }
    }

    /**
     * 启动一次运行。[history] 为 (role, content) 形式的近期对话；
     * [onAnswer] 在成功结束时回调最终答复（可能在 IO 线程，调用方需用线程安全的状态更新）。
     */
    fun start(
        goal: String,
        history: List<Pair<String, String>> = emptyList(),
        sharedImages: List<String> = emptyList(),
        scope: CoroutineScope,
        onAnswer: (String) -> Unit = {}
    ): Job? {
        if (goal.isBlank() || _state.value.isActive) return null
        val runId = System.currentTimeMillis()
        _state.value = AgentRunState(
            runId = runId,
            phase = AgentPhase.PLANNING,
            goal = goal,
            startedAt = runId,
            maxIterations = maxIterations
        )
        job = scope.launch(Dispatchers.IO) {
            execute(goal, history, sharedImages, onAnswer)
        }
        return job
    }

    private suspend fun execute(
        goal: String,
        history: List<Pair<String, String>>,
        sharedImages: List<String>,
        onAnswer: (String) -> Unit
    ) {
        val registry = environment.registry
        val digest = environment.digest(history, sharedImages)
        val instructions = AgentProtocol.instructions(registry.specs, digest)
        val transcript = mutableListOf<String>()
        var invalidRetries = 0
        var networkRetried = false

        try {
            withTimeout(overallTimeoutMs) {
                while (currentCoroutineContext().isActive) {
                    val iteration = _state.value.iteration + 1
                    if (iteration > maxIterations) {
                        val answer = summarize(transcript, goal)
                        complete(answer, onAnswer)
                        return@withTimeout
                    }
                    _state.update {
                        it.copy(
                            iteration = iteration,
                            phase = if (iteration == 1) AgentPhase.PLANNING else AgentPhase.EXECUTING
                        )
                    }

                    when (val result = llm.complete(
                        instructions,
                        buildPrompt(goal, transcript)
                    )) {
                        is AiAgent.AiResult.Failure -> {
                            if (result.kind == AiAgent.ErrorKind.NETWORK && !networkRetried) {
                                networkRetried = true
                                continue
                            }
                            fail(errorText(result))
                            return@withTimeout
                        }

                        is AiAgent.AiResult.Success -> {
                            when (val action = AgentProtocol.parseAction(result.text)) {
                                is AgentAction.Plan -> {
                                    _state.update { it.copy(plan = action.steps) }
                                    transcript += "已制定计划：${action.steps.joinToString(" → ")}"
                                }

                                is AgentAction.ToolCall -> {
                                    runTool(action, registry, sharedImages, transcript)
                                }

                                is AgentAction.Final -> {
                                    complete(action.answer, onAnswer)
                                    return@withTimeout
                                }

                                is AgentAction.Invalid -> {
                                    invalidRetries++
                                    if (invalidRetries >= 2) {
                                        // 模型始终不遵守协议：把原始输出作为答复，避免用户空等
                                        complete(result.text, onAnswer)
                                        return@withTimeout
                                    }
                                    transcript += "上一次输出无法解析（${action.reason}）。" +
                                        "请严格只输出一个 JSON 对象。"
                                }
                            }
                        }
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            fail("执行超时（${overallTimeoutMs / 1000} 秒）。已完成 ${_state.value.steps.size} 步，可缩小目标后重试。")
        } catch (e: CancellationException) {
            _state.update {
                it.copy(phase = AgentPhase.CANCELLED, finishedAt = System.currentTimeMillis())
            }
            throw e
        } catch (e: Exception) {
            fail("运行异常：${e.localizedMessage ?: e.javaClass.simpleName}")
        }
    }

    /** 执行单个工具：先校验，再执行，最后把观察写回状态与上下文。 */
    private suspend fun runTool(
        call: AgentAction.ToolCall,
        registry: ToolRegistry,
        sharedImages: List<String>,
        transcript: MutableList<String>
    ) {
        val index = _state.value.steps.size + 1
        val startedAt = System.currentTimeMillis()
        _state.update {
            it.copy(
                steps = it.steps + AgentStep(
                    index = index,
                    tool = call.tool,
                    summary = registry.summarize(call),
                    startedAt = startedAt
                )
            )
        }
        val invalid = registry.validate(call)
        val result = if (invalid != null) {
            ToolResult.error(invalid)
        } else {
            environment.execute(call, sharedImages)
        }
        val observation = result.output.take(AgentProtocol.MAX_OBSERVATION_CHARS)
        _state.update { st ->
            st.copy(
                steps = st.steps.map { step ->
                    if (step.index != index) step else step.copy(
                        status = if (result.ok) StepStatus.OK else StepStatus.ERROR,
                        observation = observation,
                        durationMs = System.currentTimeMillis() - startedAt
                    )
                }
            )
        }
        transcript += "第 $index 步调用 ${call.tool}（${call.args}）" +
            (if (result.ok) "成功" else "失败") + "：\n$observation"
    }

    private fun buildPrompt(goal: String, transcript: List<String>): String = buildString {
        append("用户目标：").append(goal)
        if (transcript.isEmpty()) {
            append("\n\n还没有执行任何步骤。请先判断是否需要计划或直接调用工具。")
        } else {
            append("\n\n已发生的计划与工具观察（按时间顺序）：\n")
            transcript.forEach { append(it).append("\n\n") }
            append("请根据以上观察决定下一步；信息足够就输出 final。")
        }
    }

    /** 达到步数上限时的收尾：请模型基于已有观察直接作答，失败则给出观察摘要。 */
    private suspend fun summarize(transcript: List<String>, goal: String): String {
        val fallback = buildString {
            append("我已围绕「").append(goal).append("」执行了 ")
                .append(_state.value.steps.size).append(" 步，达到步数上限。目前获得的信息：\n")
            _state.value.steps.takeLast(3).forEach {
                append("- ").append(it.tool).append("：").append(it.observation.take(300)).append('\n')
            }
        }
        if (transcript.isEmpty()) return fallback
        _state.update { it.copy(phase = AgentPhase.RESPONDING) }
        val result = llm.complete(
            "你是拾光智能体，请直接给出结论性答复，不要输出 JSON。",
            "用户目标：$goal\n\n已有观察：\n${transcript.takeLast(4).joinToString("\n")}" +
                "\n\n请不要再调用工具，直接基于以上信息给出中文最终答复。"
        )
        return when (result) {
            is AiAgent.AiResult.Success -> {
                (AgentProtocol.parseAction(result.text) as? AgentAction.Final)?.answer ?: result.text
            }
            is AiAgent.AiResult.Failure -> fallback
        }
    }

    private fun errorText(result: AiAgent.AiResult.Failure): String = when (result.kind) {
        AiAgent.ErrorKind.NOT_CONFIGURED -> "AI 未配置，请先在设置中填写 API 地址与密钥。"
        AiAgent.ErrorKind.HTTP -> "模型服务返回 ${result.httpCode}：${result.reason.take(200)}"
        AiAgent.ErrorKind.NETWORK -> "网络请求失败：${result.reason}"
        AiAgent.ErrorKind.EMPTY -> "模型没有返回内容，请重试。"
        AiAgent.ErrorKind.CANCELLED -> "已取消"
    }

    private fun complete(answer: String, onAnswer: (String) -> Unit) {
        _state.update {
            it.copy(
                phase = AgentPhase.COMPLETED,
                answer = answer,
                finishedAt = System.currentTimeMillis()
            )
        }
        onAnswer(answer)
    }

    private fun fail(message: String) {
        _state.update {
            it.copy(
                phase = AgentPhase.FAILED,
                error = message,
                finishedAt = System.currentTimeMillis()
            )
        }
    }
}
