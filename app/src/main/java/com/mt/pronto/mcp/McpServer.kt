package com.mt.pronto.mcp

import android.content.Context
import com.mt.pronto.BuildConfig
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.response.respondText
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import io.modelcontextprotocol.kotlin.sdk.server.mcpStreamableHttp
import com.mt.pronto.aiframework.mcp.McpConfig
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ReadResourceResult
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.TextResourceContents
import io.modelcontextprotocol.kotlin.sdk.types.ToolAnnotations
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.util.Collections

data class McpRuntimeState(
    val starting: Boolean = false,
    val running: Boolean = false,
    val port: Int = 8711,
    val error: String? = null
)

/** 供设置页观察 MCP 是否真正启动；失败时给出可展示原因。 */
object McpServerStatus {
    private val _state = kotlinx.coroutines.flow.MutableStateFlow(McpRuntimeState())
    val state: kotlinx.coroutines.flow.StateFlow<McpRuntimeState> = _state

    fun starting(port: Int) {
        _state.value = McpRuntimeState(starting = true, port = port)
    }

    fun running(port: Int) {
        _state.value = McpRuntimeState(running = true, port = port)
    }

    fun failed(port: Int, reason: String) {
        _state.value = McpRuntimeState(port = port, error = reason)
    }

    fun stopped() {
        _state.value = McpRuntimeState()
    }
}

/**
 * 拾光 MCP Server：协议、Streamable HTTP 会话、SSE、JSON-RPC 生命周期
 * 全部交给官方 `io.modelcontextprotocol:kotlin-sdk-server`，这里只保留：
 * - Bearer Token 鉴权
 * - 拾光记忆工具注册
 * - 本机 / 局域网绑定
 * - 前台服务生命周期
 */
class McpServer internal constructor(
    port: Int,
    private val token: String,
    private val allowLan: Boolean,
    private val backend: McpToolBackend,
    private val serverVersion: String,
    // 路径与绑定地址统一由 McpConfig 决定：设置页显示的地址必须和服务端实际监听的一致。
    // 默认值从 port/allowLan 推导，保持既有调用点与测试不用改。
    private val config: McpConfig = McpConfig(httpPort = port, allowLan = allowLan).normalized()
) {
    /** 生产入口：工具执行经 AppFunctions 单点收敛（隐私过滤 / source=agent）。 */
    constructor(
        context: Context,
        port: Int,
        token: String,
        allowLan: Boolean,
        config: McpConfig = McpConfig(httpPort = port, allowLan = allowLan).normalized()
    ) : this(
        port = port,
        token = token,
        allowLan = allowLan,
        backend = AppFunctionsBackend(context),
        serverVersion = BuildConfig.VERSION_NAME,
        config = config
    )

    /** 测试传 port=0 时选一个临时端口，避免并发测试互相抢占。 */
    private val actualPort: Int = if (port == 0) {
        ServerSocket(0).use { it.localPort }
    } else {
        port
    }

    val boundPort: Int get() = actualPort

    private val toolGate = Semaphore(2)

    /** 资源为空的后端不声明 resources 能力，免得客户端 list 到空目录。 */
    private val hasResources: Boolean get() = backend.resources().isNotEmpty()

    private val sdkServer = Server(
        serverInfo = Implementation(name = McpConfig.DEFAULT_SERVER_NAME, version = serverVersion),
        options = ServerOptions(
            capabilities = ServerCapabilities(
                tools = ServerCapabilities.Tools(listChanged = false),
                // 目录静态，subscribe / listChanged 一律 false
                resources = if (hasResources) {
                    ServerCapabilities.Resources(subscribe = false, listChanged = false)
                } else {
                    null
                },
            )
        ),
        instructionsProvider = { McpConfig.DEFAULT_INSTRUCTIONS }
    )

    private var engine: EmbeddedServer<*, *>? = null

    init {
        registerTools()
        if (hasResources) registerResources()
    }

    @Synchronized
    fun start() {
        if (engine != null) return
        val endpoint = config.normalized()
        val host = endpoint.httpHost
        val mcpPath = endpoint.httpPath
        val started = embeddedServer(CIO, host = host, port = actualPort) {
            // SDK 的 mcpStreamableHttp 路由本身不处理认证；在 Routing 前拦截所有 MCP 路径请求。
            intercept(ApplicationCallPipeline.Plugins) {
                val path = call.request.path()
                if (path == mcpPath || path == "$mcpPath/") {
                    if (call.request.httpMethod != HttpMethod.Options) {
                        val header = call.request.headers[HttpHeaders.Authorization]
                        if (!authorized(header)) {
                            val reason = if (header.isNullOrBlank()) "missing" else "mismatch"
                            call.respondText(
                                text = "Unauthorized: Bearer token $reason",
                                status = HttpStatusCode.Unauthorized
                            )
                            finish()
                        }
                    }
                }
            }
            // SDK 0.14 对 JSON-RPC notification 返回 202 时会把 null 序列化成 4 字节 body。
            // MiAIPlus 严格要求 202 body 为空，这里在响应阶段把 body 换成空串。
            install(createApplicationPlugin("McpAcceptedBody") {
                onCallRespond { call ->
                    transformBody { body ->
                        if (call.response.status() == HttpStatusCode.Accepted) "" else body
                    }
                }
            })
            mcpStreamableHttp(path = mcpPath) { sdkServer }
        }.start(wait = false)
        engine = started
    }

    @Synchronized
    fun stop() {
        runCatching { engine?.stop(gracePeriodMillis = 1_000, timeoutMillis = 3_000) }
        engine = null
        runBlocking { runCatching { sdkServer.close() } }
    }

    private fun registerTools() {
        backend.tools().forEach { info ->
            sdkServer.addTool(
                name = info.name,
                description = info.description,
                inputSchema = schemaOf(info.inputSchema),
                toolAnnotations = annotationsOf(info.annotations)
            ) { request ->
                val args = runCatching {
                    JSONObject(request.arguments?.toString() ?: "{}")
                }.getOrDefault(JSONObject())
                val result = try {
                    toolGate.withPermit {
                        withTimeout(55_000) {
                            backend.call(info.name, args)
                        }
                    }
                } catch (_: TimeoutCancellationException) {
                    com.mt.pronto.agent.ToolResult.error("工具调用超时（60 秒）")
                } catch (e: Exception) {
                    com.mt.pronto.agent.ToolResult.error(
                        "工具执行失败：${e.localizedMessage ?: e.javaClass.simpleName}"
                    )
                }
                val text = if (result.output.length > 60_000) {
                    result.output.take(60_000) + "\n…（结果已截断）"
                } else {
                    result.output
                }
                CallToolResult(
                    content = listOf(TextContent(text = text)),
                    isError = !result.ok
                )
            }
        }
    }

    /**
     * 注册资源读取器。协议细节（resources/list、resources/read 的 JSON-RPC 封装）
     * 由官方 SDK 负责；这里只把 [McpToolBackend.resources] 的声明翻译成 SDK 的
     * addResource，并把读取异常收敛成协议层错误，避免整个会话崩掉。
     */
    private fun registerResources() {
        backend.resources().forEach { info ->
            sdkServer.addResource(
                uri = info.uri,
                name = info.name,
                description = info.description,
                mimeType = info.mimeType,
            ) { request ->
                val text = runCatching { info.read() }.getOrElse { error ->
                    throw IllegalStateException(
                        "读取资源 ${info.uri} 失败：${error.localizedMessage ?: error.javaClass.simpleName}",
                        error
                    )
                }
                ReadResourceResult(
                    contents = listOf(
                        TextResourceContents(
                            text = text,
                            uri = request.params.uri,
                            mimeType = info.mimeType,
                        )
                    )
                )
            }
        }
    }

    private fun schemaOf(schema: JSONObject): ToolSchema {
        val full = runCatching {
            Json.parseToJsonElement(schema.toString()).jsonObject
        }.getOrDefault(JsonObject(emptyMap()))
        val properties = full["properties"]?.jsonObject ?: JsonObject(emptyMap())
        val required = full["required"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        return ToolSchema(properties = properties, required = required)
    }

    private fun annotationsOf(annotations: JSONObject): ToolAnnotations = ToolAnnotations(
        title = annotations.optString("title").takeIf { it.isNotBlank() },
        readOnlyHint = annotations.optBoolean("readOnlyHint").takeIf { annotations.has("readOnlyHint") },
        destructiveHint = annotations.optBoolean("destructiveHint")
            .takeIf { annotations.has("destructiveHint") },
        idempotentHint = annotations.optBoolean("idempotentHint")
            .takeIf { annotations.has("idempotentHint") },
        openWorldHint = annotations.optBoolean("openWorldHint").takeIf { annotations.has("openWorldHint") }
    )

    private fun authorized(header: String?): Boolean {
        if (header == null || !header.startsWith("Bearer ", ignoreCase = true)) return false
        val provided = header.substring(7).trim()
        if (provided.length != token.length) return false
        var result = 0
        provided.indices.forEach { i -> result = result or (provided[i].code xor token[i].code) }
        return result == 0
    }

    companion object {
        const val PREFERRED_PROTOCOL = "2025-11-25"

        /** 设置页展示局域网地址；只返回 site-local IPv4。 */
        fun lanIpv4(): String? = runCatching {
            Collections.list(NetworkInterface.getNetworkInterfaces())
                .asSequence()
                .flatMap { Collections.list(it.inetAddresses).asSequence() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull()
    }
}
