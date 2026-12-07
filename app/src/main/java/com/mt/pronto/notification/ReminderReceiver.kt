package com.mt.pronto.notification

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.mt.pronto.MainActivity
import com.mt.pronto.data.db.AppDatabase
import com.mt.pronto.data.db.MemoryEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** 到点提醒：弹出本地通知，点击回到记忆助手。 */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_FIRE) return

        val id = intent.getLongExtra(EXTRA_ID, 0L)
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val content = intent.getStringExtra(EXTRA_CONTENT).orEmpty()

        Notifier.ensureChannels(context)

        // 取完整记忆实体（含提前量/重复规则）用于超级岛展示与深链
        val memory = runCatching { runBlocking { AppDatabase.get(context).memoryDao().byId(id) } }
            .getOrNull()

        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("memory_id", id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        )

        val viewAction = PendingIntent.getActivity(
            context,
            1,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("memory_id", id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        )

        val doneAction = PendingIntent.getBroadcast(
            context,
            2,
            Intent(context, ReminderDoneReceiver::class.java).apply {
                action = ReminderDoneReceiver.ACTION
                putExtra(ReminderDoneReceiver.EXTRA_ID, id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        )

        val body = content.replace(Regex("\\s+"), " ").trim()
            .ifBlank { title.ifBlank { "有一条记忆提醒" } }

        val builder = NotificationCompat.Builder(context, ReminderScheduler.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(
                memory?.let { com.mt.pronto.birthday.BirthdayUtils.notificationTitle(it.birthday) }
                    ?: "记忆提醒"
            )
            .setContentText(body.take(80))
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_view, "查看详情", viewAction)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "完成", doneAction)

        // 小米超级岛 / 焦点通知：仅在有完整记忆实体时附加，其它设备忽略这些 extras
        val notification = builder.build()
        if (memory != null) {
            runCatching { notification.extras.putAll(XiaomiSuperIsland.buildExtras(context, memory)) }
        }

        // 统一通知出口：内部已做权限校验与异常兜底，无权限时静默忽略
        Notifier.notify(context, (1000 + id).toInt(), notification)

        // 循环提醒：把目标时刻推进到下一次，并重新排程；失败则放弃，不影响本次通知
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                val db = AppDatabase.get(context)
                val memory = db.memoryDao().byId(id) ?: return@runCatching
                if (!memory.hasReminder || memory.archived) return@runCatching
                val next = ReminderScheduler.nextOccurrence(memory)
                if (next <= 0L) return@runCatching
                db.memoryDao().setReminderSchedule(
                    id, next, memory.reminderLeadMin, memory.reminderRepeat, System.currentTimeMillis()
                )
                ReminderScheduler.schedule(context, memory.copy(reminderAt = next))
            }
        }
    }

    companion object {
        const val ACTION_FIRE = "com.diary.app.reminder.FIRE"
        const val EXTRA_ID = "memory_id"
        const val EXTRA_TITLE = "memory_title"
        const val EXTRA_CONTENT = "memory_content"
    }
}
