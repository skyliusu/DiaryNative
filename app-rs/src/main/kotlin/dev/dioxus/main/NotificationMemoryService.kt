package dev.dioxus.main

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * 通知记忆：只读取通知标题/正文，命中应用与关键词规则后通过写命令桥生成记忆。
 *
 * 配置与 Rust 设置页共用 `filesDir/notification_memory.json`：
 * `{"enabled":false,"separateSpace":false,"apps":"","keywords":""}`。
 * 本服务不直接访问 Room；命令由正式版命令消费端事务写入并按 requestId 去重。
 */
class NotificationMemoryService : NotificationListenerService() {

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "notification-memory-queue")
    }
    private val nextMemoryId = AtomicLong(System.currentTimeMillis())

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val config = loadConfig(this)
        if (!config.enabled) return

        val pkg = sbn.packageName?.trim().orEmpty()
        if (pkg.isEmpty() || pkg == packageName) return
        if (!appAllowed(config, pkg)) return

        val (title, text) = extract(sbn)
        val haystack = "$title $text"
        if (!matchesKeyword(config, haystack)) return

        // 与 Kotlin 主包一致：10 分钟内同源、同 id、同标题只处理一次。
        val key = "$pkg|${sbn.id}|$title"
        val now = System.currentTimeMillis()
        val duplicate = synchronized(recent) {
            if (recent.size > MAX_RECENT) recent.clear()
            val last = recent[key]
            if (last != null && now - last < DEDUP_WINDOW_MS) {
                true
            } else {
                recent[key] = now
                false
            }
        }
        if (duplicate) return

        val appContext = applicationContext
        executor.execute {
            runCatching {
                // 入队前再读一次：设置页刚关闭功能或修改规则时，不捕获旧规则的内容。
                val latest = loadConfig(appContext)
                if (!latest.enabled || !appAllowed(latest, pkg) || !matchesKeyword(latest, haystack)) {
                    return@execute
                }
                enqueueMemory(appContext, pkg, title, text, latest.separateSpace)
            }.onFailure { error ->
                // 不记录标题、正文或完整命令，避免把通知内容泄露到 logcat。
                Log.w(TAG, "notification memory enqueue failed", error)
            }
        }
    }

    override fun onListenerConnected() {
        // 授权后系统会绑定服务；这里不需要额外写入或持久化通知内容。
    }

    override fun onDestroy() {
        executor.shutdown() // 已提交任务继续完成；服务销毁后不再接收新任务。
        super.onDestroy()
    }

    private fun extract(sbn: StatusBarNotification): Pair<String, String> {
        val extras: Bundle = sbn.notification?.extras ?: Bundle()
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        return title to if (bigText.isNotBlank()) bigText else text
    }

    private fun enqueueMemory(
        context: Context,
        pkg: String,
        title: String,
        text: String,
        separateSpace: Boolean,
    ) {
        val appLabel = appLabel(context, pkg)
        val content = listOf(title, text)
            .filter { it.isNotBlank() }
            .joinToString("：")
            .trim()
            .ifBlank { "$appLabel 的通知" }
        val memoryTitle = "$appLabel · ${title.ifBlank { "通知" }}".take(MEMORY_TITLE_MAX)
        val now = System.currentTimeMillis()
        val memoryId = nextMemoryId.incrementAndGet()
        val tags = if (separateSpace) {
            JSONArray().put(SEPARATE_SPACE_TAG)
        } else {
            JSONArray()
        }
        val memory = JSONObject().apply {
            put("id", memoryId)
            put("title", memoryTitle)
            put("content", content)
            put("createdAt", now)
            put("updatedAt", now)
            put("images", JSONArray())
            put("source", MEMORY_SOURCE)
            put("thumbnailPath", JSONObject.NULL)
            put("imageHashes", JSONArray())
            put("links", JSONArray())
            put("category", "note")
            put("groupId", 0L)
            put("reminderAt", 0L)
            put("reminderLeadMin", 0)
            put("reminderRepeat", 0)
            put("realtime", false)
            put("privacy", false)
            put("archived", false)
            put("deletedAt", JSONObject.NULL)
            put("tags", tags)
            put("imageLabels", JSONArray())
            put("birthday", "")
        }
        if (!NativePaths.ensure(context)) throw IOException("native paths unavailable")
        if (!NotificationMemoryBridge.enqueue(memory.toString())) {
            throw IOException("Rust command queue rejected notification memory")
        }
        NativePaths.pokeMainAppCommandConsumer()
    }

    companion object {
        const val PREFS_FILE = "notification_memory.json"
        const val DEFAULT_KEYWORDS = "提醒,待办,截止,会议,预约,日程,快递,订单,账单,付款,通知"
        const val MEMORY_SOURCE = "notification"
        const val SEPARATE_SPACE_TAG = "space:notification"

        private const val TAG = "NotificationMemory"
        private const val MAX_RECENT = 80
        private const val DEDUP_WINDOW_MS = 10 * 60_000L
        private const val MEMORY_TITLE_MAX = 24
        private val recent = LinkedHashMap<String, Long>()

        data class NotificationMemoryConfig(
            val enabled: Boolean = false,
            val separateSpace: Boolean = false,
            val apps: String = "",
            val keywords: String = "",
        )

        /** 每次读取磁盘，设置页保存后服务无需重启即可生效。损坏文件按关闭处理。 */
        fun loadConfig(context: Context): NotificationMemoryConfig {
            val file = File(context.filesDir, PREFS_FILE)
            if (!file.isFile) return NotificationMemoryConfig()
            return runCatching {
                val json = JSONObject(file.readText(Charsets.UTF_8))
                NotificationMemoryConfig(
                    enabled = json.optBoolean("enabled", false),
                    separateSpace = json.optBoolean("separateSpace", false),
                    apps = json.optString("apps", ""),
                    keywords = json.optString("keywords", ""),
                )
            }.getOrDefault(NotificationMemoryConfig())
        }

        /** 供 Kotlin 壳或迁移代码使用；正常设置入口由 Rust 页面保存同一文件。 */
        fun saveConfig(context: Context, config: NotificationMemoryConfig) {
            val json = JSONObject().apply {
                put("enabled", config.enabled)
                put("separateSpace", config.separateSpace)
                put("apps", config.apps)
                put("keywords", config.keywords)
            }
            writeAtomically(File(context.filesDir, PREFS_FILE), json.toString(2))
        }

        /** 是否已被用户授予通知使用权。 */
        fun isEnabled(context: Context): Boolean =
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

        /** 打开系统通知使用权设置页；设备没有该页面时回退到应用详情页。 */
        fun openSettings(context: Context): Boolean {
            val listenerSettings = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(listenerSettings) }.isSuccess) return true

            val appDetails = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(android.net.Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching { context.startActivity(appDetails) }.isSuccess
        }

        /** 通过包名取应用显示名（命令标题使用；失败时保留包名）。 */
        fun appLabel(context: Context, pkg: String): String = runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)

        private fun appAllowed(config: NotificationMemoryConfig, pkg: String): Boolean {
            val allowed = splitList(config.apps)
            return allowed.isEmpty() || pkg in allowed
        }

        private fun matchesKeyword(config: NotificationMemoryConfig, haystack: String): Boolean {
            val configured = splitList(config.keywords)
            val keywords = configured.ifEmpty { splitList(DEFAULT_KEYWORDS) }
            if (keywords.isEmpty()) return false
            val lower = haystack.lowercase(Locale.ROOT)
            return keywords.any { lower.contains(it.lowercase(Locale.ROOT)) }
        }

        private fun splitList(raw: String): Set<String> =
            raw.split(',', '\n')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet()


    }
}
