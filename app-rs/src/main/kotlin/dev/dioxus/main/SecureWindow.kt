package dev.dioxus.main

import android.app.Activity
import android.view.WindowManager

/** 隐私 PIN / 隐私空间 / 应用锁界面使用，阻止截屏与最近任务预览。 */
object SecureWindow {
    private val reasons = mutableSetOf<String>()

    @Synchronized
    fun set(activity: Activity, enabled: Boolean, reason: String = "privacy") {
        if (enabled) reasons.add(reason) else reasons.remove(reason)
        val secure = reasons.isNotEmpty()
        if (secure) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}
