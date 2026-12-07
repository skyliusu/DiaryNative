package com.mt.pronto.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import com.mt.pronto.helper.AppLogger
import com.mt.pronto.shared.ShareIntake
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 分享归档前台服务（参照澎湃记 ShareRecognitionService）。
 *
 * 为什么从 Activity 协程搬到这里：
 * - 分享处理包含网络下载，Activity 被回收或用户切走时协程会被取消，导致「分享丢失」；
 * - 前台服务有独立生命周期与通知，处理完成后自行停止；
 * - 冷启动时若队列里还有未完成的分享，不带 extras 启动本服务即可续跑。
 */
class ShareIngestService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var intake: ShareIntake

    override fun onCreate() {
        super.onCreate()
        intake = ShareIntake(this)
        startForeground(NOTIFICATION_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AppLogger.service("ShareIngestService onStartCommand startId=$startId")
        scope.launch {
            runCatching {
                val payload = ShareIntake.parse(intent)
                if (!payload.isEmpty) {
                    intake.accept(payload)?.let { intake.process(it) }
                }
                // 无论是否有新分享，都顺带续跑队列里未完成的任务
                intake.resumePending()
            }.onFailure { e ->
                AppLogger.e("ShareIngestService", "处理失败", e)
            }
            stopForegroundCompat()
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun stopForegroundCompat() {
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "分享归档",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "保存系统分享到拾光时的进行中提示" }
            manager.createNotificationChannel(channel)
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
            .setContentTitle("拾光正在保存分享")
            .setContentText("图片与链接会存入记忆，完成后自动消失")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "share_ingest"
        private const val NOTIFICATION_ID = 4201

        /** 构造一次处理请求：把系统分享 Intent 的 action / extras / clipData 原样带过来。 */
        fun intentFor(source: Intent?): Intent = Intent().apply {
            if (source != null) {
                action = source.action
                putExtras(source)
                clipData = source.clipData
                type = source.type
            }
        }
    }
}
