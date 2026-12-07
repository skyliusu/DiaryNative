package com.mt.pronto.mcp

import com.mt.pronto.agent.ToolResult
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

class McpServerTest {

    private lateinit var server: McpServer

    private class FakeBackend : McpToolBackend {
        override fun tools(): List<McpToolInfo> = listOf(
            McpToolInfo(
                name = "memory_search",
                description = "搜索记忆",
                inputSchema = JSONObject().apply {
                    put("type", "object")
                    put(
                        "properties",
                        JSONObject().put("query", JSONObject().put("type", "string"))
                    )
                    put("required", JSONArray().put("query"))
                },
                annotations = JSONObject().put("readOnlyHint", true)
            )
        )

        /** 声明一条资源，用来验证 resources/list 与 resources/read 的协议往返。 */
        override fun resources(): List<McpResourceInfo> = listOf(
            McpResourceInfo(
                uri = "memory://index",
                name = "记忆索引",
                description = "可见记忆索引",
                mimeType = "application/json",
                read = { """[{"id":1,"title":"咖啡"}]""" },
            ),
            McpResourceInfo(
                uri = "memory://broken",
                name = "故意失败",
                description = "读取时抛错，验证错误不会打崩会话",
                mimeType = "text/plain",
                read = { error("boom") },
            ),
        )

        override suspend fun call(name: String, arguments: JSONObject): ToolResult =
            if (name == "memory_search") {
                ToolResult.ok("找到记忆：${arguments.optString("query")}")
            } else {
                ToolResult.error("unknown")
            }
    }

    @Before
    fun setUp() {
        server = McpServer(
            port = 0,
            token = TOKEN,
            allowLan = false,
            backend = FakeBackend(),
            serverVersion = "test-version"
        )
        server.start()
    }

    @After
    fun tearDown() {
        server.stop()
    }

    @Test
    fun initializeNegotiatesProtocolAndSession() {
        val response = initialize()
        assertEquals(200, response.code)
        val body = JSONObject(response.body)
        assertEquals("2025-11-25", body.getJSONObject("result").getString("protocolVersion"))
        assertEquals(
            "test-version",
            body.getJSONObject("result").getJSONObject("serverInfo").getString("version")
        )
        assertTrue(body.getJSONObject("result").getJSONObject("capabilities").has("tools"))
        assertNotNull(response.sessionId)
    }

    @Test
    fun toolsListReturnsSearchToolSchema() {
        val session = session()
        val response = post(
            """{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}""",
            sessionId = session
        )
        assertEquals(200, response.code)
        val tools = JSONObject(response.body).getJSONObject("result").getJSONArray("tools")
        assertEquals(1, tools.length())
        val tool = tools.getJSONObject(0)
        assertEquals("memory_search", tool.getString("name"))
        assertEquals(
            "string",
            tool.getJSONObject("inputSchema").getJSONObject("properties")
                .getJSONObject("query").getString("type")
        )
    }

    @Test
    fun toolsCallReturnsMcpTextContent() {
        val session = session()
        val response = post(
            """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"memory_search","arguments":{"query":"咖啡"}}}""",
            sessionId = session
        )
        assertEquals(200, response.code)
        val result = JSONObject(response.body).getJSONObject("result")
        assertFalse(result.getBoolean("isError"))
        assertEquals(
            "找到记忆：咖啡",
            result.getJSONArray("content").getJSONObject(0).getString("text")
        )
    }

    @Test
    fun missingBearerTokenIsRejected() {
        val response = post(
            """{"jsonrpc":"2.0","id":4,"method":"ping","params":{}}""",
            auth = false
        )
        assertEquals(401, response.code)
        assertTrue(response.body.contains("missing"))
    }

    @Test
    fun wrongBearerTokenIsRejected() {
        val response = post(
            """{"jsonrpc":"2.0","id":5,"method":"ping","params":{}}""",
            authHeader = "Bearer wrong-token"
        )
        assertEquals(401, response.code)
        assertTrue(response.body.contains("mismatch"))
    }

    @Test
    fun initializedNotificationReturns202WithoutBody() {
        val session = session()
        val response = post(
            """{"jsonrpc":"2.0","method":"notifications/initialized","params":{}}""",
            sessionId = session
        )
        assertEquals(202, response.code)
        assertTrue(
            "code=${response.code} len=${response.body.length} body=[${response.body}]",
            response.body.isBlank()
        )
    }

    @Test
    fun secondProtocolVersionIsEchoedExactly() {
        val response = post(
            """{"jsonrpc":"2.0","id":6,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"test","version":"1"}}}"""
        )
        assertEquals("body=${response.body}", 200, response.code)
        val json = JSONObject(response.body)
        if (json.has("error")) {
            assertTrue("unsupported 2025-06-18: ${response.body}", false)
        }
        assertEquals(
            "2025-06-18",
            json.getJSONObject("result").getString("protocolVersion")
        )
    }

    /**
     * 复刻 MiAIPlus / 官方客户端行为：独立建连、初始化、202 通知、session 回传、
     * tools/list、tools/call。协议细节由官方 Kotlin SDK 负责。
     */
    @Test
    fun miaiplusDocumentedHandshakeSequenceCompletes() {
        val selected = "2025-11-25"
        val init = post(
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"$selected","capabilities":{},"clientInfo":{"name":"MiAIPlus","version":"test"}}}"""
        )
        assertEquals(200, init.code)
        val initResult = JSONObject(init.body).getJSONObject("result")
        assertEquals(selected, initResult.getString("protocolVersion"))
        assertTrue(initResult.getJSONObject("capabilities").has("tools"))
        val session = init.sessionId
        assertNotNull(session)

        val notify = post(
            """{"jsonrpc":"2.0","method":"notifications/initialized","params":{}}""",
            sessionId = session
        )
        assertEquals(202, notify.code)
        assertTrue(
            "code=${notify.code} len=${notify.body.length} body=[${notify.body}]",
            notify.body.isBlank()
        )

        val list = post(
            """{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}""",
            sessionId = session
        )
        assertEquals(200, list.code)
        assertTrue(JSONObject(list.body).getJSONObject("result").getJSONArray("tools").length() >= 1)

        val call = post(
            """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"memory_search","arguments":{"query":"测试"}}}""",
            sessionId = session
        )
        assertEquals(200, call.code)
        val callResult = JSONObject(call.body).getJSONObject("result")
        assertFalse(callResult.getBoolean("isError"))
        assertTrue(
            callResult.getJSONArray("content").getJSONObject(0).getString("text").isNotBlank()
        )
    }

    @Test
    fun selfTestInitializesAndListsTools() {
        val result = McpSelfTest.run(server.boundPort, TOKEN)
        assertTrue(result.message, result.ok)
        assertTrue(result.message.contains("memory_search"))
        // 自检同时覆盖资源通道
        assertTrue(result.message, result.message.contains("memory://index"))
    }

    @Test
    fun resourceCapabilityIsDeclaredWhenBackendHasResources() {
        val body = JSONObject(initialize().body).getJSONObject("result")
        assertTrue(body.getJSONObject("capabilities").has("resources"))
    }

    @Test
    fun resourcesListReturnsDeclaredUris() {
        val session = session()
        val response = post(
            """{"jsonrpc":"2.0","id":7,"method":"resources/list","params":{}}""",
            sessionId = session
        )
        assertEquals(200, response.code)
        val resources = JSONObject(response.body).getJSONObject("result").getJSONArray("resources")
        val uris = (0 until resources.length()).map { resources.getJSONObject(it).getString("uri") }
        assertTrue("uris=$uris", uris.contains("memory://index"))
    }

    @Test
    fun resourcesReadReturnsTextContentWithRequestedUri() {
        val session = session()
        val response = post(
            """{"jsonrpc":"2.0","id":8,"method":"resources/read","params":{"uri":"memory://index"}}""",
            sessionId = session
        )
        assertEquals(200, response.code)
        val contents = JSONObject(response.body)
            .getJSONObject("result")
            .getJSONArray("contents")
            .getJSONObject(0)
        assertEquals("memory://index", contents.getString("uri"))
        assertEquals("application/json", contents.getString("mimeType"))
        assertTrue(contents.getString("text").contains("咖啡"))
    }

    @Test
    fun resourcesReadFailureStaysInsideJsonRpcError() {
        val session = session()
        val response = post(
            """{"jsonrpc":"2.0","id":9,"method":"resources/read","params":{"uri":"memory://broken"}}""",
            sessionId = session
        )
        // 读取器抛错只应产生 JSON-RPC error，服务本身仍然可用
        assertTrue("code=${response.code} body=${response.body}", response.body.contains("error"))
        assertTrue(response.body.contains("boom"))

        // 会话没有被打崩：紧接着的 tools/list 依然正常
        val after = post(
            """{"jsonrpc":"2.0","id":10,"method":"tools/list","params":{}}""",
            sessionId = session
        )
        assertEquals(200, after.code)
        assertTrue(JSONObject(after.body).getJSONObject("result").has("tools"))
    }

    private fun initialize(): Response = post(
        """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"test","version":"1"}}}"""
    )

    private fun session(): String {
        val response = initialize()
        assertEquals(200, response.code)
        return requireNotNull(response.sessionId)
    }

    private data class Response(
        val code: Int,
        val body: String,
        val sessionId: String?
    )

    private fun post(
        json: String,
        auth: Boolean = true,
        authHeader: String? = null,
        sessionId: String? = null
    ): Response {
        val connection = URL("http://127.0.0.1:${server.boundPort}/mcp")
            .openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.connectTimeout = 3_000
        connection.readTimeout = 8_000
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Accept", "application/json, text/event-stream")
        if (sessionId != null) {
            connection.setRequestProperty("MCP-Protocol-Version", "2025-11-25")
            connection.setRequestProperty("Mcp-Session-Id", sessionId)
        }
        if (authHeader != null) {
            connection.setRequestProperty("Authorization", authHeader)
        } else if (auth) {
            connection.setRequestProperty("Authorization", "Bearer $TOKEN")
        }
        connection.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        val session = connection.getHeaderField("Mcp-Session-Id")
        connection.disconnect()
        return Response(code, body, session)
    }

    private companion object {
        const val TOKEN = "test-token"
    }
}
