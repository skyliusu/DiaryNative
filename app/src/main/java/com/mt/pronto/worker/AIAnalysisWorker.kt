package com.mt.pronto.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.mt.pronto.aiframework.llm.ChatMessage
import com.mt.pronto.aiframework.llm.CompletionRequest
import com.mt.pronto.aiframework.llm.ImageEncoder
import com.mt.pronto.aiframework.llm.LlmResult
import com.mt.pronto.core.AppContainer

/**
 * 单条记忆的 AI 索引分析：读取记忆首图 → LLM 生成关键词 → 写回 imageLabels。
 * 网络 / HTTP 类失败交给 WorkManager 重试；配置缺失 / 空响应不重试。
 */
class AIAnalysisWorker(
    appContext: Context,
    params: WorkerParameters,
    private val container: AppContainer
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val memoryId = inputData.getLong(WorkScheduler.KEY_MEMORY_ID, -1L)
        if (memoryId <= 0L) return Result.failure()

        val client = container.llmClient() ?: return Result.failure()
        val memory = container.memoryRepository.byId(memoryId) ?: return Result.success()
        val imagePath = memory.images.firstOrNull() ?: return Result.success()
        val dataUri = ImageEncoder.toDataUri(imagePath) ?: return Result.success()

        val request = CompletionRequest(
            messages = listOf(
                ChatMessage(
                    role = "user",
                    content = "用 16 个以内的关键词描述这张图片的主体、场景、物品、文字和地点线索，" +
                        "只输出关键词，用逗号分隔。",
                    images = listOf(dataUri)
                )
            ),
            systemPrompt = "你是图片索引助手。",
            temperature = 0.2,
            maxTokens = 100,
            style = container.defaultApiStyle()
        )

        return when (val result = client.complete(request)) {
            is LlmResult.Success -> {
                val labels = result.text.trim()
                    .split(',', '，', '、', '\n')
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .take(24)
                if (labels.isNotEmpty()) {
                    container.memoryRepository.setImageLabels(memoryId, labels)
                }
                Result.success()
            }
            is LlmResult.Failure -> when (result.kind) {
                LlmResult.ErrorKind.NETWORK, LlmResult.ErrorKind.HTTP ->
                    if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.failure()
                else -> Result.failure()
            }
        }
    }

    private companion object {
        const val MAX_RETRIES = 3
    }
}
