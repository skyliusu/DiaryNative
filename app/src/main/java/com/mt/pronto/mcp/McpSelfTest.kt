package com.mt.pronto.mcp

import com.mt.pronto.aiframework.mcp.McpConfig
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket

data class McpSelfTestResult(val ok: Boolean, val message: String)

/**
 * 设置页自检：直接用 loopback socket 走一遍 initialize + tools/list。
 *
 * 不走 HttpURLConnection，避免应用自身的明文流量策略影响自检结果；
 * 只验证拾光服务、端口、Token 和工具目录，不代表 MiAIPlus 已注入小爱。
 */
object McpSelfTest {

    fun run(
        port: Int,
        token: String,
        // 服务端路径可由设置页配置，自检必须打到同一个路径上，否则改完 path 自检必然误报
        path: String = McpConfig.DEFAULT_PATH,
        allowLan: Boolean = false
    ): McpSelfTestResult {
        val mcpPath = McpConfig(httpPort = port, httpPath = path, allowLan = allowLan)
            .normalized()
            .httpPath
        return try {
            val init = post(
                port = port,
                path = mcpPath,
                token = token,
                body = """{"jsonrpc":"2.0","id":"self-init","method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"拾光自检","version":"1"}}}""",
                session = null
            )
            if (init.code == 401) {
                return McpSelfTestResult(false, "Token 不一致：请复制设置页当前 Token，并重启 MCP 服务")
            }
            if (init.code != 200) {
                return McpSelfTestResult(false, "MCP 返回 HTTP ${init.code}，请确认端口未被占用")
            }
            val initJson = JSONObject(init.body)
            val initResult = initJson.optJSONObject("result")
                ?: return McpSelfTestResult(false, "initialize 响应缺少 result")
            val protocol = initResult.optString("protocolVersion")
            if (protocol != "2025-11-25") {
                return McpSelfTestResult(false, "协议协商失败：返回 $protocol")
            }
            val session = init.sessionId
                ?: return McpSelfTestResult(false, "initialize 未返回 Mcp-Session-Id")

            val list = post(
                port = port,
                path = mcpPath,
                token = token,
                body = """{"jsonrpc":"2.0","id":"self-list","method":"tools/list","params":{}}""",
                session = session
            )
            if (list.code != 200) {
                return McpSelfTestResult(false, "tools/list 返回 HTTP ${list.code}")
            }
            val tools = JSONObject(list.body)
                .optJSONObject("result")
                ?.optJSONArray("tools")
                ?: return McpSelfTestResult(false, "tools/list 响应缺少工具目录")
            if (tools.length() == 0) {
                return McpSelfTestResult(false, "服务已连通，但没有返回任何工具")
            }
            val names = (0 until tools.length()).mapNotNull { index ->
                tools.optJSONObject(index)?.optString("name")?.takeIf { it.isNotBlank() }
            }

            // 资源通道同样要通：工具挡住隐私但资源漏出是真实存在的风险面
            val resourceSummary = probeResources(port, mcpPath, token, session)

            McpSelfTestResult(
                true,
                "服务正常：协议 $protocol，工具 ${tools.length()} 个（${names.joinToString("、")}）$resourceSummary"
            )
        } catch (e: Exception) {
            val reason = when {
                e is java.net.ConnectException -> "服务未启动，或端口不是 ${port}"
                e is java.net.SocketTimeoutException -> "连接超时"
                else -> e.localizedMessage ?: e.javaClass.simpleName
            }
            McpSelfTestResult(false, "连接失败：$reason")
        }
    }

    /**
     * 探测 resources/list。没有资源时返回空串（旧版本或不声明资源能力的服务不算失败）。
     * 只报数量和 URI，不读正文——自检不该把记忆内容打到日志或界面上。
     */
    private fun probeResources(port: Int, path: String, token: String, session: String): String {
        val response = post(
            port = port,
            path = path,
            token = token,
            body = """{"jsonrpc":"2.0","id":"self-res","method":"resources/list","params":{}}""",
            session = session
        )
        if (response.code != 200) return ""
        val resources = JSONObject(response.body)
            .optJSONObject("result")
            ?.optJSONArray("resources")
            ?: return ""
        if (resources.length() == 0) return ""
        val uris = (0 until resources.length()).mapNotNull { index ->
            resources.optJSONObject(index)?.optString("uri")?.takeIf { it.isNotBlank() }
        }
        return "，资源 ${resources.length()} 个（${uris.joinToString("、")}）"
    }

    private data class HttpResponse(
        val code: Int,
        val body: String,
        val sessionId: String?
    )

    private fun post(port: Int, path: String, token: String, body: String, session: String?): HttpResponse {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", port), 3_000)
            socket.soTimeout = 5_000
            val payload = body.toByteArray(Charsets.UTF_8)
            val head = buildString {
                append("POST $path HTTP/1.1\r\n")
                append("Host: 127.0.0.1:").append(port).append("\r\n")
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
            socket.getOutputStream().apply {
                write(head.toByteArray(Charsets.ISO_8859_1))
                write(payload)
                flush()
            }
            val raw = socket.getInputStream().readBytes()
            val separator = indexOf(raw, byteArrayOf(13, 10, 13, 10))
            if (separator < 0) {
                return HttpResponse(0, "", null)
            }
            val headText = String(raw, 0, separator, Charsets.ISO_8859_1)
            val lines = headText.split("\r\n")
            val code = lines.firstOrNull()
                ?.split(' ')
                ?.getOrNull(1)
                ?.toIntOrNull()
                ?: 0
            val headers = mutableMapOf<String, String>()
            lines.drop(1).forEach { line ->
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] =
                        line.substring(colon + 1).trim()
                }
            }
            val bodyText = String(
                raw,
                separator + 4,
                raw.size - separator - 4,
                Charsets.UTF_8
            )
            return HttpResponse(code, bodyText, headers["mcp-session-id"])
        }
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || haystack.size < needle.size) return -1
        for (i in 0..haystack.size - needle.size) {
            var match = true
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) {
                    match = false
                    break
                }
            }
            if (match) return i
        }
        return -1
    }
}
