package com.mt.pronto.mcp

import com.mt.pronto.agent.ToolResult
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 用官方 @modelcontextprotocol/sdk 探针（tools/mcp-probe）对真实 HTTP 服务做端到端握手。
 *
 * 环境缺失时自动跳过：本机没有 node、或未在 tools/mcp-probe 执行过 npm install。
 * 验证命令（在 tools/mcp-probe 下）：npm install && cd ../.. && gradlew :app:testDebugUnitTest
 */
class McpOfficialSdkProbeTest {

    private lateinit var server: McpServer

    private class FakeBackend : McpToolBackend {
        override fun tools(): List<McpToolInfo> = listOf(
            McpToolInfo(
                name = "memory_search",
                description = "搜索记忆",
                inputSchema = JSONObject().apply {
                    put("type", "object")
                    put("properties", JSONObject().put("query", JSONObject().put("type", "string")))
                    put("required", JSONArray().put("query"))
                },
                annotations = JSONObject()
            )
        )

        override suspend fun call(name: String, arguments: JSONObject): ToolResult =
            ToolResult.ok("探针命中：${arguments.optString("query")}")
    }

    @Before
    fun setUp() {
        server = McpServer(
            port = 0,
            token = TOKEN,
            allowLan = false,
            backend = FakeBackend(),
            serverVersion = "probe-version"
        )
        server.start()
    }

    @After
    fun tearDown() {
        server.stop()
    }

    @Test
    fun officialSdkCompletesInitializeListAndCall() {
        val probeDir = findProbeDir()
        Assume.assumeTrue("tools/mcp-probe 不存在，跳过探针", probeDir != null)
        Assume.assumeTrue(
            "未安装探针依赖（tools/mcp-probe/node_modules），跳过",
            File(probeDir!!, "node_modules/@modelcontextprotocol/sdk").isDirectory
        )

        val url = "http://127.0.0.1:${server.boundPort}/mcp"
        val process = ProcessBuilder("node", "probe.mjs", url, TOKEN)
            .directory(probeDir)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val finished = process.waitFor(60, TimeUnit.SECONDS)
        if (!finished) process.destroyForcibly()

        assertTrue("探针超时未结束：\n$output", finished)
        assertTrue("探针退出码 ${process.exitValue()}：\n$output", process.exitValue() == 0)
        assertTrue("缺少握手结果：\n$output", output.contains("PROBE connected"))
        assertTrue("缺少工具列表：\n$output", output.contains("PROBE tools: memory_search"))
        assertTrue("缺少 PASS：\n$output", output.contains("PROBE PASS"))
        assertEquals(0, process.exitValue())
    }

    /** 从测试工作目录向上找仓库根下的 tools/mcp-probe。 */
    private fun findProbeDir(): File? {
        var dir: File? = File(".").absoluteFile
        while (dir != null) {
            val candidate = File(dir, "tools/mcp-probe/probe.mjs")
            if (candidate.isFile) return File(dir, "tools/mcp-probe")
            dir = dir.parentFile
        }
        return null
    }

    private companion object {
        const val TOKEN = "probe-token"
    }
}
