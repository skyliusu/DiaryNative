package com.mt.pronto.aiframework.llm

/** LLM 传输层最小接口；[chat] 为遗留调用方提供字符串门面。 */
interface LlmClient {
    suspend fun complete(req: CompletionRequest): LlmResult

    /** 兼容门面：失败时抛出 [LlmException]。 */
    suspend fun chat(req: CompletionRequest): String = when (val r = complete(req)) {
        is LlmResult.Success -> r.text
        is LlmResult.Failure -> throw LlmException(r)
    }
}
