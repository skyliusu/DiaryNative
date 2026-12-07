package com.mt.pronto.ui

import android.app.Activity
import android.view.WindowManager

/**
 * 引用计数的 FLAG_SECURE 管理：
 * 隐私页、隐私回收站、PIN 输入弹层可能同时存在，任意一个释放都不能提前清掉其他页面的截屏保护。
 */
object SecureWindow {
    private var holders = 0
    private var window: android.view.Window? = null

    fun acquire(activity: Activity?) {
        if (activity == null) return
        if (holders == 0) {
            window = activity.window
            window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        holders++
    }

    fun release(activity: Activity?) {
        if (activity == null || holders == 0) return
        holders--
        if (holders == 0) {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            window = null
        }
    }
}
