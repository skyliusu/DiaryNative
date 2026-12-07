package com.mt.pronto.notification

import android.content.pm.PackageManager
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.mt.pronto.AgentPrefs
import com.mt.pronto.data.db.AppDatabase
import com.mt.pronto.data.db.MemoryEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 通知记忆：监听系统通知，命中关键词（且应用在白名单内）时自动转成一条记忆。
 *
 * 用户在系统「通知使用权」中授权后生效；未授权时 onListenerConnected 不会被回调，
 * 服务不会执行任何写入。关键词为空时使用 [DEFAULT_KEYWORDS]。
 */
class NotificationMemoryService : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 最近已处理通知的去重缓冲：key -> 处理时刻（ms），避免同一通知反复更新重复入库。 */
    private val recent = LinkedHashMap<String, Long>()

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!AgentPrefs.notificationMemoryOn(this)) return
        val pkg = sbn.packageName
        if (pkg == packageName) return // 忽略自身通知

        if (!appAllowed(pkg)) return
        val (title, text) = extract(sbn)
        val haystack = "$title $text"
        if (!matchesKeyword(haystack)) return

        // 10 分钟内同源同标题去重
        val key = "$pkg|${sbn.id}|$title"
        val now = System.currentTimeMillis()
        synchronized(recent) {
            if (recent.size > 80) recent.clear()
            val last = recent[key]
            if (last != null && now - last < 10 * 60_000L) return
            recent[key] = now
        }

        scope.launch {
            runCatching { persist(pkg, title, text) }
        }
    }

    override fun onListenerConnected() {
        // 授权后首次回调；无需额外动作，保持服务存活即可
    }

    private fun appAllowed(pkg: String): Boolean {
        val raw = AgentPrefs.notificationApps(this).trim()
        if (raw.isEmpty()) return true // 未配置应用白名单 = 全部应用
        val set = raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        return pkg in set
    }

    private fun matchesKeyword(haystack: String): Boolean {
        val configured = AgentPrefs.notificationKeywords(this).trim()
        val keywords = if (configured.isEmpty()) DEFAULT_KEYWORDS else configured
        val lower = haystack.lowercase()
        return keywords.split(',').map { it.trim() }
            .filter { it.isNotEmpty() }
            .any { lower.contains(it.lowercase()) }
    }

    private fun extract(sbn: StatusBarNotification): Pair<String, String> {
        val extras: Bundle = sbn.notification?.extras ?: Bundle()
        val title = extras.getCharSequence("android.title")?.toString().orEmpty()
        val text = extras.getCharSequence("android.text")?.toString().orEmpty()
        val bigText = extras.getCharSequence("android.bigText")?.toString().orEmpty()
        return title to (if (bigText.isNotBlank()) bigText else text)
    }

    private suspend fun persist(pkg: String, title: String, text: String) {
        val appLabel = runCatching {
            packageManager.getApplicationLabel(
                packageManager.getApplicationInfo(pkg, 0)
            ).toString()
        }.getOrDefault(pkg)

        val content = listOf(title, text).filter { it.isNotBlank() }
            .joinToString("：").trim().ifBlank { "$appLabel 的通知" }
        val memoryTitle = "$appLabel · ${title.ifBlank { "通知" }}".take(24)

        val dao = AppDatabase.get(this).memoryDao()
        val now = System.currentTimeMillis()
        dao.insert(
            MemoryEntity(
                id = dao.nextId(),
                title = memoryTitle,
                content = content,
                createdAt = now,
                updatedAt = now,
                source = "notification",
                category = "note"
            )
        )
    }

    override fun onDestroy() {
        super.onDestroy()
        // 不主动取消 scope，让在途写入完成；服务被系统回收时随进程结束
    }

    companion object {
        /** 默认关键词：通知标题/正文命中任一即转记忆（用户可在设置里自定义）。 */
        val DEFAULT_KEYWORDS = "提醒,待办,截止,会议,预约,日程,快递,订单,账单,付款,通知"

        /** 是否已授予通知使用权。 */
        fun isEnabled(context: android.content.Context): Boolean =
            android.provider.Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            )?.contains(context.packageName) == true

        /** 打开系统「通知使用权」设置页，引导用户授权。 */
        fun openSettings(context: android.content.Context) {
            runCatching {
                val intent = android.content.Intent(
                    "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"
                )
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }
        }

        /** 通过包名取应用显示名（设置页展示用）。 */
        fun appLabel(context: android.content.Context, pkg: String): String = runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
    }
}
