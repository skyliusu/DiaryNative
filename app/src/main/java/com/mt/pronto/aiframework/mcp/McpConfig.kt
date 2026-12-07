package com.mt.pronto.aiframework.mcp

/**
 * MCP 服务的运行参数。
 *
 * 融合自独立工程 mcp-server 的 ServerConfig，只保留 Android 侧真正有意义的部分：
 *
 * 保留 —— **分层覆盖**（默认值 < 设置项 < 调试参数）与**取值校验**。这套约定让
 * 「设置页存的端口」和「临时指定一个端口排查」能共存，且非法值在构造期就报错，
 * 不会等到 EmbeddedServer 绑定时才抛 "address already in use" 之类的二级错误。
 *
 * 裁掉 —— stdio 传输（App 内只跑 Streamable HTTP，进程由前台服务托管，标准输入
 * 不是可用的消息通道）与 properties 文件（Android 侧的落盘载体是 Protobuf / MMKV，
 * 多一层文件解析只会多一条配置漂移的路径）。
 */
data class McpConfig(
    val serverName: String = DEFAULT_SERVER_NAME,
    val serverVersion: String = DEFAULT_SERVER_VERSION,
    val instructions: String = DEFAULT_INSTRUCTIONS,
    val httpPort: Int = DEFAULT_PORT,
    val httpPath: String = DEFAULT_PATH,
    val allowLan: Boolean = false,
    val logLevel: LogLevel = LogLevel.WARN,
) {

    /** 默认只监听回环；对外暴露局域网是显式动作，必须由用户打开开关。 */
    val httpHost: String get() = if (allowLan) LAN_HOST else LOOPBACK_HOST

    /** 本机接入地址：设置页展示、自检、剪贴板复制共用，避免各处手拼端口与路径。 */
    val loopbackEndpoint: String get() = "http://$LOOPBACK_HOST:$httpPort$httpPath"

    /** 局域网接入地址；没开 allowLan 时为空，调用方据此决定展示与否。 */
    val lanEndpoint: String?
        get() = if (allowLan) "http://<本机局域网 IP>:$httpPort$httpPath" else null

    /** 规范化后再交给协议层：端口夹到合法区间，路径补前导斜杠、去尾斜杠。 */
    fun normalized(): McpConfig = copy(
        serverName = serverName.trim().ifBlank { DEFAULT_SERVER_NAME },
        serverVersion = serverVersion.trim().ifBlank { DEFAULT_SERVER_VERSION },
        httpPort = httpPort.coerceIn(MIN_PORT, MAX_PORT),
        httpPath = httpPath.trim().let { path ->
            val withSlash = if (path.startsWith("/")) path else "/$path"
            if (withSlash.length > 1) withSlash.trimEnd('/') else withSlash
        },
    )

    enum class LogLevel { OFF, ERROR, WARN, INFO, DEBUG }

    companion object {
        const val DEFAULT_SERVER_NAME = "拾光"
        const val DEFAULT_SERVER_VERSION = "1.0.0"
        const val DEFAULT_PORT = 8711
        const val DEFAULT_PATH = "/mcp"
        const val LOOPBACK_HOST = "127.0.0.1"
        const val LAN_HOST = "0.0.0.0"
        const val MIN_PORT = 1024
        const val MAX_PORT = 65535

        const val DEFAULT_INSTRUCTIONS =
            "拾光的本地记忆库。可搜索、读取和保存记忆；隐私记忆不会通过 MCP 暴露。" +
                "用户说“记一下”时调用 memory_save，说“最近记了什么”时调用 memory_list。" +
                "需要概览时先读 memory://index 资源，不要逐条 memory_get。"

        /** 调试用键名；同时接受 `--port=9000` 与 `--port 9000` 两种写法。 */
        private val SUPPORTED_KEYS = setOf(
            "name", "version", "instructions", "port", "path", "allow-lan", "log-level"
        )

        /**
         * 解析调试参数。来源可以是 adb 传进 Service 的 extras 文本，
         * 也可以是测试里直接给的数组——两者的取值语义保持一致。
         */
        fun parseArgs(args: Array<String>): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            var i = 0
            while (i < args.size) {
                val arg = args[i]
                if (!arg.startsWith("--")) {
                    i++
                    continue
                }
                val body = arg.removePrefix("--")
                val eq = body.indexOf('=')
                when {
                    eq >= 0 -> out[body.substring(0, eq)] = body.substring(eq + 1)
                    // 下一个 token 不是新选项时才当作值，否则按布尔开关处理
                    i + 1 < args.size && !args[i + 1].startsWith("--") -> out[body] = args[++i]
                    else -> out[body] = "true"
                }
                i++
            }
            return out
        }

        /** 在 [base] 之上叠加调试参数：未出现的键保持原值，不会把设置页的配置清空。 */
        fun fromArgs(args: Array<String>, base: McpConfig = McpConfig()): McpConfig =
            applyOverrides(base, parseArgs(args).filterKeys { it in SUPPORTED_KEYS })

        /** 应用层入口：设置项 + 可选调试覆盖。 */
        fun of(
            base: McpConfig,
            overrides: Map<String, String> = emptyMap(),
        ): McpConfig = applyOverrides(base, overrides.filterKeys { it in SUPPORTED_KEYS })

        private fun applyOverrides(base: McpConfig, overrides: Map<String, String>): McpConfig {
            var result = base
            overrides["name"]?.let { result = result.copy(serverName = it) }
            overrides["version"]?.let { result = result.copy(serverVersion = it) }
            overrides["instructions"]?.let { result = result.copy(instructions = it) }
            overrides["port"]?.let { raw ->
                val port = raw.toIntOrNull()
                    ?: throw IllegalArgumentException("端口必须是整数: $raw")
                require(port in MIN_PORT..MAX_PORT) { "端口超出范围 $MIN_PORT..$MAX_PORT: $port" }
                result = result.copy(httpPort = port)
            }
            overrides["path"]?.let { result = result.copy(httpPath = it) }
            overrides["allow-lan"]?.let { result = result.copy(allowLan = it.toBoolean()) }
            overrides["log-level"]?.let { raw ->
                result = result.copy(logLevel = logLevelOf(raw))
            }
            return result
        }

        fun logLevelOf(raw: String): LogLevel = when (raw.trim().lowercase()) {
            "off" -> LogLevel.OFF
            "error" -> LogLevel.ERROR
            "warn" -> LogLevel.WARN
            "info" -> LogLevel.INFO
            "debug", "verbose" -> LogLevel.DEBUG
            else -> LogLevel.WARN
        }
    }
}
