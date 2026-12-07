package com.mt.pronto

import android.content.Context

/** 对话会话落库：将尚未保存的消息写入 [AgentStore]。 */
object ChatPersist {

    fun deriveTitle(messages: List<AiAgent.ChatMessage>): String {
        val firstUser = messages.firstOrNull { it.role == "user" && it.content.isNotBlank() }
        val raw = firstUser?.content?.trim()?.replace('\n', ' ') ?: ""
        if (raw.isEmpty()) {
            val now = java.time.LocalDateTime.now()
            return "AI对话 " + now.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        }
        return if (raw.length <= 20) raw else raw.take(20)
    }

    data class PersistResult(
        val sessionId: Long,
        val historySavedCount: Int
    )

    /**
     * 将 [allMessages] 中尚未入库的部分写入会话 [sessionId]（为 -1 时新建）。
     * 返回推进后的会话 id 与历史进度，便于下次续写而不重复插入。
     */
    fun persist(
        context: Context,
        sessionId: Long,
        allMessages: List<AiAgent.ChatMessage>,
        historySavedCount: Int
    ): PersistResult {
        val store = AgentStore.get(context.applicationContext)
        var sid = sessionId
        var historyCount = historySavedCount

        val pending = allMessages.drop(historySavedCount)
        if (pending.isNotEmpty()) {
            if (sid <= 0) {
                sid = store.createSession(deriveTitle(allMessages))
            }
            if (sid <= 0) {
                return PersistResult(sessionId, historySavedCount)
            }
            pending.forEachIndexed { index, msg ->
                store.appendMessage(sid, msg.role, msg.content, historySavedCount + index, msg.images)
            }
            historyCount = allMessages.size
        }

        return PersistResult(sessionId = sid, historySavedCount = historyCount)
    }
}
