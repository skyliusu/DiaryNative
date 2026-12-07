package com.mt.pronto.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import com.mt.pronto.data.db.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 「完成」快捷操作：来自通知栏按钮或小米超级岛的操作条。
 * 取消该条提醒通知；若为非循环提醒，则一并清除 reminderAt（移出提醒列表）。
 */
class ReminderDoneReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val id = intent.getLongExtra(EXTRA_ID, 0L)
        if (id <= 0) return

        // 立即撤掉通知
        runCatching { NotificationManagerCompat.from(context).cancel((1000 + id).toInt()) }

        // 非循环提醒：清除提醒时间，避免留在「已过期」列表
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                val db = AppDatabase.get(context)
                val memory = db.memoryDao().byId(id) ?: return@runCatching
                if (memory.reminderRepeat <= 0) {
                    db.memoryDao().setReminder(id, 0L, System.currentTimeMillis())
                }
            }
        }
    }

    companion object {
        const val ACTION = "com.diary.app.action.REMINDER_DONE"
        const val EXTRA_ID = "memory_id"
    }
}
