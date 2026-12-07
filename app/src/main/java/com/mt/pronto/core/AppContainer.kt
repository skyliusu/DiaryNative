package com.mt.pronto.core

import android.content.Context
import com.mt.pronto.AgentPrefs
import com.mt.pronto.BuildConfig
import com.mt.pronto.aiframework.llm.ApiStyle
import com.mt.pronto.aiframework.llm.LlmClient
import com.mt.pronto.aiframework.llm.LlmClientFactory
import com.mt.pronto.aiframework.mcp.McpConfig
import com.mt.pronto.aiframework.mcp.McpResourceCatalog
import com.mt.pronto.aiframework.mcp.McpToolRegistry
import com.mt.pronto.aiframework.tools.AppFunctions
import com.mt.pronto.data.bridge.RustCommandClient
import com.mt.pronto.data.db.AppDatabase
import com.mt.pronto.data.flags.Flags
import com.mt.pronto.data.repository.MemoryRepository
import com.mt.pronto.data.settings.ProtoSettingsRepository
import com.mt.pronto.data.settings.SettingsRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 单模块手动 DI 容器（不引入 Hilt）。
 * 由 DiaryApplication 持有唯一实例；Repository / Worker / MCP / UI 从这里取依赖。
 */
class AppContainer(private val appContext: Context) {
    val settings: SettingsRepository by lazy { ProtoSettingsRepository(appContext) }

    val database: AppDatabase by lazy { AppDatabase.get(appContext) }

    val memoryRepository: MemoryRepository by lazy { MemoryRepository(database.memoryDao()) }

    val appFunctions: AppFunctions by lazy { AppFunctions(memoryRepository) }

    val mcpToolRegistry: McpToolRegistry by lazy { McpToolRegistry(appFunctions) }

    /** P2-7：消费 app-rs 投递的写命令（Room 仍是唯一写者）。 */
    val rustCommandClient: RustCommandClient by lazy {
        RustCommandClient(appContext.applicationContext, this)
    }

    /**
     * MCP 当前生效配置。设置页写的是 SharedPreferences（端口 / Token / 局域网开关），
     * 这里把它翻译成 [McpConfig]；每次读取都重新算，改了设置立刻生效，
     * 不需要重启进程或重建容器。
     */
    fun currentMcpConfig(): McpConfig = McpConfig(
        serverVersion = BuildConfig.VERSION_NAME,
        httpPort = AgentPrefs.mcpPort(appContext),
        allowLan = AgentPrefs.mcpAllowLan(appContext),
    ).normalized()

    val mcpResourceCatalog: McpResourceCatalog by lazy {
        McpResourceCatalog(appFunctions) { currentMcpConfig() }
    }

    // ── LLM 客户端：配置（url/key/model/style）变化时才重建 ──
    @Volatile
    private var cachedLlm: Pair<String, LlmClient>? = null
    private val llmMutex = Mutex()

    private data class AiRuntime(val url: String, val key: String, val model: String, val style: String)

    /**
     * 读取当前 AI 配置。UI 的设置页仍写入 SharedPreferences（agentdai_settings），
     * AiAgent 兼容层也读同一处；因此这里以 SP 为运行时真源，Protobuf/Flags 作回退，
     * 保证 Worker / MCP 与 UI 对话使用同一份配置（迁移只在首次发生，不能作为唯一来源）。
     */
    private suspend fun effectiveAi(): AiRuntime {
        val sp = appContext.getSharedPreferences("agentdai_settings", Context.MODE_PRIVATE)
        val proto = settings.get().ai
        return AiRuntime(
            url = sp.getString("ai_api_url", "").orEmpty().ifBlank { proto?.apiUrl.orEmpty() },
            key = sp.getString("ai_api_key", "").orEmpty().ifBlank { Flags.apiKey },
            model = sp.getString("ai_model", "").orEmpty().ifBlank { proto?.model.orEmpty() },
            style = sp.getString("api_style", null)?.takeIf { it.isNotBlank() }
                ?: proto?.apiStyle?.takeIf { it.isNotBlank() }
                ?: ApiStyle.OPENAI_CHAT.name,
        )
    }

    /** 读取当前设置并按需创建 LLM 客户端；失败配置返回 null（调用方据此提示"未配置"）。 */
    suspend fun llmClient(): LlmClient? {
        val a = effectiveAi()
        val signature = listOf(a.url, a.key, a.model, a.style).joinToString("|")
        cachedLlm?.let { if (it.first == signature) return it.second }
        if (a.url.isBlank() || a.key.isBlank() || a.model.isBlank()) return null
        return llmMutex.withLock {
            cachedLlm?.let { if (it.first == signature) return@withLock it.second }
            // 请求风格通过 CompletionRequest.style 传递，工厂只负责传输
            val client = LlmClientFactory.create(a.url, a.key, a.model)
            cachedLlm = signature to client
            client
        }
    }

    /** 应用级默认请求风格（调用方可在 CompletionRequest 里覆盖）。 */
    suspend fun defaultApiStyle(): ApiStyle =
        runCatching { ApiStyle.valueOf(effectiveAi().style) }
            .getOrDefault(ApiStyle.OPENAI_CHAT)
}
