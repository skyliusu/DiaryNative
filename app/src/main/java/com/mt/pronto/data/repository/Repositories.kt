package com.mt.pronto.data.repository

import com.mt.pronto.data.db.GroupDao
import com.mt.pronto.data.db.GroupEntity
import com.mt.pronto.data.db.MemoryDao
import com.mt.pronto.data.db.MemoryEntity
import com.mt.pronto.data.db.MessageDao
import com.mt.pronto.data.db.MessageEntity
import com.mt.pronto.data.db.SessionDao
import com.mt.pronto.data.db.SessionEntity
import com.mt.pronto.data.db.SnapDao
import com.mt.pronto.data.db.SnapEntity
import kotlinx.coroutines.flow.Flow

/**
 * 记忆仓储：ViewModel / Agent 工具唯一的数据入口（对应澎湃记 OrderRepository）。
 * 读写均为 suspend；需要同步结果的旧门面用 `runBlocking(Dispatchers.IO)` 包裹。
 */
class MemoryRepository(private val dao: MemoryDao) {

    fun observeAll(): Flow<List<MemoryEntity>> = dao.observeAll()

    /** 未归档记忆（记忆页默认视图）。 */
    fun observeActive(): Flow<List<MemoryEntity>> = dao.observeActive()

    /** 已归档记忆。 */
    fun observeArchived(): Flow<List<MemoryEntity>> = dao.observeArchived()

    /** 提醒事项：有提醒时间的未归档记忆，按提醒时间升序。 */
    fun observeReminders(): Flow<List<MemoryEntity>> = dao.observeReminders()

    suspend fun all(): List<MemoryEntity> = dao.all()

    suspend fun byId(id: Long): MemoryEntity? = dao.byId(id)

    /** 详情页观察单条记忆。 */
    fun observeById(id: Long): Flow<MemoryEntity?> = dao.observeById(id)

    suspend fun nextId(): Long = dao.nextId()

    suspend fun save(memory: MemoryEntity) = dao.insert(memory)

    suspend fun update(id: Long, title: String, content: String) {
        val current = dao.byId(id) ?: return
        dao.update(current.copy(title = title, content = content, updatedAt = System.currentTimeMillis()))
    }

    suspend fun delete(id: Long) = dao.delete(id)

    // ── 回收站 ──

    /** 回收站列表（含隐私记忆；UI 负责按隐私状态遮罩）。 */
    fun observeTrash(): Flow<List<MemoryEntity>> = dao.observeTrash()

    /** 软删除：只清提醒、打删除时间，图片与数据保留 30 天。 */
    suspend fun softDelete(id: Long) {
        dao.softDelete(id, System.currentTimeMillis())
    }

    /** 从回收站恢复；返回恢复后的记忆供重排提醒。 */
    suspend fun restore(id: Long): MemoryEntity? {
        dao.restore(id)
        return dao.byId(id)
    }

    /** 超过保留期的回收站条目。 */
    suspend fun trashOlderThan(cutoff: Long): List<MemoryEntity> = dao.trashOlderThan(cutoff)

    suspend fun search(keyword: String): List<MemoryEntity> =
        if (keyword.isBlank()) dao.all() else dao.search(keyword.trim())

    suspend fun byImageHash(hash: String): MemoryEntity? = dao.byImageHash(hash)

    suspend fun byLink(link: String): MemoryEntity? = dao.byLink(link)

    suspend fun count(): Int = dao.count()

    suspend fun oldest(limit: Int): List<MemoryEntity> = dao.oldest(limit)

    // ── 记忆助手（视频版改造新增）──

    /** 新增 / 覆盖保存（含分类、图片、提醒、实时动态等完整字段）。 */
    suspend fun saveFull(memory: MemoryEntity) = dao.insert(memory)

    suspend fun setArchived(id: Long, archived: Boolean) {
        dao.setArchived(id, archived, System.currentTimeMillis())
    }

    /** 「全选 → 已归档记忆」菜单：归档全部未归档记忆。 */
    suspend fun archiveAll() {
        dao.archiveAll(System.currentTimeMillis())
    }

    suspend fun setReminder(id: Long, reminderAt: Long) {
        dao.setReminder(id, reminderAt, System.currentTimeMillis())
    }

    /** 详情页：保存完整提醒规则（时刻 + 提前量 + 重复）。 */
    suspend fun setReminderSchedule(id: Long, reminderAt: Long, leadMin: Int, repeat: Int) {
        dao.setReminderSchedule(id, reminderAt, leadMin, repeat, System.currentTimeMillis())
    }

    /** 详情页：实时动态 / 隐私记忆单字段切换。 */
    suspend fun setRealtime(id: Long, realtime: Boolean) {
        dao.setRealtime(id, realtime, System.currentTimeMillis())
    }

    suspend fun setPrivacy(id: Long, privacy: Boolean) {
        dao.setPrivacy(id, privacy, System.currentTimeMillis())
    }

    suspend fun setTags(id: Long, tags: List<String>) {
        dao.setTags(id, listJson(tags), System.currentTimeMillis())
    }

    suspend fun setImageLabels(id: Long, labels: List<String>) {
        dao.setImageLabels(id, listJson(labels), System.currentTimeMillis())
    }

    private fun listJson(list: List<String>): String =
        org.json.JSONArray().apply { list.forEach { put(it) } }.toString()

    suspend fun setGroup(id: Long, groupId: Long) {
        dao.setGroup(id, groupId, System.currentTimeMillis())
    }

    suspend fun allActive(): List<MemoryEntity> = dao.allActive()
}

/** 会话 + 消息仓储（消息归属于会话，删除会话时级联清理）。 */
class SessionRepository(
    private val sessionDao: SessionDao,
    private val messageDao: MessageDao
) {

    fun observeAll(): Flow<List<SessionEntity>> = sessionDao.observeAll()

    suspend fun all(): List<SessionEntity> = sessionDao.all()

    suspend fun byId(id: Long): SessionEntity? = sessionDao.byId(id)

    suspend fun nextId(): Long = sessionDao.nextId()

    suspend fun create(title: String, now: Long = System.currentTimeMillis()): Long {
        val id = sessionDao.nextId()
        sessionDao.insert(
            SessionEntity(id = id, title = title, createdAt = now, updatedAt = now)
        )
        return id
    }

    suspend fun appendMessage(
        sessionId: Long,
        role: String,
        content: String,
        sortOrder: Int,
        images: List<String> = emptyList()
    ) {
        messageDao.insert(
            MessageEntity(
                sessionId = sessionId,
                role = role,
                content = content,
                sortOrder = sortOrder,
                images = images
            )
        )
        sessionDao.byId(sessionId)?.let {
            sessionDao.update(it.copy(updatedAt = System.currentTimeMillis()))
        }
    }

    suspend fun messages(sessionId: Long): List<MessageEntity> = messageDao.ofSession(sessionId)

    suspend fun messageCount(sessionId: Long): Int = messageDao.countOf(sessionId)

    /** 最后一条消息，供历史列表展示摘要。 */
    suspend fun lastMessage(sessionId: Long): MessageEntity? = messageDao.lastOf(sessionId)

    suspend fun rename(sessionId: Long, title: String) {
        sessionDao.byId(sessionId)?.let {
            sessionDao.update(it.copy(title = title, updatedAt = System.currentTimeMillis()))
        }
    }

    suspend fun delete(sessionId: Long) {
        messageDao.deleteOf(sessionId)
        sessionDao.delete(sessionId)
    }

    /** 跨类型搜索：标题命中，或任意一条消息正文命中。 */
    suspend fun search(keyword: String): List<SessionEntity> {
        val kw = keyword.trim()
        if (kw.isEmpty()) return sessionDao.all()
        val byTitle = sessionDao.searchByTitle(kw)
        val ids = messageDao.sessionIdsMatching(kw)
        val byContent = if (ids.isEmpty()) emptyList() else sessionDao.byIds(ids)
        return (byTitle + byContent).distinctBy { it.id }.sortedByDescending { it.updatedAt }
    }

    suspend fun count(): Int = sessionDao.count()
}

/** 识记仓储。 */
class SnapRepository(private val dao: SnapDao) {

    fun observeAll(): Flow<List<SnapEntity>> = dao.observeAll()

    suspend fun all(): List<SnapEntity> = dao.all()

    suspend fun byId(id: Long): SnapEntity? = dao.byId(id)

    suspend fun nextId(): Long = dao.nextId()

    suspend fun save(snap: SnapEntity): Long {
        val id = if (snap.id > 0) snap.id else dao.nextId()
        dao.insert(snap.copy(id = id))
        return id
    }

    suspend fun update(snap: SnapEntity) = dao.update(snap)

    suspend fun delete(id: Long) = dao.delete(id)

    suspend fun clear() = dao.clear()

    suspend fun count(): Int = dao.count()

    /** 关键词 + 分类 + 标签三项过滤，全部为空时返回全部。 */
    suspend fun search(
        keyword: String,
        category: String?,
        tag: String?
    ): List<SnapEntity> {
        val kw = keyword.trim()
        val base = when {
            !tag.isNullOrBlank() -> dao.byTag(tag)
            !category.isNullOrBlank() -> dao.byCategory(category)
            kw.isNotEmpty() -> dao.search(kw)
            else -> dao.all()
        }
        return base.filter { snap ->
            (category.isNullOrBlank() || snap.category.name == category) &&
                (tag.isNullOrBlank() || tag in snap.tags) &&
                (kw.isEmpty() || matches(snap, kw))
        }
    }

    suspend fun recentSources(limit: Int): List<Pair<String, String>> =
        dao.recentSources(limit).map { it.sourcePackage to it.sourceLabel }

    suspend fun tagCounts(): List<Pair<String, Int>> =
        dao.all().flatMap { it.tags }.groupingBy { it }.eachCount().toList()
            .sortedByDescending { it.second }

    suspend fun oldest(limit: Int): List<SnapEntity> = dao.oldest(limit)

    private fun matches(snap: SnapEntity, kw: String): Boolean =
        snap.title.contains(kw, true) ||
            snap.content.contains(kw, true) ||
            snap.summary.contains(kw, true) ||
            snap.screenTitle.contains(kw, true) ||
            snap.sourceLabel.contains(kw, true) ||
            snap.tags.any { it.contains(kw, true) }
}

/**
 * 分组仓储：分组 CRUD 与组内计数。
 */
class GroupRepository(private val groupDao: GroupDao, private val memoryDao: MemoryDao) {

    fun observeAll(): Flow<List<GroupEntity>> = groupDao.observeAll()

    suspend fun all(): List<GroupEntity> = groupDao.all()

    suspend fun byId(id: Long): GroupEntity? = groupDao.byId(id)

    suspend fun create(name: String): GroupEntity {
        val now = System.currentTimeMillis()
        val group = GroupEntity(id = groupDao.nextId(), name = name.trim(), createdAt = now)
        groupDao.insert(group)
        return group
    }

    suspend fun rename(id: Long, name: String) {
        groupDao.byId(id)?.let { groupDao.update(it.copy(name = name.trim())) }
    }

    suspend fun delete(id: Long) {
        // 组内记忆回落到「未分组」再删除分组，避免悬挂引用。
        memoryDao.setGroup(id, 0L, System.currentTimeMillis())
        groupDao.delete(id)
    }

    suspend fun count(): Int = groupDao.count()

    /** 组内记忆数。 */
    suspend fun memoryCount(groupId: Long): Int = memoryDao.countInGroup(groupId)
}
