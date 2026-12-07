package com.mt.pronto.notification

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.mt.pronto.core.Constants

/**
 * 统一通知出口：集中管理通知渠道创建、权限校验与发送。
 *
 * 所有业务通知（记忆提醒、AI 分析完成等）都应由此发出，避免各调用点重复处理
 * Android 8+ 的渠道创建与 Android 13+ 的 POST_NOTIFICATIONS 运行时权限。
 * 无权限或任何异常时静默忽略，绝不影响业务主流程。
 */
object Notifier {

    /** 一次性创建应用使用的全部通知渠道（幂等，可重复调用）。 */
    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        if (manager.getNotificationChannel(Constants.CHANNEL_REMINDERS) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    Constants.CHANNEL_REMINDERS,
                    "记忆提醒",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply { description = "记忆事项到点提醒" }
            )
        }
        if (manager.getNotificationChannel(Constants.CHANNEL_AI) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    Constants.CHANNEL_AI,
                    "AI 分析",
                    NotificationManager.IMPORTANCE_LOW
                ).apply { description = "记忆 AI 分析完成通知" }
            )
        }
    }

    /** 是否有发布通知的权限（Android 13+ 需 POST_NOTIFICATIONS）。 */
    fun canPost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    /** 安全发送通知：无权限或任何异常时静默忽略。 */
    fun notify(context: Context, id: Int, notification: Notification, tag: String? = null) {
        if (!canPost(context)) return
        runCatching {
            NotificationManagerCompat.from(context).notify(tag, id, notification)
        }
    }

    /** 取消指定通知。 */
    fun cancel(context: Context, id: Int, tag: String? = null) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(tag, id)
        }
    }
}
