package com.mt.pronto.aiframework.llm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 解析响应文本：
 * - Chat/GLM：choices[0].message.content；
 * - Responses：聚合 output[].content[].text 与顶层 output_text；
 * 空文本 -> EMPTY，解析异常 -> HTTP 失败并附带原因。
 */
object ResponseParser {
    fun parse(raw: String, style: ApiStyle, json: Json): LlmResult = try {
        val root = json.parseToJsonElement(raw).jsonObject
        when (style) {
            ApiStyle.OPENAI_CHAT, ApiStyle.GLM_CHAT -> parseChat(root)
            ApiStyle.OPENAI_RESPONSES -> parseResponses(root)
        }
    } catch (t: Throwable) {
        LlmResult.Failure(
            LlmResult.ErrorKind.HTTP,
            "解析响应失败: ${t.message ?: t::class.simpleName}",
        )
    }

    private fun parseChat(root: JsonObject): LlmResult {
        val choices = root["choices"]?.jsonArray
        val text = choices?.firstOrNull()?.jsonObject
            ?.get("message")?.jsonObject
            ?.get("content")?.asText().orEmpty()
        if (text.isBlank()) return LlmResult.Failure(LlmResult.ErrorKind.EMPTY, "响应内容为空")
        return LlmResult.Success(text, parseChatUsage(root["usage"] as? JsonObject))
    }

    private fun parseResponses(root: JsonObject): LlmResult {
        val parts = mutableListOf<String>()
        root["output"]?.jsonArray?.forEach { item ->
            item.jsonObject["content"]?.jsonArray?.forEach { block ->
                val b = block.jsonObject
                val type = b["type"]?.jsonPrimitive?.content
                if (type == null || type == "output_text" || type == "text") {
                    b["text"]?.asText()?.let { parts += it }
                }
            }
        }
        root["output_text"]?.asText()?.let { parts += it }
        val text = parts.filter { it.isNotBlank() }.joinToString("").trim()
        if (text.isBlank()) return LlmResult.Failure(LlmResult.ErrorKind.EMPTY, "响应内容为空")
        return LlmResult.Success(text, parseResponsesUsage(root["usage"] as? JsonObject))
    }

    private fun parseChatUsage(u: JsonObject?): Usage? = u?.let {
        Usage(
            promptTokens = it.int("prompt_tokens"),
            completionTokens = it.int("completion_tokens"),
            totalTokens = it.int("total_tokens"),
        )
    }

    private fun parseResponsesUsage(u: JsonObject?): Usage? = u?.let {
        Usage(
            promptTokens = it.int("input_tokens"),
            completionTokens = it.int("output_tokens"),
            totalTokens = it.int("total_tokens"),
        )
    }

    private fun JsonObject.int(key: String): Int = this[key]?.jsonPrimitive?.content?.toIntOrNull() ?: 0

    private fun JsonElement.asText(): String? = runCatching { jsonPrimitive.content }.getOrNull()
}
