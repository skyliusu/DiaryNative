package com.mt.pronto.aiframework.llm

import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/** 工厂：创建带 Bearer 鉴权的 Retrofit LLM 客户端。 */
object LlmClientFactory {
    fun create(baseUrl: String, apiKey: String, model: String): RetrofitLlmClient {
        val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            encodeDefaults = false
        }

        val okHttp = OkHttpClient.Builder().apply {
            if (apiKey.isNotBlank()) {
                addInterceptor { chain ->
                    val authorized = chain.request().newBuilder()
                        .header("Authorization", "Bearer ${apiKey.trim()}")
                        .build()
                    chain.proceed(authorized)
                }
            }
        }.build()

        val service = Retrofit.Builder()
            .baseUrl(normalizeBaseUrl(baseUrl))
            .client(okHttp)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(LlmService::class.java)

        return RetrofitLlmClient(service = service, json = json, model = model)
    }

    /**
     * Retrofit 的 @Url 相对路径要求 baseUrl 以 '/' 结尾。
     * 去掉误粘贴的端点后缀（chat/completions、responses），保留 .../v1/。
     */
    private fun normalizeBaseUrl(input: String): String {
        var url = input.trim().trimEnd('/')
        for (suffix in arrayOf("/chat/completions", "/responses")) {
            if (url.endsWith(suffix, ignoreCase = true)) {
                url = url.removeSuffix(suffix)
                break
            }
        }
        return "$url/"
    }
}
