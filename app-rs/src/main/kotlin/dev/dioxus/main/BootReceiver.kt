package dev.dioxus.main

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 开机 / 升级 / 系统时间或时区变化后重建提醒闹钟。 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED, // android.intent.action.TIME_SET
            Intent.ACTION_TIMEZONE_CHANGED,
            "android.intent.action.QUICKBOOT_POWERON",
            -> {
                val pending = goAsync()
                Thread {
                    try {
                        ReminderSync.sync(context.applicationContext)
                    } finally {
                        runCatching { pending.finish() }
                    }
                }.apply { isDaemon = true }.start()
            }
        }
    }
}
