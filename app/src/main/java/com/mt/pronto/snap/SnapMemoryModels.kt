package com.mt.pronto.snap

import android.content.Context
import android.content.SharedPreferences

/** 识记分类：默认按来源应用推断，用户可在详情里改。 */
enum class SnapCategory(val label: String) {
    SOCIAL("社交"),
    SHOPPING("购物"),
    VIDEO("视频"),
    READING("阅读"),
    FINANCE("金融"),
    TRAVEL("出行"),
    TOOLS("工具"),
    OTHER("其他")
}

/** 识记条目中的一个可交互元素（用于还原界面结构与快速定位）。 */
data class SnapElement(
    val text: String = "",
    val type: String = "",
    val clickable: Boolean = false,
    val bounds: String = ""
)

/**
 * 一条识记：截图 + 当前界面文字/元素 + 元数据（时间、来源应用、触发方式）。
 * 实体即领域模型，直接复用 Room 的 SnapEntity。
 */
typealias SnapMemory = com.mt.pronto.data.db.SnapEntity

/** 自动识记模式。 */
enum class SnapAutoMode(val label: String, val desc: String) {
    OFF("关闭", "不自动识记，仅手动触发"),
    FOLLOW_SHOT("跟随系统截图", "检测到系统截图后自动识记当前界面（推荐）"),
    ACTIVE("主动识记", "切换页面时主动识记，按设定频率限制，更耗电")
}

/** 识记频率档位（主动识记模式下的最小间隔）。 */
enum class SnapInterval(val label: String, val ms: Long) {
    LOW("低频（约 30 秒）", 30_000L),
    STANDARD("标准（约 15 秒）", 15_000L),
    HIGH("高频（约 8 秒）", 8_000L)
}

/** 识记相关偏好设置。 */
object SnapPrefs {
    private const val FILE = "snap_prefs"
    private const val KEY_AUTO_MODE = "auto_mode"
    private const val KEY_INTERVAL = "interval"
    private const val KEY_BLOCKED = "blocked_pkgs"
    private const val KEY_LAST_CAPTURE = "last_capture_at"
    private const val KEY_LAST_SHOT_URI = "last_shot_uri"
    private const val KEY_RETENTION_DAYS = "retention_days"
    private const val KEY_MAX_ENTRIES = "max_entries"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun autoMode(context: Context): SnapAutoMode =
        runCatching {
            SnapAutoMode.valueOf(prefs(context).getString(KEY_AUTO_MODE, SnapAutoMode.OFF.name)!!)
        }.getOrDefault(SnapAutoMode.OFF)

    fun setAutoMode(context: Context, mode: SnapAutoMode) {
        prefs(context).edit().putString(KEY_AUTO_MODE, mode.name).apply()
    }

    fun interval(context: Context): SnapInterval =
        runCatching {
            SnapInterval.valueOf(prefs(context).getString(KEY_INTERVAL, SnapInterval.STANDARD.name)!!)
        }.getOrDefault(SnapInterval.STANDARD)

    fun setInterval(context: Context, value: SnapInterval) {
        prefs(context).edit().putString(KEY_INTERVAL, value.name).apply()
    }

    /** 被屏蔽的来源应用（用户选择不记录的应用）。 */
    fun blockedPackages(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_BLOCKED, emptySet()) ?: emptySet()

    fun setBlocked(context: Context, packages: Set<String>) {
        prefs(context).edit().putStringSet(KEY_BLOCKED, packages).apply()
    }

    fun lastCaptureAt(context: Context): Long = prefs(context).getLong(KEY_LAST_CAPTURE, 0L)

    fun setLastCaptureAt(context: Context, at: Long) {
        prefs(context).edit().putLong(KEY_LAST_CAPTURE, at).apply()
    }

    /** 已处理过的截图 URI，避免同一次截图被重复处理。 */
    fun lastShotUri(context: Context): String = prefs(context).getString(KEY_LAST_SHOT_URI, "") ?: ""

    fun setLastShotUri(context: Context, uri: String) {
        prefs(context).edit().putString(KEY_LAST_SHOT_URI, uri).apply()
    }

    /** 保留策略：只保留最近 N 天的识记，0 = 不清理。 */
    fun retentionDays(context: Context): Int = prefs(context).getInt(KEY_RETENTION_DAYS, 0)

    fun setRetentionDays(context: Context, days: Int) {
        prefs(context).edit().putInt(KEY_RETENTION_DAYS, days.coerceAtLeast(0)).apply()
    }

    /** 保留策略：最多保留 N 条识记（超出删除最旧），0 = 不限制。 */
    fun maxEntries(context: Context): Int = prefs(context).getInt(KEY_MAX_ENTRIES, 0)

    fun setMaxEntries(context: Context, max: Int) {
        prefs(context).edit().putInt(KEY_MAX_ENTRIES, max.coerceAtLeast(0)).apply()
    }
}
