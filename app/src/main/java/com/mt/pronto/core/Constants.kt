package com.mt.pronto.core

/** 全局常量：action、深链、通知 channel、DB 名等。集中管理避免散落。 */
object Constants {
    const val DB_NAME = "shiguang.db"

    // 运行时 action 字符串仍用 com.diary.app（= applicationId），用户升级后广播/快捷方式不失效
    const val ACTION_PREFIX = "com.diary.app.action"
    const val ACTION_REMINDER_FIRE = "$ACTION_PREFIX.REMINDER_FIRE"
    const val ACTION_REMINDER_DONE = "$ACTION_PREFIX.REMINDER_DONE"
    const val ACTION_MANUAL_SNAP = "$ACTION_PREFIX.MANUAL_SNAP"
    const val ACTION_MCP_START = "$ACTION_PREFIX.MCP_START"
    const val ACTION_MCP_STOP = "$ACTION_PREFIX.MCP_STOP"
    const val ACTION_MCP_QUERY = "$ACTION_PREFIX.MCP_QUERY"

    const val DEEP_LINK_SCHEME = "pronto"
    const val DEEP_LINK_HOST_MEMORY = "memory"

    const val CHANNEL_REMINDERS = "memory_reminders"
    const val CHANNEL_AI = "ai_analysis"

    const val WORK_TAG_AI = "ai_analysis"
}
