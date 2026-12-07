package com.mt.pronto.mcp

import com.mt.pronto.agent.ToolResult
import com.mt.pronto.aiframework.mcp.McpConfig
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.OutputStream
import java.net.Socket

/**
 * 自定义路径的协议往返：服务端监听路径必须完全由 McpConfig 决定。
 *
 * 这条路径以前是硬编码 "/mcp"，设置页虽然能改 path 却只影响显示文案——
 * 典型的「配置能改但没人读」。这里从配置侧写死一个非默认路径，
 * 再断言默认路径打不通、自定义路径能完成 initialize。
 */
class McpServerPathTest {

    private lateinit var server: McpServer

    private val token = "path-token"

    private val customPath = "/custom-mcp-endpoint"

    @Before
    fun setUp() {
        server = McpServer(
            port = 0,
            token = token,
            allowLan = false,
            backend = NoopBackend(),
            serverVersion = "test-version",
            config = McpConfig(httpPort = 0, httpPath = customPath)
        )
        server.start()
    }

    @After
    fun tearDown() {
        server.stop()
    }

    @Test
    fun customPathServesInitialize() {
        val response = post(path = customPath, body = initializeBody(), session = null)
        assertEquals(200, response.code)
        assertEquals(
            "2025-11-25",
            JSONObject(response.body).getJSONObject("result").getString("protocolVersion")
        )
    }

    @Test
    fun defaultPathIsNotServedWhenConfiguredDifferently() {
        val response = post(path = "/mcp", body = initializeBody(), session = null)
        // Ktor 对未注册路由返回 404；关键是它绝不能是 200（那意味着配置没生效）
        assertTrue("code=${response.code}", response.code == 404 || response.code == 400)
    }

    private fun initializeBody() =
        """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"path-test","version":"1"}}}"""

    private data class HttpResponse(val code: Int, val body: String)

    private fun post(path: String, body: String, session: String?): HttpResponse {
        Socket().use { socket ->
            socket.connect(java.net.InetSocketAddress("127.0.0.1", server.boundPort), 3_000)
            socket.soTimeout = 5_000
            val payload = body.toByteArray(Charsets.UTF_8)
            val head = buildString {
                append("POST $path HTTP/1.1\r\n")
                append("Host: 127.0.0.1:").append(server.boundPort).append("\r\n")
                append("Content-Type: application/json; charset=utf-8\r\n")
                append("Accept: application/json, text/event-stream\r\n")
                append("Authorization: Bearer ").append(token).append("\r\n")
                if (session != null) {
                    append("Mcp-Session-Id: ").append(session).append("\r\n")
                    append("MCP-Protocol-Version: 2025-11-25\r\n")
                }
                append("Connection: close\r\n")
                append("Content-Length: ").append(payload.size).append("\r\n\r\n")
            }
            writeAll(socket, head, payload)
            val raw = socket.getInputStream().readBytes()
            val separator = indexOf(raw, byteArrayOf(13, 10, 13, 10))
            if (separator < 0) return HttpResponse(0, "")
            val headText = String(raw, 0, separator, Charsets.ISO_8859_1)
            val code = headText.split("\r\n").firstOrNull()
                ?.split(' ')?.getOrNull(1)?.toIntOrNull() ?: 0
            val bodyText = String(raw, separator + 4, raw.size - separator - 4, Charsets.UTF_8)
            return HttpResponse(code, bodyText)
        }
    }

    private fun writeAll(socket: Socket, head: String, payload: ByteArray) {
        val out: OutputStream = socket.getOutputStream()
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        out.write(payload)
        out.flush()
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || haystack.size < needle.size) return -1
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private class NoopBackend : McpToolBackend {
        override fun tools(): List<McpToolInfo> = listOf(
            McpToolInfo(
                name = "memory_search",
                description = "搜索记忆",
                inputSchema = JSONObject()
                    .put("type", "object")
                    .put("properties", JSONObject().put("query", JSONObject().put("type", "string")))
                    .put("required", org.json.JSONArray().put("query")),
                annotations = JSONObject().put("readOnlyHint", true)
            )
        )

        override suspend fun call(name: String, arguments: JSONObject): ToolResult =
            ToolResult.ok("ok")
    }
}
