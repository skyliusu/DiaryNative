package com.mt.pronto

import android.content.Context
import android.content.SharedPreferences

/**
 * 设置中心扩展偏好：主题色、分割线、应用图标、自动备份策略、更新、调试、高级、
 * 快捷功能、分组排序。
 *
 * 与 [AgentPrefs] / [AppearancePrefs] 共用同一个 prefs 文件（agentdai_settings），
 * 但集中在这里管理，避免再往两个大对象里塞零散开关。
 */
object SettingsPrefs {
    private const val NAME = "agentdai_settings"

    // ── 主题色 ──
    const val THEME_ORANGE = "orange"
    const val THEME_BLUE = "blue"
    const val THEME_GREEN = "green"
    const val THEME_PURPLE = "purple"
    const val THEME_PINK = "pink"
    const val THEME_GRAPHITE = "graphite"

    const val KEY_THEME_COLOR = "theme_color"
    const val KEY_DIVIDER = "divider_visible"
    const val KEY_APP_ICON = "app_icon_style"

    // ── 自动备份 ──
    const val KEY_AUTO_BACKUP_FREQ = "auto_backup_frequency"
    const val KEY_AUTO_BACKUP_CHARGING = "auto_backup_charging_only"

    // ── 更新 ──
    const val KEY_UPDATE_REMIND = "update_remind"
    const val KEY_BETA_CHANNEL = "beta_channel"

    // ── 调试 / 高级 ──

    // ── 快捷功能 / 排序 ──
    const val KEY_QUICK_FEATURES = "quick_features"
    const val KEY_GROUP_ORDER = "group_order"

    /** 主题色可选项：id -> 中文名。 */
    val themeColorNames: List<Pair<String, String>> = listOf(
        THEME_ORANGE to "拾光橙",
        THEME_BLUE to "天青蓝",
        THEME_GREEN to "豆沙绿",
        THEME_PURPLE to "藕荷紫",
        THEME_PINK to "绯粉",
        THEME_GRAPHITE to "石墨灰"
    )

    /** 应用图标可选项：id -> 中文名。 */
    /** 应用图标风格键（与 AndroidManifest 里的三个 activity-alias 对应）。 */
    const val ICON_DEFAULT = "default"
    const val ICON_GLASS = "glass"
    const val ICON_MONO = "mono"

    val appIconNames: List<Pair<String, String>> = listOf(
        "default" to "默认图标",
        "glass" to "玻璃风格",
        "mono" to "单色图标"
    )

    /** 自动备份频率：id -> 中文名。 */
    val autoBackupFrequencies: List<Pair<String, String>> = listOf(
        "off" to "关闭",
        "daily" to "每天",
        "weekly" to "每周"
    )

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    // ── 主题色 ──
    fun themeColor(context: Context): String =
        prefs(context).getString(KEY_THEME_COLOR, THEME_ORANGE) ?: THEME_ORANGE

    fun setThemeColor(context: Context, value: String) {
        prefs(context).edit().putString(KEY_THEME_COLOR, value).apply()
    }

    // ── 分割线 ──
    fun dividerVisible(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DIVIDER, true)

    fun setDividerVisible(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_DIVIDER, value).apply()
    }

    // ── 应用图标 ──
    fun appIcon(context: Context): String =
        prefs(context).getString(KEY_APP_ICON, "default") ?: "default"

    fun setAppIcon(context: Context, value: String) {
        prefs(context).edit().putString(KEY_APP_ICON, value).apply()
    }

    // ── 自动备份 ──
    fun autoBackupFrequency(context: Context): String =
        prefs(context).getString(KEY_AUTO_BACKUP_FREQ, "off") ?: "off"

    fun setAutoBackupFrequency(context: Context, value: String) {
        prefs(context).edit().putString(KEY_AUTO_BACKUP_FREQ, value).apply()
    }

    fun autoBackupChargingOnly(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_BACKUP_CHARGING, false)

    fun setAutoBackupChargingOnly(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_BACKUP_CHARGING, value).apply()
    }

    /** 自动备份的间隔毫秒；关闭返回 0。 */
    fun autoBackupIntervalMs(context: Context): Long = when (autoBackupFrequency(context)) {
        "daily" -> 24L * 60 * 60 * 1000
        "weekly" -> 7L * 24 * 60 * 60 * 1000
        else -> 0L
    }

    // ── 更新 ──
    fun updateRemind(context: Context): Boolean =
        prefs(context).getBoolean(KEY_UPDATE_REMIND, true)

    fun setUpdateRemind(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_UPDATE_REMIND, value).apply()
    }

    fun betaChannel(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BETA_CHANNEL, false)

    fun setBetaChannel(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_BETA_CHANNEL, value).apply()
    }

    // ── 快捷功能 ──
    /** 长按图标 / 小组件快捷入口（逗号分隔，顺序即展示顺序）。 */
    fun quickFeatures(context: Context): List<String> {
        val raw = prefs(context).getString(KEY_QUICK_FEATURES, "new,timeline,search,privacy") ?: ""
        return raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun setQuickFeatures(context: Context, values: List<String>) {
        prefs(context).edit().putString(KEY_QUICK_FEATURES, values.joinToString(",")).apply()
    }

    // ── 分组排序 ──
    /** 用户自定义的分组顺序（分组 id，逗号分隔）；未列出的分组排在后面。 */
    fun groupOrder(context: Context): List<Long> {
        val raw = prefs(context).getString(KEY_GROUP_ORDER, "") ?: ""
        return raw.split(",").mapNotNull { it.trim().toLongOrNull() }
    }

    fun setGroupOrder(context: Context, ids: List<Long>) {
        prefs(context).edit().putString(KEY_GROUP_ORDER, ids.joinToString(",")).apply()
    }

    /** 恢复默认：只重置本对象管理的键。 */
    fun reset(context: Context) {
        prefs(context).edit()
            .remove(KEY_THEME_COLOR)
            .remove(KEY_DIVIDER)
            .remove(KEY_APP_ICON)
            .remove(KEY_AUTO_BACKUP_FREQ)
            .remove(KEY_AUTO_BACKUP_CHARGING)
            .remove(KEY_UPDATE_REMIND)
            .remove(KEY_BETA_CHANNEL)
            .remove(KEY_QUICK_FEATURES)
            .remove(KEY_GROUP_ORDER)
            .apply()
    }
}
