package com.mt.pronto.aiframework.llm

import kotlinx.serialization.Serializable

/** 一条聊天消息；images 非空时按多模态内容块发送（仅 Chat/GLM 风格）。 */
@Serializable
data class ChatMessage(
    val role: String,
    val content: String,
    val images: List<String> = emptyList(),
)

/** 统一的补全请求参数。 */
data class CompletionRequest(
    val messages: List<ChatMessage>,
    val systemPrompt: String = "",
    val temperature: Double = 0.7,
    val maxTokens: Int = 2000,
    val style: ApiStyle = ApiStyle.OPENAI_CHAT,
)

/** token 用量。 */
data class Usage(
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val totalTokens: Int = 0,
)

/** 补全结果：成功返回文本与可选用量，失败携带错误分类、原因与 HTTP 码。 */
sealed interface LlmResult {
    data class Success(val text: String, val usage: Usage? = null) : LlmResult
    data class Failure(
        val kind: ErrorKind,
        val reason: String,
        val httpCode: Int = 0,
    ) : LlmResult

    enum class ErrorKind {
        NOT_CONFIGURED, NETWORK, HTTP, EMPTY, STYLE_UNSUPPORTED, CANCELLED,
    }
}

/** 供兼容层遗留调用方捕获的异常。 */
class LlmException(val failure: LlmResult.Failure) : RuntimeException(failure.reason)
