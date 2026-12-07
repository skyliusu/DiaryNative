package com.mt.pronto

import android.content.Context

object AppLock {

    /**
     * 应用锁是否生效：开关打开 **且** 已设置 PIN。
     * 带上 PIN 判据是为了兜底脏数据（开关为开但 PIN 被清除）——
     * 否则用户会陷入「无密码可输、永远进不去」的死局。
     */
    fun isEnabled(context: Context): Boolean {
        return AgentPrefs.appLockOn(context) && AgentPrefs.hasAppLockPin(context)
    }

    fun setPin(context: Context, pin: String) {
        AgentPrefs.setAppLockPin(context, pin)
    }

    fun disable(context: Context) {
        AgentPrefs.disableAppLock(context)
    }

    /** 应用锁验证：仅在应用锁开启时有效。 */
    fun verify(context: Context, input: String): Boolean =
        isEnabled(context) && verifyPin(context, input)

    /**
     * 只校验 PIN 本身，不看应用锁开关。
     * 隐私记忆与应用锁共用 PIN，但隐私记忆可以在应用锁关闭的情况下独立使用，
     * 因此隐私解锁必须走这里，否则应用锁一关就永远解不开隐私记忆。
     */
    fun verifyPin(context: Context, input: String): Boolean =
        AgentPrefs.verifyAppLockPin(context, input)

    /** 是否使用生物识别解锁：已开启且已设置 PIN（应用锁与隐私记忆共用）。 */
    fun useBiometric(context: Context): Boolean =
        AgentPrefs.biometricEnabled(context) && AgentPrefs.hasAppLockPin(context)

    fun lockTimeoutSeconds(context: Context): Int =
        AgentPrefs.lockTimeoutSeconds(context)

    fun isTimedOut(context: Context): Boolean {
        if (!isEnabled(context)) return false
        val last = AgentPrefs.lastActiveTimestamp(context)
        if (last == 0L) return true
        val timeout = lockTimeoutSeconds(context) * 1000L
        return System.currentTimeMillis() - last > timeout
    }

    fun refreshActivity(context: Context) {
        AgentPrefs.setLastActiveTimestamp(context, System.currentTimeMillis())
    }
}
