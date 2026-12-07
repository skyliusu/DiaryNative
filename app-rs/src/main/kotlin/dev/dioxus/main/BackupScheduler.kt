package dev.dioxus.main

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/** Persistent, single-flight scheduling for Rust-owned automatic-backup checks. */
object BackupScheduler {
    private const val TAG = "BackupScheduler"
    private const val REPEAT_INTERVAL_HOURS = 12L

    const val UNIQUE_WORK_NAME = "auto_backup_periodic"

    /**
     * Reconciles the one periodic request without creating duplicate workers. UPDATE also
     * replaces stale request constraints while leaving an already-running check alone.
     */
    fun ensureScheduled(context: Context) {
        runCatching {
            val app = context.applicationContext
            val request = PeriodicWorkRequestBuilder<AutoBackupWorker>(
                REPEAT_INTERVAL_HOURS,
                TimeUnit.HOURS,
            )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .addTag(TAG)
                .build()

            WorkManager.getInstance(app).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }.onFailure { error ->
            Log.w(TAG, "Could not schedule automatic backup", error)
        }
    }

    /** Cancels future checks; Rust remains responsible for persisting backup settings. */
    fun cancel(context: Context) {
        runCatching {
            WorkManager.getInstance(context.applicationContext)
                .cancelUniqueWork(UNIQUE_WORK_NAME)
        }.onFailure { error ->
            Log.w(TAG, "Could not cancel automatic backup", error)
        }
    }
}
