package dev.dioxus.main

import android.content.Context
import android.util.Log
import androidx.work.Worker
import androidx.work.WorkerParameters

/**
 * Periodically asks Rust to run its automatic-backup due-time and configuration checks.
 *
 * A failed run must not cancel the persistent schedule: the next period will retry the check.
 * There is deliberately no backup-setting or due-time logic on the Kotlin side.
 */
class AutoBackupWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : Worker(appContext, workerParams) {

    override fun doWork(): Result {
        return try {
            val app = applicationContext
            if (!NativePaths.ensure(app)) {
                Log.w(TAG, "Skipping automatic backup because native initialization failed")
                return Result.success()
            }

            val message = NativePaths.runAutoBackupBlocking()
            if (message.isNotEmpty()) Log.i(TAG, "autoBackup: $message")

            // Rust reports a disabled/not-yet-due backup as an empty message. Any thrown failure
            // is handled below; keeping the periodic work successful ensures the next check runs.
            Result.success()
        } catch (error: Throwable) {
            Log.e(TAG, "Automatic backup check failed", error)
            Result.success()
        }
    }

    private companion object {
        const val TAG = "AutoBackupWorker"
    }
}
