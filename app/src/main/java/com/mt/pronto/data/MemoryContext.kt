package com.mt.pronto.data

import android.content.Context
import com.mt.pronto.data.db.AppDatabase
import com.mt.pronto.data.db.MemoryEntity
import com.mt.pronto.data.db.MemorySections
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 对话检索范围（与「检索范围」弹层一一对应）。 */
data class MemoryScope(
    val mode: Mode = Mode.ALL,
    /** 指定分组模式下生效；0 表示未选择。 */
    val groupId: Long = 0L,
    /** 指定记忆模式下生效。 */
    val memoryIds: Set<Long> = emptySet()
) {
    enum class Mode { ALL, GROUP, SPECIFIC }

    /** 供 UI 显示的简短描述。 */
    fun label(groupName: String? = null): String = when (mode) {
        Mode.ALL -> "全部记忆"
        Mode.GROUP -> groupName?.let { "分组：$it" } ?: "指定分组"
        Mode.SPECIFIC -> "指定记忆（${memoryIds.size}）"
    }
}

/**
 * 记忆上下文构建器：把用户记忆按「相关性 + 时效性」排序后拼成提示词片段，
 * 交给对话使用。这样记忆助手才能回答「我记过哪些账号」这类问题。
 *
 * 设计约束：
 * - 只读未归档记忆（归档视为用户已收起的内容）；
 * - 条数与字符数双上限，避免撑爆上下文 / 请求体；
 * - 纯本地检索，不产生额外网络请求；任何异常都回落到空串，不影响对话主流程。
 */
object MemoryContextBuilder {

    private const val MAX_ITEMS = 20
    private const val MAX_CHARS = 3500
    private const val SNIPPET_CHARS = 180

    suspend fun build(context: Context, query: String, scope: MemoryScope): String {
        val all = runCatching {
            AppDatabase.get(context).memoryDao().allActive()
        }.getOrDefault(emptyList())
        if (all.isEmpty()) return ""

        val candidates = when (scope.mode) {
            MemoryScope.Mode.ALL -> all
            MemoryScope.Mode.GROUP -> all.filter { it.groupId == scope.groupId }
            MemoryScope.Mode.SPECIFIC -> all.filter { it.id in scope.memoryIds }
        }
        if (candidates.isEmpty()) return ""

        val tokens = grams(query)
        val now = System.currentTimeMillis()
        val ranked = candidates
            .map { memory -> memory to score(memory, tokens, now) }
            .sortedWith(
                compareByDescending<Pair<MemoryEntity, Int>> { it.second }
                    .thenByDescending { it.first.updatedAt }
            )
            .take(MAX_ITEMS)
            .map { it.first }
        if (ranked.isEmpty()) return ""

        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        val sb = StringBuilder()
        sb.append("以下是用户记忆库中的记录，可能不完整，请据此回答；")
        sb.append("涉及具体信息时请忠于记录，不要编造。\n")
        var used = 0
        for (memory in ranked) {
            val category = MemorySections.labelOf(memory.category)
            val line = buildString {
                append("- [").append(category).append("] ")
                append(fmt.format(Date(memory.updatedAt))).append(' ')
                append("（id=").append(memory.id).append("） ")
                append(snippet(memory))
                if (memory.hasReminder) append("（有提醒）")
                append('\n')
            }
            if (used + line.length > MAX_CHARS) break
            sb.append(line)
            used += line.length
        }
        return sb.toString()
    }

    /** 相关性打分：2-gram 命中为主，时效性与提醒为辅。 */
    private fun score(memory: MemoryEntity, tokens: Set<String>, now: Long): Int {
        if (tokens.isEmpty()) return recencyScore(memory, now)
        val haystack = memory.title + ' ' + memory.content
        var hits = 0
        tokens.forEach { if (haystack.contains(it, ignoreCase = true)) hits++ }
        var score = hits * 10
        if (hits > 0) score += 20
        if (memory.hasReminder) score += 6
        return score + recencyScore(memory, now)
    }

    /** 越新越高（0~9），避免旧记忆因为关键词偶合而挤掉新记录。 */
    private fun recencyScore(memory: MemoryEntity, now: Long): Int {
        val ageDays = ((now - memory.updatedAt).coerceAtLeast(0L) / 86_400_000L).toInt()
        return (9 - ageDays.coerceAtMost(9))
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

    private fun snippet(memory: MemoryEntity): String {
        val raw = memory.content.ifBlank { memory.title }
        val oneLine = raw.replace(Regex("\\s+"), " ").trim()
        return if (oneLine.length <= SNIPPET_CHARS) oneLine
        else oneLine.take(SNIPPET_CHARS) + "…"
    }
}
