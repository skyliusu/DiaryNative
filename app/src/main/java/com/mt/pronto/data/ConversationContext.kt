package com.mt.pronto.data

import android.content.Context
import com.mt.pronto.data.db.AppDatabase
import com.mt.pronto.data.db.MessageEntity
import com.mt.pronto.data.db.SessionEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 历史对话上下文构建器：把「记忆助手」此前的对话片段按相关性 + 时效性挑出来，
 * 拼成提示词片段交给本轮对话，让助手能回答「我们上次聊到哪」「继续刚才的话题」这类问题。
 *
 * ## 一、获取来源（唯一事实来源）
 * Room 数据库的两张表：
 * - `sessions`  ← [SessionEntity]（会话元信息）
 * - `messages`  ← [MessageEntity]（每条消息，按 sessionId 归属）
 *
 * 写入方：
 * - `ChatPersist.persist(...)`：对话页点「保存对话」或退出/切后台时，把尚未入库的消息追加进会话；
 * - `LegacyJsonImporter`：旧版 `filesDir/agentdai/sessions/` 下的 JSON 文件一次性迁入，之后不再读文件。
 *
 * 因此本类只读 Room，不读 JSON、不发网络请求。
 *
 * ## 二、数据结构
 * ```
 * sessions(id, title, createdAt, updatedAt)
 * messages(id, sessionId, role=user|assistant, content, sortOrder, images(JSON), createdAt)
 * ```
 *
 * ## 三、调用方式
 * `ChatViewModel.sendMessage()` 在拼 system prompt 时调用 [build]：
 * - `query`：本轮用户输入（用于 2-gram 检索）；
 * - `excludeSessionId`：当前正在进行的会话 id，避免把本轮对话重复塞进上下文；
 * - 返回纯文本片段，由调用方拼到 `basePrompt` 之后。
 *
 * Agent 模式不走这里——它注册了 `session_search` 工具，可按需主动检索历史会话。
 *
 * 设计约束：只读、最多扫描 12 个最近会话、条数与字符数双上限、任何异常回落到空串，
 * 绝不影响对话主流程。
 */
object ConversationContextBuilder {

    /** 最多扫描多少个最近会话（避免会话很多时逐条读消息过慢）。 */
    private const val MAX_SESSIONS = 20

    /** 最多注入多少条消息。 */
    private const val MAX_ITEMS = 6

    /** 注入片段的字符上限。 */
    private const val MAX_CHARS = 1400

    /** 单条消息摘要长度。 */
    private const val SNIPPET_CHARS = 160

    /** 关键词无命中时，至少补最近几条，保证「继续刚才的话题」也有上下文。 */
    private const val RECENT_FALLBACK = 2

    suspend fun build(
        context: Context,
        query: String,
        excludeSessionId: Long = -1L
    ): String {
        val db = runCatching { AppDatabase.get(context) }.getOrNull() ?: return ""
        val sessions = runCatching { db.sessionDao().all() }
            .getOrDefault(emptyList())
            .filter { it.id != excludeSessionId }
            .take(MAX_SESSIONS)
        if (sessions.isEmpty()) return ""

        val tokens = grams(query)
        val now = System.currentTimeMillis()
        val ranked = mutableListOf<Hit>()

        // 一次查询即缓存「会话 → 消息」，供命中与兜底复用，避免重复读库
        val messagesBySession = sessions.map { session ->
            session to runCatching { db.messageDao().ofSession(session.id) }
                .getOrDefault(emptyList())
        }

        messagesBySession.forEach { (session, messages) ->
            messages.forEach inner@{ message ->
                if (message.content.isBlank()) return@inner
                val hits = hits(message.content, tokens)
                // 有检索词时要求命中；无检索词（如"最近聊了什么"）则按时间取最近
                if (tokens.isNotEmpty() && hits == 0) return@inner
                ranked += Hit(session, message, hits * 10 + recency(message.createdAt, now))
            }
        }

        // 关键词没命中：补最近「有内容」的会话末尾几条，避免上下文完全为空
        if (ranked.size < RECENT_FALLBACK) {
            val fallback = messagesBySession.firstOrNull { (_, messages) ->
                messages.any { it.content.isNotBlank() }
            }
            if (fallback != null) {
                fallback.second
                    .filter { it.content.isNotBlank() }
                    .takeLast(RECENT_FALLBACK)
                    .forEach { message ->
                        if (ranked.none { it.message.id == message.id }) {
                            ranked += Hit(fallback.first, message, recency(message.createdAt, now))
                        }
                    }
            }
        }

        val picked = ranked
            .sortedWith(
                compareByDescending<Hit> { it.score }
                    .thenByDescending { it.message.createdAt }
            )
            .take(MAX_ITEMS)
        if (picked.isEmpty()) return ""

        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        val sb = StringBuilder()
        sb.append("以下是此前的对话记录片段，仅供回忆上下文；")
        sb.append("不要逐字复述，也不要声称记得未列出的内容。\n")
        var used = 0
        picked.forEach { hit ->
            val head = buildString {
                append('[').append(fmt.format(Date(hit.message.createdAt))).append(" · ")
                append(hit.session.title.ifBlank { "对话 #${hit.session.id}" })
                append("]\n")
            }
            val who = if (hit.message.role == "user") "用户" else "助手"
            val body = "  $who：" + snippet(hit.message.content) + "\n"
            if (used + head.length + body.length > MAX_CHARS) return@forEach
            sb.append(head).append(body)
            used += head.length + body.length
        }
        return if (used == 0) "" else sb.toString()
    }

    /** 排序中间结构：命中的会话 / 消息 / 得分。 */
    private data class Hit(
        val session: SessionEntity,
        val message: MessageEntity,
        val score: Int
    )

    private fun hits(content: String, tokens: Set<String>): Int {
        if (tokens.isEmpty()) return 0
        var n = 0
        tokens.forEach { if (content.contains(it, ignoreCase = true)) n++ }
        return n
    }

    /** 越新越高（0~9），避免旧对话因关键词偶合挤掉近期内容。 */
    private fun recency(at: Long, now: Long): Int {
        val ageDays = ((now - at).coerceAtLeast(0L) / 86_400_000L).toInt()
        return 9 - ageDays.coerceAtMost(9)
    }

    /** 中文按 2-gram 切分，英文/数字按整词，兼顾两种输入。 */
    private fun grams(text: String): Set<String> {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return emptySet()
        val out = mutableSetOf<String>()
        cleaned.split(Regex("[\\s，。,.!?！？、;；:：\"'（）()\\[\\]]+"))
            .filter { it.length >= 2 }
            .forEach { out.add(it) }
        val letters = cleaned.filter { it.isLetterOrDigit() }
        if (letters.length >= 2) {
            for (i in 0..letters.length - 2) out.add(letters.substring(i, i + 2))
        }
        return out
    }

    private fun snippet(content: String): String {
        val oneLine = content.replace(Regex("\\s+"), " ").trim()
        return if (oneLine.length <= SNIPPET_CHARS) oneLine
        else oneLine.take(SNIPPET_CHARS) + "…"
    }
}
