package com.mt.pronto.worker

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import com.mt.pronto.core.AppContainer

/** WorkManager 自定义工厂：把 [AppContainer] 注入 Worker（不引入 Hilt）。 */
class AppWorkerFactory(private val container: AppContainer) : WorkerFactory() {
    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters
    ): ListenableWorker? = when (workerClassName) {
        AIAnalysisWorker::class.java.name -> AIAnalysisWorker(appContext, workerParameters, container)
        else -> null
    }
}
