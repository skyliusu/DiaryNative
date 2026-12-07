package com.mt.pronto.worker

import android.content.Context
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager

/** 后台任务入队入口；UI / 兼容层只依赖此类，不直接构造 WorkRequest。 */
object WorkScheduler {
    const val KEY_MEMORY_ID = "memory_id"
    private const val UNIQUE_AI_ANALYSIS = "ai_analysis_%d"

    /** 为单条记忆排一次 AI 索引分析（联网 + 非低电量时执行，同 id 去重覆盖）。 */
    fun analyzeMemory(context: Context, memoryId: Long) {
        if (memoryId <= 0L) return
        val input = Data.Builder()
            .putLong(KEY_MEMORY_ID, memoryId)
            .build()
        val request = OneTimeWorkRequestBuilder<AIAnalysisWorker>()
            .setInputData(input)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .build()
            )
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(
                UNIQUE_AI_ANALYSIS.format(memoryId),
                ExistingWorkPolicy.REPLACE,
                request
            )
    }

    /** 取消某条记忆尚未执行的分析。 */
    fun cancelAnalysis(context: Context, memoryId: Long) {
        WorkManager.getInstance(context.applicationContext)
            .cancelUniqueWork(UNIQUE_AI_ANALYSIS.format(memoryId))
    }
}
