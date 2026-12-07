package com.mt.pronto.aiframework.tools

import com.mt.pronto.data.db.MemoryEntity
import com.mt.pronto.data.repository.MemoryRepository

/** 外部 Agent（MCP / 第三方）读写记忆的唯一业务面；隐私规则在此统一强制。 */
interface AppFunctions {
    data class MemorySnapshot(
        val id: Long, val title: String, val content: String,
        val category: String, val updatedAt: Long, val links: List<String>
    )

    suspend fun search(query: String, limit: Int = 5): List<MemorySnapshot>

    suspend fun list(limit: Int = 8): List<MemorySnapshot>

    suspend fun get(id: Long): MemorySnapshot?

    /** 外部写入统一打 source="agent"，且永远不写 privacy/archived 字段。 */
    suspend fun save(content: String, title: String? = null, link: String? = null): Long
}

/** 工厂：把仓储包装成外部 Agent 可用的唯一业务面。 */
fun AppFunctions(repo: MemoryRepository): AppFunctions = MemoryAppFunctions(repo)

internal class MemoryAppFunctions(private val repo: MemoryRepository) : AppFunctions {
    /** 隐私 / 归档 / 回收站中的记忆一律不对外部暴露。 */
    private fun visible(m: MemoryEntity) = !m.privacy && !m.archived && m.deletedAt == null

    private fun snapshot(m: MemoryEntity) = AppFunctions.MemorySnapshot(
        m.id, m.title, m.content, m.category, m.updatedAt, m.links
    )

    override suspend fun search(query: String, limit: Int) =
        repo.search(query).filter(::visible).take(limit.coerceIn(1, 10)).map(::snapshot)

    override suspend fun list(limit: Int) =
        repo.allActive().filter(::visible).take(limit.coerceIn(1, 20)).map(::snapshot)

    override suspend fun get(id: Long) = repo.byId(id)?.takeIf(::visible)?.let(::snapshot)

    override suspend fun save(content: String, title: String?, link: String?): Long {
        require(content.isNotBlank()) { "content 不能为空" }
        val id = repo.nextId()
        repo.save(MemoryEntity(
            id = id,
            title = title?.takeIf { it.isNotBlank() } ?: content.take(24),
            content = content,
            links = listOfNotNull(link?.takeIf { it.isNotBlank() }),
            source = "agent"
        ))
        return id
    }
}
