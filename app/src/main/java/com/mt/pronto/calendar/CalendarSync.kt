package com.mt.pronto.calendar

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.mt.pronto.data.db.AppDatabase
import com.mt.pronto.data.db.MemoryEntity
import com.mt.pronto.notification.ReminderScheduler
import java.util.TimeZone

/**
 * 日历同步（单向导出 + 单向导入，UI 上合称“同步”）：
 * - 导出：把未归档、非隐私、未来有提醒的记忆写入系统主日历，并记录 eventId 以便更新；
 * - 导入：把未来 30 天的系统日历事件创建成带提醒的记忆，按 eventId 去重。
 */
object CalendarSync {

    private fun prefs(context: Context) =
        context.getSharedPreferences("calendar_sync", Context.MODE_PRIVATE)

    fun hasPermissions(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) ==
                PackageManager.PERMISSION_GRANTED

    fun primaryCalendarId(context: Context): Long? {
        val projection = arrayOf(CalendarContract.Calendars._ID)
        val selection = "${CalendarContract.Calendars.IS_PRIMARY}=1 AND " +
            "${CalendarContract.Calendars.VISIBLE}=1"
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            selection,
            null,
            null
        )?.use { c ->
            if (c.moveToFirst()) return c.getLong(0)
        }
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            "${CalendarContract.Calendars.VISIBLE}=1",
            null,
            null
        )?.use { c ->
            if (c.moveToFirst()) return c.getLong(0)
        }
        return null
    }

    suspend fun export(context: Context): Int {
        if (!hasPermissions(context)) return -1
        val calendarId = primaryCalendarId(context) ?: return -1
        val now = System.currentTimeMillis()
        val memories = AppDatabase.get(context).memoryDao().allActive()
            .filter { it.reminderAt > now && !it.privacy }
        var count = 0
        memories.forEach { memory ->
            runCatching {
                val eventId = upsertEvent(context, calendarId, memory)
                if (eventId > 0) {
                    prefs(context).edit().putLong("event_${memory.id}", eventId).apply()
                    count++
                }
            }
        }
        return count
    }

    private fun upsertEvent(context: Context, calendarId: Long, memory: MemoryEntity): Long {
        val title = memory.title.ifBlank { memory.content.take(20) }
        val description = buildString {
            append(memory.content.take(2000))
            if (memory.tags.isNotEmpty()) append("\n标签：").append(memory.tags.joinToString("、"))
        }
        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, title)
            put(CalendarContract.Events.DESCRIPTION, description)
            put(CalendarContract.Events.DTSTART, memory.reminderAt)
            put(CalendarContract.Events.DTEND, memory.reminderAt + 60 * 60 * 1000L)
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            put(CalendarContract.Events.HAS_ALARM, 1)
        }
        val savedId = prefs(context).getLong("event_${memory.id}", 0L)
        if (savedId > 0) {
            val updated = context.contentResolver.update(
                ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, savedId),
                values,
                null,
                null
            )
            if (updated > 0) return savedId
        }
        val uri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            ?: return -1L
        val id = ContentUris.parseId(uri)
        runCatching {
            // 更新事件时避免重复插入提醒
            context.contentResolver.delete(
                CalendarContract.Reminders.CONTENT_URI,
                "${CalendarContract.Reminders.EVENT_ID}=?",
                arrayOf(id.toString())
            )
            context.contentResolver.insert(
                CalendarContract.Reminders.CONTENT_URI,
                ContentValues().apply {
                    put(CalendarContract.Reminders.EVENT_ID, id)
                    put(CalendarContract.Reminders.MINUTES, memory.reminderLeadMin)
                    put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
                }
            )
        }
        return id
    }

    suspend fun import(context: Context): Int {
        if (!hasPermissions(context)) return -1
        val db = AppDatabase.get(context)
        val now = System.currentTimeMillis()
        val end = now + 30L * 24 * 60 * 60 * 1000
        val projection = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DESCRIPTION,
            CalendarContract.Events.DTSTART
        )
        val selection = "${CalendarContract.Events.DTSTART} >= ? AND " +
            "${CalendarContract.Events.DTSTART} <= ? AND " +
            "${CalendarContract.Events.DELETED}=0"
        // 不把拾光自己导出的事件再导入回来
        val exportedIds = prefs(context).all.entries
            .filter { it.key.startsWith("event_") }
            .mapNotNull { (it.value as? Long)?.takeIf { id -> id > 0 } }
            .toSet()
        var count = 0
        context.contentResolver.query(
            CalendarContract.Events.CONTENT_URI,
            projection,
            selection,
            arrayOf(now.toString(), end.toString()),
            "${CalendarContract.Events.DTSTART} ASC"
        )?.use { c ->
            while (c.moveToNext() && count < 50) {
                val eventId = c.getLong(0)
                if (eventId in exportedIds) continue
                if (prefs(context).getBoolean("imported_$eventId", false)) continue
                val title = c.getString(1).orEmpty().ifBlank { "日历事件" }
                val description = c.getString(2).orEmpty()
                val start = c.getLong(3)
                if (start <= 0) continue
                val memory = MemoryEntity(
                    id = db.memoryDao().nextId(),
                    title = title.take(40),
                    content = description.ifBlank { title } + "\n\n来自系统日历",
                    createdAt = System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis(),
                    category = "note",
                    source = "calendar",
                    reminderAt = start,
                    tags = listOf("日历")
                )
                db.memoryDao().insert(memory)
                ReminderScheduler.schedule(context, memory)
                prefs(context).edit().putBoolean("imported_$eventId", true).apply()
                count++
            }
        }
        return count
    }

    fun resetImportHistory(context: Context) {
        prefs(context).edit().clear().apply()
    }
}
