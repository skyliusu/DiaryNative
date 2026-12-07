package com.mt.pronto.agent

import android.content.Context
import com.mt.pronto.AgentMemory
import com.mt.pronto.AgentStore
import com.mt.pronto.AiAgent
import com.mt.pronto.data.db.AppDatabase
import com.mt.pronto.data.db.MemoryEntity
import com.mt.pronto.data.db.MemorySections
import com.mt.pronto.snap.SnapMemoryStore
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 内建工具集：把应用已有的记忆 / 会话 / 识记 / 多模态能力包装成 Agent 可调用的工具。
 * 所有工具都不修改 UI、不自行弹提示，只返回结构化文本，由运行时统一处理。
 */
object BuiltInTools {

    private val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

    fun all(context: Context): List<AgentTool> {
        val store = AgentStore.get(context)
        val snaps = SnapMemoryStore.get(context)
        return listOf(
            MemorySearch(),
            MemoryList(),
            MemoryGet(),
            MemorySave(),
            SessionSearch(store),
            SnapSearch(snaps),
            ImageAnalyze()
        )
    }

    private fun time(at: Long): String = timeFmt.format(Date(at))

    private fun digest(m: AgentMemory, full: Boolean = false): String = buildString {
        append("记忆 #").append(m.id).append("｜").append(m.title.ifBlank { "未命名" })
        append("｜").append(MemorySections.labelOf(m.category))
        append("｜").append(time(m.updatedAt))
        append("｜来源 ").append(
            when (m.source) {
                "shared" -> "系统分享"
                "agent" -> "Agent"
                "chat" -> "对话"
                else -> "手动"
            }
        )
        if (m.images.isNotEmpty()) append("｜").append(m.images.size).append(" 张图")
        append('\n')
        append(if (full) m.content.take(4000) else m.content.replace('\n', ' ').take(160))
        if (m.links.isNotEmpty()) append("\n链接：").append(m.links.joinToString(" "))
    }

    private class MemorySearch : AgentTool {
        override val spec = ToolSpec(
            "memory_search",
            "按关键词检索已保存的记忆（标题、正文、链接、元信息）",
            "{\"query\":\"关键词\",\"limit\":5}"
        )
        override val requiredArgs = listOf("query")

        override suspend fun run(args: JSONObject, ctx: AgentContext): ToolResult {
            val query = args.optString("query").trim()
            if (query.isBlank()) return ToolResult.error("请提供搜索关键词")
            val limit = args.optInt("limit", 5).coerceIn(1, 10)
            val dao = AppDatabase.get(ctx.appContext).memoryDao()
            // 隐私记忆只能从隐私空间查看，不能被普通 Agent / MCP 读取
            val hits = dao.search(query)
                .filterNot { it.archived || it.privacy }
                .take(limit)
            if (hits.isEmpty()) return ToolResult.ok("没有找到与「$query」相关的记忆。")
            return ToolResult.ok(
                "找到 ${hits.size} 条相关记忆：\n" + hits.joinToString("\n\n") { digest(it) }
            )
        }
    }

    private class MemoryList : AgentTool {
        override val spec = ToolSpec(
            "memory_list",
            "列出最近保存的记忆（用户问“最近记了什么”时使用）",
            "{\"limit\":8}"
        )

        override suspend fun run(args: JSONObject, ctx: AgentContext): ToolResult {
            val limit = args.optInt("limit", 8).coerceIn(1, 20)
            val list = AppDatabase.get(ctx.appContext).memoryDao().allActive()
                .filterNot { it.privacy }
                .take(limit)
            if (list.isEmpty()) return ToolResult.ok("目前还没有任何记忆。")
            return ToolResult.ok(
                "最近 ${list.size} 条记忆：\n" + list.joinToString("\n\n") { digest(it) }
            )
        }
    }

    private class MemoryGet : AgentTool {
        override val spec = ToolSpec(
            "memory_get",
            "按 id 读取一条记忆的完整内容（检索后需要细节时使用）",
            "{\"id\":123}"
        )
        override val requiredArgs = listOf("id")

        override suspend fun run(args: JSONObject, ctx: AgentContext): ToolResult {
            val id = args.optLong("id", 0L)
            val memory = AppDatabase.get(ctx.appContext).memoryDao().byId(id)
                ?: return ToolResult.error("记忆 #$id 不存在或已被删除")
            if (memory.privacy || memory.archived || memory.deletedAt != null) {
                return ToolResult.error("记忆 #$id 不存在或已被删除")
            }
            return ToolResult.ok(digest(memory, full = true))
        }
    }

    private class MemorySave : AgentTool {
        override val spec = ToolSpec(
            "memory_save",
            "把一段内容保存为记忆（可附带一个来源链接）",
            "{\"title\":\"标题\",\"content\":\"正文\",\"link\":\"可选链接\"}"
        )
        override val requiredArgs = listOf("content")

        override suspend fun run(args: JSONObject, ctx: AgentContext): ToolResult {
            val content = args.optString("content").trim()
            if (content.length < 2) return ToolResult.error("内容太短，未保存")
            val title = args.optString("title").trim().ifBlank {
                content.replace('\n', ' ').take(20)
            }.take(60)
            val link = args.optString("link").trim()
            val dao = AppDatabase.get(ctx.appContext).memoryDao()
            if (link.isNotEmpty()) {
                dao.byLink(link)
                    ?.takeIf { !it.privacy && !it.archived && it.deletedAt == null }
                    ?.let {
                        return ToolResult.ok("该链接已保存在记忆 #${it.id}（${it.title}），未重复保存。")
                    }
            }
            val now = System.currentTimeMillis()
            val id = dao.nextId()
            dao.insert(
                MemoryEntity(
                    id = id,
                    title = title,
                    content = content,
                    createdAt = now,
                    updatedAt = now,
                    source = "agent",
                    links = if (link.isEmpty()) emptyList() else listOf(link),
                    category = "note"
                )
            )
            return ToolResult.ok("已保存为记忆 #$id（$title）。")
        }
    }

    private class SessionSearch(private val store: AgentStore) : AgentTool {
        override val spec = ToolSpec(
            "session_search",
            "检索历史对话（标题与消息正文），用于回忆之前聊过的内容",
            "{\"query\":\"关键词\",\"limit\":3}"
        )
        override val requiredArgs = listOf("query")

        override suspend fun run(args: JSONObject, ctx: AgentContext): ToolResult {
            val query = args.optString("query").trim()
            val limit = args.optInt("limit", 3).coerceIn(1, 5)
            val hits = store.searchSessions(query).take(limit)
            if (hits.isEmpty()) return ToolResult.ok("没有找到与「$query」相关的历史对话。")
            val text = hits.joinToString("\n\n") { session ->
                val messages = store.getMessages(session.id)
                    .filter { it.content.contains(query, true) }
                    .take(3)
                    .joinToString("\n") { m ->
                        (if (m.role == "user") "我：" else "拾光：") + m.content.take(300)
                    }
                "对话 #${session.id}｜${session.title}｜${time(session.updatedAt)}\n" +
                    messages.ifBlank { "（命中标题）" }
            }
            return ToolResult.ok("找到 ${hits.size} 段相关对话：\n$text")
        }
    }

    private class SnapSearch(private val snaps: SnapMemoryStore) : AgentTool {
        override val spec = ToolSpec(
            "snap_search",
            "检索截屏识记（屏幕文字、摘要、来源应用）",
            "{\"query\":\"关键词\",\"limit\":5}"
        )
        override val requiredArgs = listOf("query")

        override suspend fun run(args: JSONObject, ctx: AgentContext): ToolResult {
            val query = args.optString("query").trim()
            val limit = args.optInt("limit", 5).coerceIn(1, 10)
            val hits = snaps.search(query, null, null).take(limit)
            if (hits.isEmpty()) return ToolResult.ok("没有找到与「$query」相关的识记。")
            return ToolResult.ok(
                "找到 ${hits.size} 条识记：\n" + hits.joinToString("\n\n") { s ->
                    "识记 #${s.id}｜${s.title.ifBlank { s.screenTitle }}｜${time(s.capturedAt)}" +
                        "｜来源 ${s.sourceLabel.ifBlank { s.sourcePackage }}\n" +
                        (s.summary.ifBlank { s.content }).replace('\n', ' ').take(200)
                }
            )
        }
    }

    /** 多模态图片解读：可针对某条记忆的图片，也可针对本次随目标附上的图片。 */
    private class ImageAnalyze : AgentTool {
        override val spec = ToolSpec(
            "image_analyze",
            "解读图片内容（不传 memory_id 时分析用户本次附上的图片）",
            "{\"question\":\"想了解什么\",\"memory_id\":0}"
        )

        override suspend fun run(args: JSONObject, ctx: AgentContext): ToolResult {
            val memoryId = args.optLong("memory_id", 0L)
            val images = if (memoryId > 0) {
                ctx.store.getMemory(memoryId)?.images
                    ?: return ToolResult.error("记忆 #$memoryId 不存在")
            } else {
                ctx.sharedImages
            }
            if (images.isEmpty()) return ToolResult.error("没有可分析的图片")
            val question = args.optString("question").ifBlank { "这张图片讲了什么？请提炼关键信息。" }
            val result = AiAgent.complete(
                context = ctx.appContext,
                messages = listOf(
                    AiAgent.ChatMessage("user", question, images.take(4))
                ),
                systemPrompt = "你是图片内容分析助手，用中文简洁、有条理地描述图片中的关键信息。",
                maxTokens = 1200
            )
            return when (result) {
                is AiAgent.AiResult.Success -> ToolResult.ok(
                    (if (memoryId > 0) "记忆 #$memoryId 的图片解读：\n" else "图片解读：\n") + result.text
                )
                is AiAgent.AiResult.Failure -> ToolResult.error("图片解读失败：${result.reason}")
            }
        }
    }
}
