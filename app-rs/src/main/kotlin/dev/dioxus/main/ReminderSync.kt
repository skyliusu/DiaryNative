package dev.dioxus.main

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * app-rs 提醒调度：Rust 写 `files/reminders.json`，Kotlin 只负责系统闹钟与通知。
 *
 * 重复规则和下一次目标时刻必须走 JNI → pronto_core::reminder；推进后也必须经
 * MainActivity.advanceReminder → Store.set_reminder 入队 memory.setReminder，
 * 不在这里直接改 reminders.json。已排程 id 用 commit() 原子持久化，便于取消删除项。
 */
object ReminderSync {
    private const val TAG = "ReminderSync"
    const val CHANNEL_ID = "memory_reminders_rs"
    private const val REQ_BASE = 9_100
    const val OPEN_REQ_BASE = 21_000
    const val DONE_REQ_BASE = 41_000
    private const val NOTIFICATION_BASE = 1_000
    private const val MINUTE_MS = 60_000L
    private const val MAX_LEAD_MINUTES = 9_999
    private const val PREFS_NAME = "reminder_sync_rs"
    private const val KEY_SCHEDULED_IDS = "scheduled_ids"

    private val syncLock = ReentrantLock()

    data class Item(
        val id: Long,
        val at: Long,
        val leadMin: Int,
        val repeat: Int,
        val title: String,
        val content: String,
    )

    fun remindersFile(context: Context): File = File(context.filesDir, "reminders.json")

    /** Rust 侧写入的全量清单；本方法幂等重排，并取消已删除/失效的旧闹钟。 */
    fun sync(context: Context) {
        val app = context.applicationContext
        syncLock.withLock {
            // 文件损坏时保留旧闹钟，避免一次瞬时读取失败取消全部提醒。
            val items = readItems(app) ?: run {
                Log.w(TAG, "reminders.json unreadable; keeping previously scheduled alarms")
                return@withLock
            }
            val now = System.currentTimeMillis()
            val previous = scheduledIds(app)
            // 同 id 只保留最后一项；无效项不会进入候选集。
            val currentItems = items
                .filter { it.at > 0 && isValid(it) }
                .associateBy { it.id }
            val scheduled = mutableSetOf<Long>()

            for (id in previous - currentItems.keys) {
                cancel(app, id)
            }
            for (item in currentItems.values) {
                if (scheduleLocked(app, item, now)) {
                    scheduled += item.id
                } else {
                    cancel(app, item.id)
                }
            }
            saveScheduledIds(app, scheduled)
            Log.i(TAG, "sync items=${items.size} active=${currentItems.size} scheduled=${scheduled.size}")
        }
    }

    fun load(context: Context): List<Item> = readItems(context.applicationContext).orEmpty()

    fun find(context: Context, id: Long): Item? =
        readItems(context.applicationContext)?.firstOrNull { it.id == id && isValid(it) }

    /** 返回 true 表示确实写入了一个系统闹钟（精确权限缺失时允许非精确降级）。 */
    fun schedule(context: Context, item: Item): Boolean {
        val app = context.applicationContext
        return syncLock.withLock { scheduleLocked(app, item, System.currentTimeMillis()) }
    }

    private fun scheduleLocked(context: Context, item: Item, now: Long): Boolean {
        if (!isValid(item)) {
            return false
        }
        val target = nextScheduledAt(context, item, now) ?: return false
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        ensureChannel(context)
        val fireAt = target - item.leadMin * MINUTE_MS
        if (fireAt <= now) return false

        val pi = pendingIntent(context, item.copy(at = target), fireAt)
        val exact = runCatching {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        }.getOrDefault(false)
        return runCatching {
            if (exact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fireAt, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fireAt, pi)
            }
            true
        }.getOrElse {
            Log.w(TAG, "exact schedule failed id=${item.id}; trying inexact", it)
            runCatching {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fireAt, pi)
                true
            }.getOrDefault(false)
        }
    }

    /**
     * 求“通知时刻仍晚于 now”的目标时刻。核心 API 以目标时刻为口径，因此这里把
     * now + lead 作为 horizon；一次性过期提醒直接放弃，循环提醒跳过所有过期周期。
     */
    private fun nextScheduledAt(context: Context, item: Item, now: Long): Long? {
        val leadMs = item.leadMin * MINUTE_MS
        val fireAt = item.at - leadMs
        if (fireAt > now) return item.at
        if (item.repeat == 0) return null
        val next = nextOccurrence(context, item.at, item.repeat, now + leadMs)
        return next.takeIf { it > 0 && it - leadMs > now }
    }

    /** 校验广播是否仍对应当前文件中的这一轮，避免编辑/删除后的旧 PendingIntent 发通知。 */
    fun matchesScheduledOccurrence(context: Context, item: Item, fireAt: Long, now: Long): Boolean {
        if (fireAt <= 0L || fireAt > now || !isValid(item)) return false
        val expectedTarget = nextScheduledAt(context, item, fireAt - 1L) ?: return false
        return expectedTarget - item.leadMin * MINUTE_MS == fireAt
    }

    fun cancel(context: Context, id: Long) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, FireReceiver::class.java).apply {
            action = FireReceiver.ACTION
            putExtra(FireReceiver.EXTRA_ID, id)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            alarmRequestCode(id),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        runCatching { am.cancel(pi) }
            .onFailure { Log.w(TAG, "cancel failed id=$id", it) }
    }

    private fun pendingIntent(context: Context, item: Item, fireAt: Long): PendingIntent {
        val intent = Intent(context, FireReceiver::class.java).apply {
            action = FireReceiver.ACTION
            putExtra(FireReceiver.EXTRA_ID, item.id)
            putExtra(FireReceiver.EXTRA_TITLE, item.title)
            putExtra(FireReceiver.EXTRA_CONTENT, item.content)
            putExtra(FireReceiver.EXTRA_AT, item.at)
            putExtra(FireReceiver.EXTRA_REPEAT, item.repeat)
            putExtra(FireReceiver.EXTRA_LEAD, item.leadMin)
            putExtra(FireReceiver.EXTRA_FIRE_AT, fireAt)
        }
        return PendingIntent.getBroadcast(
            context,
            alarmRequestCode(item.id),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "记忆提醒", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "拾光 Rust 版到点提醒" }
        )
    }

    /** 触发后通过 Store 推进循环（同时入队写命令），再立即排下一轮。 */
    fun rescheduleAfterFire(context: Context, item: Item) {
        val app = context.applicationContext
        if (item.repeat == 0) {
            cancel(app, item.id)
            return
        }
        val now = System.currentTimeMillis()
        val next = nextOccurrence(app, item.at, item.repeat, now + item.leadMin * MINUTE_MS)
        if (next <= 0L) {
            cancel(app, item.id)
            return
        }
        val advanced = runCatching {
            NativePaths.ensure(app)
            MainActivity.advanceReminder(item.id, next)
        }.onFailure {
            Log.w(TAG, "advance failed id=${item.id}", it)
        }.getOrDefault(false)
        if (advanced) {
            schedule(app, item.copy(at = next))
        } else {
            // 写命令失败时仍保留下一轮系统闹钟；下次同步/开机再重试持久化。
            Log.w(TAG, "advance rejected id=${item.id}; scheduling next alarm only")
            schedule(app, item)
        }
    }

    /** 通知“完成”动作：next=0 仍走 Store.set_reminder，确保清除命令入队。 */
    fun complete(context: Context, id: Long) {
        val app = context.applicationContext
        val current = find(app, id)
        if (current == null) {
            cancel(app, id)
            return
        }
        val cleared = runCatching {
            NativePaths.ensure(app)
            MainActivity.advanceReminder(id, 0L)
        }.onFailure {
            Log.w(TAG, "complete failed id=$id", it)
        }.getOrDefault(false)
        if (cleared) {
            cancel(app, id)
            sync(app)
        }
    }

    fun notificationId(id: Long): Int = (NOTIFICATION_BASE + id).toInt()

    private fun nextOccurrence(context: Context, at: Long, repeat: Int, now: Long): Long {
        if (repeat == 0) return 0L
        return runCatching {
            // Receiver 可能冷启动进程；先注入目录与时区，再调用核心规则。
            NativePaths.ensure(context)
            MainActivity.nextReminderOccurrence(at, repeat, now)
        }.onFailure {
            Log.w(TAG, "next occurrence failed at=$at repeat=$repeat", it)
        }.getOrDefault(0L)
    }

    private fun isValid(item: Item): Boolean =
        item.id > 0L &&
            item.at > 0L &&
            item.leadMin in 0..MAX_LEAD_MINUTES &&
            (item.repeat in 0..5 || item.repeat in 11..375)

    private fun readItems(context: Context): List<Item>? {
        val file = remindersFile(context)
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { index ->
                runCatching {
                    val value = arr.getJSONObject(index)
                    Item(
                        id = value.getLong("id"),
                        at = value.getLong("at"),
                        leadMin = value.optInt("leadMin", 0),
                        repeat = value.optInt("repeat", 0),
                        title = value.optString("title", ""),
                        content = value.optString("content", ""),
                    )
                }.getOrNull()
            }
        }.onFailure {
            Log.w(TAG, "failed to read reminders.json", it)
        }.getOrNull()
    }

    private fun scheduledIds(context: Context): Set<Long> =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getStringSet(KEY_SCHEDULED_IDS, emptySet())
            .orEmpty()
            .mapNotNull { it.toLongOrNull() }
            .toSet()

    private fun saveScheduledIds(context: Context, ids: Set<Long>) {
        val values = ids.map { it.toString() }.toSet()
        // commit() 同步落盘，SharedPreferences 内部以原子文件替换完成写入。
        val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_SCHEDULED_IDS, values)
            .commit()
        if (!saved) Log.w(TAG, "failed to persist scheduled ids")
    }

    private fun alarmRequestCode(id: Long): Int = (REQ_BASE + id).toInt()
}

/** 到点广播：重新读取当前文件，发通知 + 循环推进；也处理通知“完成”动作。 */
class FireReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION && intent.action != ACTION_DONE) return
        val id = intent.getLongExtra(EXTRA_ID, 0L)
        if (id <= 0L) return
        val pending = goAsync()
        Thread {
            try {
                val app = context.applicationContext
                NativePaths.ensure(app)
                if (intent.action == ACTION_DONE) {
                    ReminderSync.complete(app, id)
                    val nm = context.getSystemService(NotificationManager::class.java)
                    nm?.cancel(ReminderSync.notificationId(id))
                } else {
                    handleFire(app, intent, id)
                }
            } catch (error: Throwable) {
                Log.e("FireReceiver", "reminder id=$id failed", error)
            } finally {
                runCatching { pending.finish() }
            }
        }.apply { isDaemon = true }.start()
    }

    private fun handleFire(context: Context, intent: Intent, id: Long) {
        // 不再信任广播里的标题/正文/时刻；当前文件是唯一事实来源。
        val item = ReminderSync.find(context, id)
        if (item == null) {
            ReminderSync.cancel(context, id)
            return
        }
        val intentLead = intent.getIntExtra(EXTRA_LEAD, -1)
        val intentRepeat = intent.getIntExtra(EXTRA_REPEAT, -1)
        val fireAt = intent.getLongExtra(EXTRA_FIRE_AT, 0L)
        val now = System.currentTimeMillis()
        if (intentLead != item.leadMin ||
            intentRepeat != item.repeat ||
            !ReminderSync.matchesScheduledOccurrence(context, item, fireAt, now)
        ) {
            Log.i(TAG, "stale alarm ignored id=$id; rescheduling current state")
            ReminderSync.schedule(context, item)
            return
        }

        ReminderSync.ensureChannel(context)
        val open = PendingIntent.getActivity(
            context,
            (ReminderSync.OPEN_REQ_BASE + id).toInt(),
            Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = Uri.parse("shiguang://memory/$id")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val done = PendingIntent.getBroadcast(
            context,
            (ReminderSync.DONE_REQ_BASE + id).toInt(),
            Intent(context, FireReceiver::class.java).apply {
                action = ACTION_DONE
                putExtra(EXTRA_ID, id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val body = item.content.replace(Regex("\\s+"), " ").trim().ifBlank {
            item.title.ifBlank { "有一条记忆提醒" }
        }
        val notification = NotificationCompat.Builder(context, ReminderSync.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("记忆提醒")
            .setContentText(body.take(80))
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "完成", done)
            .build()
        runCatching {
            context.getSystemService(NotificationManager::class.java)
                ?.notify(ReminderSync.notificationId(id), notification)
        }.onFailure {
            Log.w(TAG, "notify failed id=$id", it)
        }
        ReminderSync.rescheduleAfterFire(context, item)
    }

    companion object {
        private const val TAG = "FireReceiver"
        const val ACTION = "dev.dioxus.main.reminder.FIRE"
        const val ACTION_DONE = "dev.dioxus.main.reminder.DONE"
        const val EXTRA_ID = "memory_id"
        const val EXTRA_TITLE = "memory_title"
        const val EXTRA_CONTENT = "memory_content"
        const val EXTRA_AT = "reminder_at"
        const val EXTRA_REPEAT = "reminder_repeat"
        const val EXTRA_LEAD = "reminder_lead"
        const val EXTRA_FIRE_AT = "reminder_fire_at"
    }
}
