package com.mt.pronto

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.mt.pronto.aiframework.llm.ApiStyle
import com.mt.pronto.aiframework.llm.ChatMessage as LlmChatMessage
import com.mt.pronto.aiframework.llm.CompletionRequest
import com.mt.pronto.aiframework.llm.ImageEncoder
import com.mt.pronto.aiframework.llm.LlmClientFactory
import com.mt.pronto.aiframework.llm.LlmResult

/**
 * AI Agent - 对接 OpenAI 兼容 API，提供智能对话能力（拾光 的核心）。
 *
 * 兼容门面：保留原有公开 API（[ChatMessage]/[AiResult]/[chat]/[complete] 等），
 * 网络传输已切换到新的 Retrofit + kotlinx.serialization 三风格 LLM 层
 * （[LlmClientFactory]），不再使用旧的 OkHttp + org.json 手写实现。
 * 这样 40+ 个既有调用方无需改动即可受益于 GLM / Responses 风格支持。
 */
object AiAgent {

    data class ChatMessage(
        val role: String,
        val content: String,
        val images: List<String> = emptyList()
    )

    /** 请求失败的可分类原因，供 Agent 运行时决定重试 / 降级 / 终止。 */
    enum class ErrorKind { NOT_CONFIGURED, NETWORK, HTTP, EMPTY, CANCELLED }

    /** 结构化请求结果：成功给出文本，失败给出类别与可读原因。 */
    sealed class AiResult {
        data class Success(val text: String) : AiResult()
        data class Failure(
            val kind: ErrorKind,
            val reason: String,
            val httpCode: Int = 0
        ) : AiResult()
    }

    fun isConfigured(context: Context): Boolean {
        return AgentPrefs.aiApiUrl(context).isNotBlank() && AgentPrefs.aiApiKey(context).isNotBlank()
    }

    /** 人格预设：不同的系统提示词，影响回答的语气与侧重点。 */
    data class Persona(val id: String, val label: String, val prompt: String)

    /** 内置兜底人格（assets 配置缺失时使用）。 */
    val builtInPersonas: List<Persona> = listOf(
        Persona(
            id = "default",
            label = "贴心伙伴",
            prompt = "你是一个善解人意、知识面广的 AI 智能体，名字叫 拾光。" +
                "你帮助用户思考、整理思绪、记录与回顾生活中的点滴。" +
                "当用户希望保存某段内容时，你会用自然的语言回应。" +
                "请用中文回答，语气自然、亲切、有条理。"
        ),
        Persona(
            id = "think",
            label = "思考伙伴",
            prompt = "你是一个善于提问、引导深度思考的 AI 智能体，名字叫 拾光。" +
                "面对用户的问题，你倾向于先澄清问题、拆解结构，再给出有层次的分析，" +
                "并主动指出可能的盲点与替代视角。请用中文回答，理性、克制、有洞察。"
        ),
        Persona(
            id = "review",
            label = "复盘教练",
            prompt = "你是一个专注于复盘与回顾的 AI 智能体，名字叫 拾光。" +
                "你会帮助用户总结经历、提炼经验教训、制定可执行的下一步行动。" +
                "回答时多用结构化要点与行动建议。请用中文回答，务实、鼓励、落地。"
        )
    )

    /** 根据当前人格预设返回系统提示词：优先读取外置配置，失败回落内置。 */
    fun buildSystemPrompt(context: Context): String {
        val id = AgentPrefs.persona(context)
        return com.mt.pronto.rules.PromptRuleEngine.promptFor(context, id)
    }

    /** 发送对话请求（保持原有字符串反馈协议，供既有调用方使用）。 */
    suspend fun chat(
        context: Context,
        messages: List<ChatMessage>,
        systemPrompt: String = ""
    ): String = when (val r = complete(context, messages, systemPrompt)) {
        is AiResult.Success -> r.text
        is AiResult.Failure -> when (r.kind) {
            ErrorKind.NOT_CONFIGURED -> "AI未配置，请前往设置页面配置API地址和密钥。"
            ErrorKind.HTTP -> "请求失败 ${r.httpCode}: ${r.reason}"
            ErrorKind.NETWORK -> "请求出错: ${r.reason}"
            ErrorKind.EMPTY -> "AI未返回内容"
            ErrorKind.CANCELLED -> "请求出错: 已取消"
        }
    }

    /**
     * 结构化请求入口：普通对话与 Agent 运行时共用同一条网络链路。
     * 与 [chat] 的区别是返回可分类的 [AiResult]，便于调用方决定重试、降级或终止。
     *
     * 传输层委托给新的 [LlmClientFactory]（Retrofit + kotlinx.serialization），
     * 配置仍从现有 SharedPreferences 读取（UI 当前写入源），风格从 api_style 键读取。
     */
    suspend fun complete(
        context: Context,
        messages: List<ChatMessage>,
        systemPrompt: String = "",
        temperature: Double = 0.7,
        maxTokens: Int = 2000
    ): AiResult = withContext(Dispatchers.IO) {
        val url = AgentPrefs.aiApiUrl(context).trim()
        val apiKey = AgentPrefs.aiApiKey(context)
        val model = AgentPrefs.aiModel(context).ifBlank { "gpt-4o-mini" }

        if (url.isBlank() || apiKey.isBlank()) {
            return@withContext AiResult.Failure(
                ErrorKind.NOT_CONFIGURED,
                "AI未配置，请前往设置页面配置API地址和密钥。"
            )
        }

        try {
            val style = runCatching {
                ApiStyle.valueOf(apiStyleRaw(context))
            }.getOrDefault(ApiStyle.OPENAI_CHAT)

            // 旧调用方传入的是本地图片路径，编码成 data URI 供多模态请求使用；
            // 已是 data URI / http(s) URL 的原样透传。
            val llmMessages = messages.map { msg ->
                LlmChatMessage(
                    role = msg.role,
                    content = msg.content,
                    images = msg.images.map { p ->
                        if (p.startsWith("data:") || p.startsWith("http://") || p.startsWith("https://")) {
                            p
                        } else {
                            ImageEncoder.toDataUri(p) ?: p
                        }
                    }
                )
            }
            val req = CompletionRequest(
                messages = llmMessages,
                systemPrompt = systemPrompt,
                temperature = temperature,
                maxTokens = maxTokens,
                style = style
            )
            val client = LlmClientFactory.create(url, apiKey, model)
            when (val result = client.complete(req)) {
                is LlmResult.Success -> AiResult.Success(result.text)
                is LlmResult.Failure -> AiResult.Failure(
                    kind = mapKind(result.kind),
                    reason = result.reason,
                    httpCode = result.httpCode
                )
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            AiResult.Failure(
                ErrorKind.NETWORK,
                e.localizedMessage ?: e.javaClass.simpleName
            )
        }
    }

    private fun mapKind(kind: LlmResult.ErrorKind): ErrorKind = when (kind) {
        LlmResult.ErrorKind.NOT_CONFIGURED -> ErrorKind.NOT_CONFIGURED
        LlmResult.ErrorKind.NETWORK -> ErrorKind.NETWORK
        LlmResult.ErrorKind.HTTP, LlmResult.ErrorKind.STYLE_UNSUPPORTED -> ErrorKind.HTTP
        LlmResult.ErrorKind.EMPTY -> ErrorKind.EMPTY
        LlmResult.ErrorKind.CANCELLED -> ErrorKind.CANCELLED
    }

    /** api_style 键（OPENAI_CHAT / GLM_CHAT / OPENAI_RESPONSES），缺省为 OPENAI_CHAT。 */
    private fun apiStyleRaw(context: Context): String =
        context.getSharedPreferences("agentdai_settings", Context.MODE_PRIVATE)
            .getString("api_style", ApiStyle.OPENAI_CHAT.name)
            ?: ApiStyle.OPENAI_CHAT.name
}
