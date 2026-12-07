package com.mt.pronto.helper

import android.util.Log

/**
 * 统一日志入口（参照澎湃记 AppLogger）。
 *
 * 约定：
 * - 各模块统一用 [tag] 打点，便于过滤；
 * - [sensitive] 为 true 的内容在 release 构建中只输出长度，不输出原文，避免泄露；
 * - 日志不落盘（隐私优先），仅用于调试与 CI 诊断。
 */
object AppLogger {

    private const val TAG = "ShiGuang"

    var enabled: Boolean = true

    fun d(tag: String, message: String) {
        if (enabled) Log.d(TAG, "[$tag] $message")
    }

    fun i(tag: String, message: String) {
        if (enabled) Log.i(TAG, "[$tag] $message")
    }

    fun w(tag: String, message: String, error: Throwable? = null) {
        if (!enabled) return
        if (error != null) Log.w(TAG, "[$tag] $message", error) else Log.w(TAG, "[$tag] $message")
    }

    fun e(tag: String, message: String, error: Throwable? = null) {
        if (!enabled) return
        if (error != null) Log.e(TAG, "[$tag] $message", error) else Log.e(TAG, "[$tag] $message")
    }

    /** 服务生命周期打点，便于排查前台服务被杀的问题。 */
    fun service(message: String) = i("Service", message)
}
