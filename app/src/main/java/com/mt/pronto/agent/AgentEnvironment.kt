package com.mt.pronto.agent

import android.content.Context
import com.mt.pronto.AgentStore
import com.mt.pronto.AiAgent
import com.mt.pronto.data.db.AppDatabase
import com.mt.pronto.snap.SnapMemoryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 模型调用抽象：便于把真实网络替换为脚本化输出，从而测试整条 Agent 循环。 */
fun interface AgentLlm {
    suspend fun complete(systemPrompt: String, userPrompt: String): AiAgent.AiResult
}

/**
 * Agent 运行所需的全部外部能力：工具清单、上下文摘要、工具执行。
 * 运行时只依赖该接口，Android 细节集中在 [AndroidAgentEnvironment]，
 * 使核心循环可以在 JVM 上被完整测试。
 */
interface AgentEnvironment {
    val registry: ToolRegistry

    /** 注入给模型的环境上下文：时间、记忆/识记规模、近期对话等。 */
    fun digest(history: List<Pair<String, String>>, sharedImages: List<String>): String

    /** 执行一次工具调用；异常应由实现转成 [ToolResult.error]，不向上抛。 */
    suspend fun execute(call: AgentAction.ToolCall, sharedImages: List<String>): ToolResult
}

/** 生产实现：工具走 [BuiltInTools]，数据来自本地存储。 */
class AndroidAgentEnvironment(context: Context) : AgentEnvironment {

    private val appContext = context.applicationContext

    override val registry: ToolRegistry by lazy {
        ToolRegistry(BuiltInTools.all(appContext))
    }

    override fun digest(history: List<Pair<String, String>>, sharedImages: List<String>): String =
        buildString {
            append("当前时间：").append(
                SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())
            )
            // 与新记忆列表同源（Room），避免提示词里出现过期的记忆数量
            val memories = runBlocking(Dispatchers.IO) {
                AppDatabase.get(appContext).memoryDao().allActive()
                    .filterNot { it.privacy }
            }
            append("\n记忆总数：").append(memories.size)
            if (memories.isNotEmpty()) {
                append("；最近：").append(
                    memories.take(3).joinToString("、") { "#${it.id} ${it.title.take(16)}" }
                )
            }
            append("\n识记总数：").append(SnapMemoryStore.get(appContext).count())
            if (sharedImages.isNotEmpty()) {
                append("\n用户本次附上了 ").append(sharedImages.size)
                    .append(" 张图片，可用 image_analyze 分析。")
            }
            val historyText = AgentProtocol.historyDigest(history)
            if (historyText.isNotBlank()) append("\n近期对话：\n").append(historyText)
        }

    override suspend fun execute(
        call: AgentAction.ToolCall,
        sharedImages: List<String>
    ): ToolResult = try {
        val ctx = AgentContext(
            appContext = appContext,
            store = AgentStore.get(appContext),
            snaps = SnapMemoryStore.get(appContext),
            sharedImages = sharedImages
        )
        registry.get(call.tool)?.run(call.args, ctx)
            ?: ToolResult.error("未知工具「${call.tool}」")
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        ToolResult.error("${e.javaClass.simpleName}：${e.localizedMessage ?: "未知错误"}")
    }
}

/** 生产实现：真实 LLM 请求（低温度、限制输出长度，便于稳定输出协议 JSON）。 */
class AndroidAgentLlm(context: Context) : AgentLlm {

    private val appContext = context.applicationContext

    override suspend fun complete(systemPrompt: String, userPrompt: String): AiAgent.AiResult =
        AiAgent.complete(
            context = appContext,
            messages = listOf(AiAgent.ChatMessage("user", userPrompt)),
            systemPrompt = systemPrompt,
            temperature = 0.3,
            maxTokens = 1600
        )
}
