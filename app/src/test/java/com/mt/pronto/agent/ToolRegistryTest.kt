package com.mt.pronto.agent

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolRegistryTest {

    private class FakeTool(
        name: String,
        override val requiredArgs: List<String> = emptyList()
    ) : AgentTool {
        override val spec = ToolSpec(name, "测试工具", """{"q":"x"}""")
        override suspend fun run(args: JSONObject, ctx: AgentContext): ToolResult =
            ToolResult.ok("ok:${args.optString("q")}")
    }

    @Test
    fun `未知工具被拦截并给出可用工具`() {
        val registry = ToolRegistry(listOf(FakeTool("memory_search", listOf("q"))))
        val error = registry.validate(
            AgentAction.ToolCall("unknown_tool", JSONObject())
        )
        assertNotNull(error)
        assertTrue(error!!.contains("未知工具"))
        assertTrue(error.contains("memory_search"))
    }

    @Test
    fun `缺少必填参数被拦截`() {
        val registry = ToolRegistry(listOf(FakeTool("memory_search", listOf("q"))))
        val error = registry.validate(AgentAction.ToolCall("memory_search", JSONObject()))
        assertNotNull(error)
        assertTrue(error!!.contains("缺少必填参数"))
    }

    @Test
    fun `空白参数同样视为缺失`() {
        val registry = ToolRegistry(listOf(FakeTool("memory_search", listOf("q"))))
        val args = JSONObject().put("q", "   ")
        assertNotNull(registry.validate(AgentAction.ToolCall("memory_search", args)))
    }

    @Test
    fun `参数齐全时校验通过`() {
        val registry = ToolRegistry(listOf(FakeTool("memory_search", listOf("q"))))
        val args = JSONObject().put("q", "会议")
        assertNull(registry.validate(AgentAction.ToolCall("memory_search", args)))
    }

    @Test
    fun `摘要优先使用调用原因`() {
        val registry = ToolRegistry(listOf(FakeTool("memory_search", listOf("q"))))
        val summary = registry.summarize(
            AgentAction.ToolCall("memory_search", JSONObject().put("q", "会议"), "检索会议记忆")
        )
        assertEquals("检索会议记忆", summary)
    }

    @Test
    fun `无原因时摘要包含参数`() {
        val registry = ToolRegistry(listOf(FakeTool("memory_search", listOf("q"))))
        val summary = registry.summarize(
            AgentAction.ToolCall("memory_search", JSONObject().put("q", "会议"))
        )
        assertTrue(summary.contains("memory_search"))
        assertTrue(summary.contains("会议"))
    }
}
