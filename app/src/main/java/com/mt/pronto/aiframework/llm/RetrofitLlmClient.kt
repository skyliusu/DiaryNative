package com.mt.pronto.aiframework.llm

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import retrofit2.HttpException
import java.io.IOException

/**
 * Retrofit 实现的 LLM 客户端：在 IO 线程编排请求构造、调用与解析。
 */
class RetrofitLlmClient(
    private val service: LlmService,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = false
    },
    private val model: String = "gpt-4o-mini",
) : LlmClient {

    override suspend fun complete(req: CompletionRequest): LlmResult {
        if (model.isBlank()) {
            return LlmResult.Failure(LlmResult.ErrorKind.NOT_CONFIGURED, "模型未配置")
        }
        return withContext(Dispatchers.IO) {
            try {
                val body = RequestBuilder.build(req, model, json)
                val raw = service.post(RequestBuilder.path(req.style), body).string()
                ResponseParser.parse(raw, req.style, json)
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpException) {
                val code = e.code()
                val detail = runCatching { e.response()?.errorBody()?.string() }
                    .getOrNull()?.take(500).orEmpty()
                LlmResult.Failure(
                    LlmResult.ErrorKind.HTTP,
                    "HTTP $code${if (detail.isNotBlank()) ": $detail" else ""}",
                    code,
                )
            } catch (e: IOException) {
                LlmResult.Failure(LlmResult.ErrorKind.NETWORK, e.message ?: "网络错误")
            } catch (e: Throwable) {
                LlmResult.Failure(LlmResult.ErrorKind.NETWORK, e.message ?: e::class.simpleName ?: "未知错误")
            }
        }
    }
}
