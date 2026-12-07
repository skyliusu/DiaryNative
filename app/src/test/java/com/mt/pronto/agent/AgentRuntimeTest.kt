package com.mt.pronto.agent

import com.mt.pronto.AiAgent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Agent 核心循环的端到端测试：用脚本化 LLM + 假环境驱动，
 * 覆盖「计划 → 工具 → 答复」、步数上限、失败、降级与取消。
 */
class AgentRuntimeTest {

    private class FakeTool(
        override val spec: ToolSpec,
        private val result: ToolResult,
        override val requiredArgs: List<String> = emptyList()
    ) : AgentTool {
        override suspend fun run(args: JSONObject, ctx: AgentContext): ToolResult = result
    }

    private class FakeEnvironment(
        private val toolResult: ToolResult = ToolResult.ok("找到 1 条记忆：记忆 #3 A 方案")
    ) : AgentEnvironment {
        val executed = mutableListOf<AgentAction.ToolCall>()
        override val registry = ToolRegistry(
            listOf(
                FakeTool(
                    ToolSpec("memory_search", "检索记忆", """{"query":"x"}"""),
                    toolResult,
                    requiredArgs = listOf("query")
                )
            )
        )

        override fun digest(history: List<Pair<String, String>>, sharedImages: List<String>): String =
            "测试环境：记忆总数 3"

        override suspend fun execute(
            call: AgentAction.ToolCall,
            sharedImages: List<String>
        ): ToolResult {
            executed.add(call)
            return toolResult
        }
    }

    private class ScriptedLlm(private val responses: List<AiAgent.AiResult>) : AgentLlm {
        var calls = 0
            private set

        override suspend fun complete(
            systemPrompt: String,
            userPrompt: String
        ): AiAgent.AiResult {
            val response = responses[minOf(calls, responses.lastIndex)]
            calls++
            return response
        }
    }

    private fun toolCall(name: String, args: String = """{"query":"会议"}"""): String =
        """{"action":"tool","tool":"$name","args":$args,"reason":"检索记忆"}"""

    @Test
    fun `完整流程-工具调用后给出最终答复`() = runBlocking {
        val env = FakeEnvironment()
        val llm = ScriptedLlm(
            listOf(
                AiAgent.AiResult.Success(toolCall("memory_search")),
                AiAgent.AiResult.Success("""{"action":"final","answer":"你上次记的是 A 方案。"}""")
            )
        )
        val runtime = AgentRuntime(env, llm, maxIterations = 4)
        var answer = ""
        val job = runtime.start(
            goal = "我之前记的会议结论是什么",
            scope = this,
            onAnswer = { answer = it }
        )
        assertNotNull(job)
        job!!.join()

        val state = runtime.state.value
        assertEquals(AgentPhase.COMPLETED, state.phase)
        assertEquals("你上次记的是 A 方案。", state.answer)
        assertEquals("你上次记的是 A 方案。", answer)
        assertEquals(1, state.steps.size)
        assertEquals(StepStatus.OK, state.steps.first().status)
        assertTrue(state.steps.first().observation.contains("A 方案"))
        assertEquals(1, env.executed.size)
        assertEquals("会议", env.executed.first().args.optString("query"))
        assertEquals(2, llm.calls)
    }

    @Test
    fun `计划会被记录并继续执行`() = runBlocking {
        val env = FakeEnvironment()
        val llm = ScriptedLlm(
            listOf(
                AiAgent.AiResult.Success(
                    """{"action":"plan","steps":["检索记忆","整理结论"]}"""
                ),
                AiAgent.AiResult.Success(toolCall("memory_search")),
                AiAgent.AiResult.Success("""{"action":"final","answer":"结论是 A。"}""")
            )
        )
        val runtime = AgentRuntime(env, llm, maxIterations = 5)
        runtime.start("帮我回顾会议", scope = this)!!.join()

        val state = runtime.state.value
        assertEquals(listOf("检索记忆", "整理结论"), state.plan)
        assertEquals(AgentPhase.COMPLETED, state.phase)
        assertEquals(3, llm.calls)
    }

    @Test
    fun `达到步数上限会收尾而不是死循环`() = runBlocking {
        val env = FakeEnvironment()
        val llm = ScriptedLlm(listOf(AiAgent.AiResult.Success(toolCall("memory_search"))))
        val runtime = AgentRuntime(env, llm, maxIterations = 2)
        runtime.start("一直查下去", scope = this)!!.join()

        val state = runtime.state.value
        assertEquals(AgentPhase.COMPLETED, state.phase)
        assertEquals(2, state.steps.size)
        assertTrue(state.answer.isNotBlank())
        assertEquals(3, llm.calls) // 2 步工具 + 1 次收尾总结
    }

    @Test
    fun `模型服务失败时进入失败态并保留原因`() = runBlocking {
        val env = FakeEnvironment()
        val llm = ScriptedLlm(
            listOf(AiAgent.AiResult.Failure(AiAgent.ErrorKind.HTTP, "server error", 500))
        )
        val runtime = AgentRuntime(env, llm, maxIterations = 3)
        runtime.start("你好", scope = this)!!.join()

        val state = runtime.state.value
        assertEquals(AgentPhase.FAILED, state.phase)
        assertTrue(state.error.contains("500"))
        assertTrue(state.steps.isEmpty())
    }

    @Test
    fun `工具失败会被记录为 ERROR 且循环继续`() = runBlocking {
        val env = FakeEnvironment(ToolResult.error("索引损坏"))
        val llm = ScriptedLlm(
            listOf(
                AiAgent.AiResult.Success(toolCall("memory_search")),
                AiAgent.AiResult.Success("""{"action":"final","answer":"检索暂时不可用。"}""")
            )
        )
        val runtime = AgentRuntime(env, llm, maxIterations = 3)
        runtime.start("查一下", scope = this)!!.join()

        val state = runtime.state.value
        assertEquals(StepStatus.ERROR, state.steps.first().status)
        assertTrue(state.steps.first().observation.contains("索引损坏"))
        assertEquals(AgentPhase.COMPLETED, state.phase)
        assertEquals("检索暂时不可用。", state.answer)
    }

    @Test
    fun `缺少参数的工具调用被拦截且不触达工具`() = runBlocking {
        val env = FakeEnvironment()
        val llm = ScriptedLlm(
            listOf(
                AiAgent.AiResult.Success("""{"action":"tool","tool":"memory_search","args":{}}"""),
                AiAgent.AiResult.Success("""{"action":"final","answer":"换个问法。"}""")
            )
        )
        val runtime = AgentRuntime(env, llm, maxIterations = 3)
        runtime.start("查一下", scope = this)!!.join()

        assertEquals(0, env.executed.size)
        assertEquals(StepStatus.ERROR, runtime.state.value.steps.first().status)
        assertTrue(runtime.state.value.steps.first().observation.contains("缺少必填参数"))
    }

    @Test
    fun `非 JSON 输出降级为最终答复`() = runBlocking {
        val llm = ScriptedLlm(listOf(AiAgent.AiResult.Success("我记得你说过 A 方案。")))
        val runtime = AgentRuntime(FakeEnvironment(), llm)
        runtime.start("之前说了什么", scope = this)!!.join()

        assertEquals(AgentPhase.COMPLETED, runtime.state.value.phase)
        assertEquals("我记得你说过 A 方案。", runtime.state.value.answer)
        assertEquals(1, llm.calls)
    }

    @Test
    fun `连续非法协议时用原始输出兜底`() = runBlocking {
        val llm = ScriptedLlm(
            listOf(AiAgent.AiResult.Success("""{"action":"dance"}"""))
        )
        val runtime = AgentRuntime(FakeEnvironment(), llm, maxIterations = 4)
        runtime.start("跳个舞", scope = this)!!.join()

        val state = runtime.state.value
        assertEquals(AgentPhase.COMPLETED, state.phase)
        assertTrue(state.answer.contains("dance"))
        assertEquals(2, llm.calls)
    }

    @Test
    fun `取消运行会进入 CANCELLED 且不再回调答案`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val slowLlm = AgentLlm { _, _ ->
            gate.await()
            AiAgent.AiResult.Success("""{"action":"final","answer":"迟到的答案"}""")
        }
        val runtime = AgentRuntime(FakeEnvironment(), slowLlm)
        var answer = ""
        val job = runtime.start("慢任务", scope = this, onAnswer = { answer = it })!!

        withTimeout(2_000) {
            while (runtime.state.value.iteration < 1) delay(10)
        }
        runtime.cancel()
        job.join()
        gate.complete(Unit)

        assertEquals(AgentPhase.CANCELLED, runtime.state.value.phase)
        assertEquals("", answer)
    }

    @Test
    fun `空白目标不会启动运行`() = runBlocking {
        val runtime = AgentRuntime(FakeEnvironment(), ScriptedLlm(listOf()))
        val job = runtime.start("   ", scope = this)
        assertEquals(null, job)
        assertEquals(AgentPhase.IDLE, runtime.state.value.phase)
    }
}
