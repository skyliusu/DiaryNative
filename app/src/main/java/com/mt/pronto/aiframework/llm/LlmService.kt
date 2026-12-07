package com.mt.pronto.aiframework.llm

import kotlinx.serialization.json.JsonObject
import okhttp3.ResponseBody
import retrofit2.http.Body
import retrofit2.http.POST
import retrofit2.http.Url

/** Retrofit 声明：路径经 @Url 动态注入，body 为 kotlinx.serialization 构造的 JsonObject。 */
interface LlmService {
    @POST
    suspend fun post(@Url path: String, @Body body: JsonObject): ResponseBody
}
