package com.mt.pronto.notification

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.mt.pronto.data.db.AppDatabase
import com.mt.pronto.data.db.MemoryEntity
import java.util.Calendar

/**
 * 记忆提醒调度器：把「提醒时间」落到系统闹钟。
 *
 * 边界处理：
 * - 提醒时间已过 / 记忆已归档 → 取消而非排程；
 * - Android 12+ 未授予精确闹钟权限 → 降级为 setAndAllowWhileIdle（不崩溃）；
 * - 任何系统异常都吞掉，绝不影响记忆本身的保存。
 */
object ReminderScheduler {

    const val CHANNEL_ID = "memory_reminders"
    private const val REQ_BASE = 7_100

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "记忆提醒",
                NotificationManager.IMPORTANCE_HIGH
            ).apply { description = "记忆事项到点提醒" }
        )
    }

    /** 为一条记忆排程提醒；条件不满足时取消旧闹钟。 */
    fun schedule(context: Context, memory: MemoryEntity) {
        if (memory.archived || memory.reminderAt <= System.currentTimeMillis()) {
            cancel(context, memory.id)
            return
        }
        // 真正触发时刻 = 用户设定的目标时刻 - 提前量
        val fireAt = fireAt(memory)
        if (fireAt <= System.currentTimeMillis()) {
            cancel(context, memory.id)
            return
        }
        ensureChannel(context)
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = pendingIntent(context, memory.id, memory.title, memory.content)
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        runCatching {
            if (exact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fireAt, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fireAt, pi)
            }
        }.onFailure {
            // 精确闹钟被拒时退化为非精确，保证仍能提醒
            runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fireAt, pi) }
        }
    }

    /** 真正触发时刻 = 目标时刻 - 提前量（分钟）。 */
    fun fireAt(memory: MemoryEntity): Long =
        memory.reminderAt - memory.reminderLeadMin * 60_000L

    /**
     * 循环提醒触发后，计算下一次目标时刻（沿用用户设定的「时分」，
     * 在日期上加间隔；自定义规则记在 reminderRepeat>=10 → 每 (值-10) 天）。
     * 返回 0 表示无需再排程。
     */
    fun nextOccurrence(memory: MemoryEntity): Long {
        val rule = memory.reminderRepeat
        if (rule <= 0) return 0L
        val cal = Calendar.getInstance().apply { timeInMillis = memory.reminderAt }
        when {
            // 生日提醒与「提醒时间」共用：选了每年 + 农历生日时按农历推进，阳历直接加一年
            rule == 4 && com.mt.pronto.birthday.BirthdayUtils.decode(memory.birthday)?.let {
                it.calendar == com.mt.pronto.birthday.BirthdayUtils.CAL_LUNAR
            } == true -> return com.mt.pronto.birthday.BirthdayUtils.nextBirthdayMillis(
                memory.birthday, memory.reminderAt, System.currentTimeMillis()
            )
            // 兼容 3.12.0 写入的「农历每年」旧编码
            rule == 5 -> return com.mt.pronto.birthday.BirthdayUtils.nextBirthdayMillis(
                memory.birthday, memory.reminderAt, System.currentTimeMillis()
            )
            rule == 1 -> cal.add(Calendar.DAY_OF_MONTH, 1)
            rule == 2 -> cal.add(Calendar.DAY_OF_MONTH, 7)
            rule == 3 -> cal.add(Calendar.MONTH, 1)
            rule == 4 -> cal.add(Calendar.YEAR, 1)
            rule >= 10 -> cal.add(Calendar.DAY_OF_MONTH, rule - 10)
        }
        return cal.timeInMillis
    }

    fun cancel(context: Context, memoryId: Long) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching {
            am.cancel(pendingIntent(context, memoryId, "", ""))
        }
    }

    /** 开机 / 应用升级后恢复尚未触发的提醒（幂等）。 */
    suspend fun rescheduleAll(context: Context) {
        val list = runCatching {
            AppDatabase.get(context).memoryDao().allActive()
        }.getOrDefault(emptyList())
        list.filter { it.hasReminder }.forEach { schedule(context, it) }
    }

    private fun pendingIntent(
        context: Context,
        memoryId: Long,
        title: String,
        content: String
    ): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = ReminderReceiver.ACTION_FIRE
            putExtra(ReminderReceiver.EXTRA_ID, memoryId)
            putExtra(ReminderReceiver.EXTRA_TITLE, title)
            putExtra(ReminderReceiver.EXTRA_CONTENT, content)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        return PendingIntent.getBroadcast(context, (REQ_BASE + memoryId).toInt(), intent, flags)
    }
}
