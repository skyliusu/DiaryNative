package com.mt.pronto.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentProtocolTest {

    @Test
    fun `解析纯 JSON 工具调用`() {
        val action = AgentProtocol.parseAction(
            """{"action":"tool","tool":"memory_search","args":{"query":"会议"},"reason":"检索记忆"}"""
        )
        assertTrue(action is AgentAction.ToolCall)
        action as AgentAction.ToolCall
        assertEquals("memory_search", action.tool)
        assertEquals("会议", action.args.optString("query"))
        assertEquals("检索记忆", action.reason)
    }

    @Test
    fun `解析带围栏与前后说明的输出`() {
        val raw = """
            好的，我先查一下记忆。
            ```json
            {"action":"tool","tool":"memory_list","args":{"limit":3}}
            ```
            以上。
        """.trimIndent()
        val action = AgentProtocol.parseAction(raw)
        assertTrue(action is AgentAction.ToolCall)
        assertEquals("memory_list", (action as AgentAction.ToolCall).tool)
    }

    @Test
    fun `解析 plan 并限制步数`() {
        val raw = """{"action":"plan","steps":["查记忆","查识记","总结","第四步","第五步","第六步"]}"""
        val action = AgentProtocol.parseAction(raw)
        assertTrue(action is AgentAction.Plan)
        assertEquals(5, (action as AgentAction.Plan).steps.size)
    }

    @Test
    fun `final 缺少 answer 判为非法`() {
        val action = AgentProtocol.parseAction("""{"action":"final"}""")
        assertTrue(action is AgentAction.Invalid)
    }

    @Test
    fun `非 JSON 输出降级为最终答复`() {
        val action = AgentProtocol.parseAction("我查完啦，你上次说的方案是 A。")
        assertTrue(action is AgentAction.Final)
        assertEquals("我查完啦，你上次说的方案是 A。", (action as AgentAction.Final).answer)
    }

    @Test
    fun `字符串内的花括号与转义引号不会截断 JSON`() {
        val raw = """{"action":"final","answer":"代码示例：if (x) { print(\"hi\") }"}"""
        val action = AgentProtocol.parseAction(raw)
        assertTrue(action is AgentAction.Final)
        assertEquals("代码示例：if (x) { print(\"hi\") }", (action as AgentAction.Final).answer)
    }

    @Test
    fun `未闭合 JSON 不会误解析`() {
        assertNull(AgentProtocol.extractJson("""{"action":"tool","tool":"x""""))
    }

    @Test
    fun `未知 action 判为非法`() {
        val action = AgentProtocol.parseAction("""{"action":"dance","args":{}}""")
        assertTrue(action is AgentAction.Invalid)
    }

    @Test
    fun `instructions 包含工具清单与协议`() {
        val instructions = AgentProtocol.instructions(
            listOf(ToolSpec("memory_search", "检索记忆", """{"query":"x"}""")),
            "记忆总数：3"
        )
        assertTrue(instructions.contains("memory_search"))
        assertTrue(instructions.contains("\"action\":\"tool\""))
        assertTrue(instructions.contains("记忆总数：3"))
    }

    @Test
    fun `historyDigest 截断长内容并只保留最近六条`() {
        val history = (1..8).map { "user" to "消息$it".repeat(200) }
        val digest = AgentProtocol.historyDigest(history)
        assertTrue(digest.contains("消息8"))
        assertTrue(!digest.contains("消息1"))
        assertTrue(digest.lines().size <= 6)
        assertTrue(digest.length < 6 * (AgentProtocol.MAX_HISTORY_CHARS + 10))
    }

    @Test
    fun `运行状态的活动与终态判定`() {
        assertTrue(AgentRunState(phase = AgentPhase.PLANNING).isActive)
        assertTrue(AgentRunState(phase = AgentPhase.EXECUTING).isActive)
        assertTrue(!AgentRunState(phase = AgentPhase.COMPLETED).isActive)
        assertTrue(AgentRunState(phase = AgentPhase.FAILED).isTerminal)
        assertTrue(!AgentRunState(phase = AgentPhase.IDLE).isTerminal)
    }
}
