package com.mt.pronto.aiframework.llm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** LLM 三风格协议契约测试（纯 JVM，不依赖 Android）。 */
class LlmContractTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun req(style: ApiStyle) = CompletionRequest(
        messages = listOf(ChatMessage("user", "你好")),
        systemPrompt = "你是助手",
        temperature = 0.2,
        maxTokens = 100,
        style = style,
    )

    // ---------- RequestBuilder ----------

    @Test
    fun `相对路径按风格区分 chat 与 responses`() {
        assertEquals("chat/completions", RequestBuilder.path(ApiStyle.OPENAI_CHAT))
        assertEquals("chat/completions", RequestBuilder.path(ApiStyle.GLM_CHAT))
        assertEquals("responses", RequestBuilder.path(ApiStyle.OPENAI_RESPONSES))
    }

    @Test
    fun `OPENAI_CHAT 把 system 作为独立角色置顶`() {
        val body = RequestBuilder.build(req(ApiStyle.OPENAI_CHAT), "gpt-4o", json)
        val messages = body["messages"]!!.jsonArray
        assertEquals("system", messages[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals("你是助手", messages[0].jsonObject["content"]!!.jsonPrimitive.content)
        assertEquals("user", messages[1].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals("你好", messages[1].jsonObject["content"]!!.jsonPrimitive.content)
        assertEquals("gpt-4o", body["model"]!!.jsonPrimitive.content)
        assertEquals(false, body["stream"] != null) // OPENAI_CHAT 不带 stream 字段
    }

    @Test
    fun `GLM_CHAT 把 system 合并进首条 user 且带 stream false`() {
        val body = RequestBuilder.build(req(ApiStyle.GLM_CHAT), "glm-4", json)
        val messages = body["messages"]!!.jsonArray
        assertEquals(1, messages.size) // 没有独立 system 消息
        assertEquals("user", messages[0].jsonObject["role"]!!.jsonPrimitive.content)
        val merged = messages[0].jsonObject["content"]!!.jsonPrimitive.content
        assertTrue(merged.contains("你是助手"))
        assertTrue(merged.contains("你好"))
        assertEquals(false, body["stream"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `RESPONSES 使用 instructions 与 input_text`() {
        val body = RequestBuilder.build(req(ApiStyle.OPENAI_RESPONSES), "gpt-4o", json)
        assertEquals("你是助手", body["instructions"]!!.jsonPrimitive.content)
        val input = body["input"]!!.jsonArray
        val block = input[0].jsonObject["content"]!!.jsonArray[0].jsonObject
        assertEquals("input_text", block["type"]!!.jsonPrimitive.content)
        assertEquals("你好", block["text"]!!.jsonPrimitive.content)
        assertEquals("100", body["max_output_tokens"]!!.jsonPrimitive.content)
        assertEquals(null, body["messages"])
    }

    @Test
    fun `多模态图片按 image_url 内容块发送`() {
        val r = CompletionRequest(
            messages = listOf(ChatMessage("user", "描述图片", images = listOf("data:image/png;base64,AAAA"))),
            style = ApiStyle.OPENAI_CHAT,
        )
        val content = RequestBuilder.build(r, "m", json)["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray
        assertEquals("text", content[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("image_url", content[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(
            "data:image/png;base64,AAAA",
            content[1].jsonObject["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content,
        )
    }

    // ---------- ResponseParser ----------

    @Test
    fun `解析 chat 响应文本与 usage`() {
        val raw = """{"choices":[{"message":{"role":"assistant","content":"你好呀"}}],"usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15}}"""
        val result = ResponseParser.parse(raw, ApiStyle.OPENAI_CHAT, json) as LlmResult.Success
        assertEquals("你好呀", result.text)
        assertEquals(15, result.usage!!.totalTokens)
    }

    @Test
    fun `解析 GLM 响应与 chat 同构`() {
        val raw = """{"choices":[{"message":{"content":"GLM 回复"}}]}"""
        val result = ResponseParser.parse(raw, ApiStyle.GLM_CHAT, json) as LlmResult.Success
        assertEquals("GLM 回复", result.text)
    }

    @Test
    fun `解析 responses 响应并聚合多段文本`() {
        val raw = """{"output":[{"content":[{"type":"output_text","text":"第一段"},{"type":"text","text":"第二段"}]}],"usage":{"input_tokens":8,"output_tokens":4,"total_tokens":12}}"""
        val result = ResponseParser.parse(raw, ApiStyle.OPENAI_RESPONSES, json) as LlmResult.Success
        assertEquals("第一段第二段", result.text)
        assertEquals(12, result.usage!!.totalTokens)
    }

    @Test
    fun `responses 顶层 output_text 作为兜底`() {
        val raw = """{"output_text":"兜底文本"}"""
        val result = ResponseParser.parse(raw, ApiStyle.OPENAI_RESPONSES, json) as LlmResult.Success
        assertEquals("兜底文本", result.text)
    }

    @Test
    fun `空内容返回 EMPTY`() {
        val raw = """{"choices":[{"message":{"content":"  "}}]}"""
        val result = ResponseParser.parse(raw, ApiStyle.OPENAI_CHAT, json) as LlmResult.Failure
        assertEquals(LlmResult.ErrorKind.EMPTY, result.kind)
    }

    @Test
    fun `非法 JSON 返回 HTTP 失败并带原因`() {
        val result = ResponseParser.parse("这不是 JSON", ApiStyle.OPENAI_CHAT, json) as LlmResult.Failure
        assertEquals(LlmResult.ErrorKind.HTTP, result.kind)
        assertTrue(result.reason.contains("解析响应失败"))
    }
}
