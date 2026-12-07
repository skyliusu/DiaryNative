package com.mt.pronto

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * 应用图标切换。
 *
 * Android 不允许运行时改 `android:icon`，标准做法是给同一个 Activity 配多个
 * `activity-alias`（默认 / 玻璃 / 单色），每个 alias 各带 LAUNCHER intent-filter，
 * 通过 `PackageManager.setComponentEnabledSetting` 只启用其中一个。
 *
 * 注意：切换后桌面上的图标可能不会立刻刷新，需要等桌面重新拉取，或者手动
 * 移除图标后重新从应用列表拖出——这一点在设置页的说明文字里已经写明。
 */
object AppIconSwitcher {

    /** activity-alias 类名的命名空间（= Gradle namespace），不是 applicationId。
     *  ComponentName 的 package 部分必须用真实的 applicationId（context.packageName），
     *  否则 setComponentEnabledSetting 找不到组件。历史版本误把这里当包名用，导致图标页闪退。 */
    private const val CLASS_NS = "com.mt.pronto"

    /** alias 的完整类名，必须与 AndroidManifest 里的 android:name 一致。 */
    private data class Style(val key: String, val component: String)

    private val styles = listOf(
        Style(SettingsPrefs.ICON_DEFAULT, "$CLASS_NS.LauncherDefault"),
        Style(SettingsPrefs.ICON_GLASS, "$CLASS_NS.LauncherGlass"),
        Style(SettingsPrefs.ICON_MONO, "$CLASS_NS.LauncherMono")
    )

    /** 应用已保存的图标风格；找不到对应 alias 时回退默认。 */
    fun apply(context: Context, key: String) = runCatching {
        val target = styles.firstOrNull { it.key == key } ?: styles.first()
        val pm = context.packageManager
        styles.forEach { style ->
            val state = if (style == target) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
            runCatching {
                pm.setComponentEnabledSetting(
                    ComponentName(context.packageName, style.component),
                    state,
                    PackageManager.DONT_KILL_APP
                )
            }
        }
    }

    /** 当前实际启用的图标风格（以系统状态为准，读不到就用偏好值）。 */
    fun current(context: Context): String = runCatching {
        val pm = context.packageManager
        val enabled = styles.firstOrNull { style ->
            runCatching {
                pm.getComponentEnabledSetting(ComponentName(context.packageName, style.component)) ==
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            }.getOrDefault(false)
        }
        enabled?.key ?: SettingsPrefs.appIcon(context)
    }.getOrDefault(SettingsPrefs.appIcon(context))
}
