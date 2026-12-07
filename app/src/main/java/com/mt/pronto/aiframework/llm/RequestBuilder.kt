package com.mt.pronto.aiframework.llm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 按 API 风格组装请求体：
 * - OPENAI_CHAT / GLM_CHAT：chat/completions；
 * - OPENAI_RESPONSES：responses（instructions + input_text）。
 */
object RequestBuilder {
    /** 相对路径；Retrofit 与 baseUrl 拼接。 */
    fun path(style: ApiStyle): String = when (style) {
        ApiStyle.OPENAI_CHAT, ApiStyle.GLM_CHAT -> "chat/completions"
        ApiStyle.OPENAI_RESPONSES -> "responses"
    }

    fun build(req: CompletionRequest, model: String, json: Json): JsonObject = when (req.style) {
        ApiStyle.OPENAI_CHAT -> buildChat(req, model, mergeSystem = false)
        ApiStyle.GLM_CHAT -> buildChat(req, model, mergeSystem = true)
        ApiStyle.OPENAI_RESPONSES -> buildResponses(req, model)
    }

    private fun buildChat(req: CompletionRequest, model: String, mergeSystem: Boolean): JsonObject =
        buildJsonObject {
            put("model", model)
            put(
                "messages",
                buildJsonArray {
                    // OPENAI_CHAT：system 作为独立角色置顶。
                    if (!mergeSystem && req.systemPrompt.isNotBlank()) {
                        add(buildJsonObject {
                            put("role", "system")
                            put("content", req.systemPrompt)
                        })
                    }
                    var systemMerged = false
                    req.messages.forEach { msg ->
                        val extraSystem: String
                        if (mergeSystem && !systemMerged && msg.role == "user") {
                            extraSystem = req.systemPrompt
                            systemMerged = true
                        } else {
                            extraSystem = ""
                        }
                        add(buildChatMessage(msg, extraSystem))
                    }
                    // GLM 若没有 user 消息可承载，则以独立 system 角色兜底。
                    if (mergeSystem && !systemMerged && req.systemPrompt.isNotBlank()) {
                        add(buildJsonObject {
                            put("role", "system")
                            put("content", req.systemPrompt)
                        })
                    }
                },
            )
            put("temperature", req.temperature)
            put("max_tokens", req.maxTokens)
            if (mergeSystem) put("stream", false)
        }

    private fun buildChatMessage(msg: ChatMessage, extraSystem: String): JsonObject = buildJsonObject {
        put("role", msg.role)
        val text = listOf(extraSystem, msg.content).filter { it.isNotBlank() }.joinToString("\n\n")
        if (msg.images.isEmpty()) {
            put("content", text)
        } else {
            put("content", buildJsonArray {
                add(buildJsonObject {
                    put("type", "text")
                    put("text", text)
                })
                msg.images.forEach { url ->
                    add(buildJsonObject {
                        put("type", "image_url")
                        put("image_url", buildJsonObject { put("url", url) })
                    })
                }
            })
        }
    }

    private fun buildResponses(req: CompletionRequest, model: String): JsonObject = buildJsonObject {
        put("model", model)
        if (req.systemPrompt.isNotBlank()) put("instructions", req.systemPrompt)
        put("input", buildJsonArray {
            req.messages.forEach { msg ->
                add(buildJsonObject {
                    put("role", msg.role)
                    put("content", buildJsonArray {
                        add(buildJsonObject {
                            put("type", "input_text")
                            put("text", msg.content)
                        })
                    })
                })
            }
        })
        put("max_output_tokens", req.maxTokens)
    }
}
