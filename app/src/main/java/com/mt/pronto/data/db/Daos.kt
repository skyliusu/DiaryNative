package com.mt.pronto.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** 增量同步用的轻量行状态（Room 直接把这三列映射过来，不含正文）。 */
data class MemorySyncState(
    val id: Long,
    val updatedAt: Long,
    val deletedAt: Long?,
)

@Dao
interface MemoryDao {

    @Query("SELECT * FROM memories WHERE deletedAt IS NULL ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories WHERE deletedAt IS NULL ORDER BY updatedAt DESC")
    suspend fun all(): List<MemoryEntity>

    @Query("SELECT * FROM memories WHERE id = :id AND deletedAt IS NULL")
    suspend fun byId(id: Long): MemoryEntity?

    /** 详情页实时观察单条记忆（编辑 / 实时 / 隐私 / 提醒变更后自动刷新）。 */
    @Query("SELECT * FROM memories WHERE id = :id AND deletedAt IS NULL")
    fun observeById(id: Long): Flow<MemoryEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(memory: MemoryEntity)

    @Update
    suspend fun update(memory: MemoryEntity)

    @Query("DELETE FROM memories WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM memories")
    suspend fun clear()

    @Query(
        "SELECT * FROM memories WHERE deletedAt IS NULL AND (title LIKE '%' || :kw || '%' " +
            "OR content LIKE '%' || :kw || '%' " +
            "OR tags LIKE '%' || :kw || '%' " +
            "OR imageLabels LIKE '%' || :kw || '%') ORDER BY updatedAt DESC"
    )
    suspend fun search(kw: String): List<MemoryEntity>

    /** 按图片内容指纹查重：hashes 以 JSON 数组存储，用 LIKE 精确包含匹配。 */
    @Query("SELECT * FROM memories WHERE deletedAt IS NULL AND imageHashes LIKE '%\"' || :hash || '\"%' LIMIT 1")
    suspend fun byImageHash(hash: String): MemoryEntity?

    @Query("SELECT * FROM memories WHERE deletedAt IS NULL AND links LIKE '%\"' || :link || '\"%' LIMIT 1")
    suspend fun byLink(link: String): MemoryEntity?

    @Query("SELECT COUNT(*) FROM memories WHERE deletedAt IS NULL")
    suspend fun count(): Int

    @Query("SELECT * FROM memories WHERE deletedAt IS NULL ORDER BY updatedAt ASC LIMIT :limit")
    suspend fun oldest(limit: Int): List<MemoryEntity>

    @Query("SELECT COALESCE(MAX(id), 0) + 1 FROM memories")
    suspend fun nextId(): Long

    // ── P2-2 增量同步（给 app-rs 的 Rust 笔记载体）──

    /**
     * 增量窗口内变化的未删除行。
     *
     * 只取 `deletedAt IS NULL`：软删/恢复都不改 updatedAt（见 [softDelete]/[restore]），
     * 所以删除类变化靠 [syncStates] 的「行不存在」体现，而不是靠时间戳。
     */
    @Query("SELECT * FROM memories WHERE deletedAt IS NULL AND updatedAt >= :since ORDER BY updatedAt DESC")
    suspend fun changedSince(since: Long): List<MemoryEntity>

    /**
     * 未删除行的轻量状态（不含正文，5000 条约 100 KB）。
     *
     * Rust 侧拿它做三件事：对齐恢复、发现被永久删除的行、核对条数。
     */
    @Query("SELECT id, updatedAt, deletedAt FROM memories WHERE deletedAt IS NULL")
    suspend fun syncStates(): List<MemorySyncState>

    // ── 记忆助手（视频版改造新增）──

    /** 未归档记忆（记忆页默认视图）。 */
    @Query("SELECT * FROM memories WHERE archived = 0 AND deletedAt IS NULL ORDER BY updatedAt DESC")
    fun observeActive(): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories WHERE archived = 0 AND deletedAt IS NULL ORDER BY updatedAt DESC")
    suspend fun allActive(): List<MemoryEntity>

    /** 已归档记忆。 */
    @Query("SELECT * FROM memories WHERE archived = 1 AND deletedAt IS NULL ORDER BY updatedAt DESC")
    fun observeArchived(): Flow<List<MemoryEntity>>

    /** 有提醒时间的未归档记忆（提醒事项页）。 */
    @Query("SELECT * FROM memories WHERE reminderAt > 0 AND archived = 0 AND deletedAt IS NULL ORDER BY reminderAt ASC")
    fun observeReminders(): Flow<List<MemoryEntity>>

    @Query("UPDATE memories SET archived = :archived, updatedAt = :now WHERE id = :id")
    suspend fun setArchived(id: Long, archived: Boolean, now: Long)

    @Query("UPDATE memories SET archived = 1, updatedAt = :now")
    suspend fun archiveAll(now: Long)

    @Query("UPDATE memories SET reminderAt = :reminderAt, reminderLeadMin = 0, reminderRepeat = 0, updatedAt = :now WHERE id = :id")
    suspend fun setReminder(id: Long, reminderAt: Long, now: Long)

    /** 循环提醒触发后，把目标时刻推进到下一次，并保留提前量与重复规则。 */
    @Query("UPDATE memories SET reminderAt = :reminderAt, reminderLeadMin = :leadMin, reminderRepeat = :repeat, updatedAt = :now WHERE id = :id")
    suspend fun setReminderSchedule(id: Long, reminderAt: Long, leadMin: Int, repeat: Int, now: Long)

    @Query("UPDATE memories SET groupId = :groupId, updatedAt = :now WHERE id = :id")
    suspend fun setGroup(id: Long, groupId: Long, now: Long)

    @Query("UPDATE memories SET privacy = :privacy, updatedAt = :now WHERE id = :id")
    suspend fun setPrivacy(id: Long, privacy: Boolean, now: Long)

    @Query("UPDATE memories SET tags = :tags, updatedAt = :now WHERE id = :id")
    suspend fun setTags(id: Long, tags: String, now: Long)

    @Query("UPDATE memories SET imageLabels = :labels, updatedAt = :now WHERE id = :id")
    suspend fun setImageLabels(id: Long, labels: String, now: Long)

    @Query("UPDATE memories SET realtime = :realtime, updatedAt = :now WHERE id = :id")
    suspend fun setRealtime(id: Long, realtime: Boolean, now: Long)

    @Query("SELECT COUNT(*) FROM memories WHERE groupId = :groupId AND deletedAt IS NULL")
    suspend fun countInGroup(groupId: Long): Int

    /** 清空已归档记忆（首页右上菜单 → 已归档记忆 → 清空已归档）。 */
    @Query("DELETE FROM memories WHERE archived = 1 AND deletedAt IS NULL")
    suspend fun deleteArchived()

    // ── 回收站（软删除）──

    @Query("SELECT * FROM memories WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC")
    fun observeTrash(): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories WHERE deletedAt IS NOT NULL AND deletedAt < :cutoff")
    suspend fun trashOlderThan(cutoff: Long): List<MemoryEntity>

    // 软删除 / 恢复都不改 updatedAt：保留记忆自己的时间，恢复后不会跳到「现在」
    @Query("UPDATE memories SET deletedAt = :now WHERE id = :id AND deletedAt IS NULL")
    suspend fun softDelete(id: Long, now: Long)

    @Query("UPDATE memories SET deletedAt = NULL WHERE id = :id AND deletedAt IS NOT NULL")
    suspend fun restore(id: Long)
}

@Dao
interface GroupDao {

    @Query("SELECT * FROM memory_groups ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<GroupEntity>>

    @Query("SELECT * FROM memory_groups ORDER BY createdAt ASC")
    suspend fun all(): List<GroupEntity>

    @Query("SELECT * FROM memory_groups WHERE id = :id")
    suspend fun byId(id: Long): GroupEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(group: GroupEntity)

    @Update
    suspend fun update(group: GroupEntity)

    @Query("DELETE FROM memory_groups WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT COUNT(*) FROM memory_groups")
    suspend fun count(): Int

    @Query("SELECT COALESCE(MAX(id), 0) + 1 FROM memory_groups")
    suspend fun nextId(): Long
}

@Dao
interface SessionDao {

    @Query("SELECT * FROM sessions ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<SessionEntity>>

    @Query("SELECT * FROM sessions ORDER BY updatedAt DESC")
    suspend fun all(): List<SessionEntity>

    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun byId(id: Long): SessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(session: SessionEntity)

    @Update
    suspend fun update(session: SessionEntity)

    @Query("DELETE FROM sessions WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM sessions WHERE title LIKE '%' || :kw || '%' ORDER BY updatedAt DESC")
    suspend fun searchByTitle(kw: String): List<SessionEntity>

    @Query("SELECT * FROM sessions WHERE id IN (:ids) ORDER BY updatedAt DESC")
    suspend fun byIds(ids: List<Long>): List<SessionEntity>

    @Query("SELECT COUNT(*) FROM sessions")
    suspend fun count(): Int

    @Query("SELECT COALESCE(MAX(id), 0) + 1 FROM sessions")
    suspend fun nextId(): Long
}

@Dao
interface MessageDao {

    @Query("SELECT * FROM messages WHERE sessionId = :sessionId ORDER BY sortOrder ASC, id ASC")
    suspend fun ofSession(sessionId: Long): List<MessageEntity>

    @Query("SELECT COUNT(*) FROM messages WHERE sessionId = :sessionId")
    suspend fun countOf(sessionId: Long): Int

    /** 会话的最后一条消息（列表页只取摘要，避免整段载入）。 */
    @Query("SELECT * FROM messages WHERE sessionId = :sessionId ORDER BY sortOrder DESC, id DESC LIMIT 1")
    suspend fun lastOf(sessionId: Long): MessageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(message: MessageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(messages: List<MessageEntity>)

    @Query("DELETE FROM messages WHERE sessionId = :sessionId")
    suspend fun deleteOf(sessionId: Long)

    @Query("SELECT DISTINCT sessionId FROM messages WHERE content LIKE '%' || :kw || '%'")
    suspend fun sessionIdsMatching(kw: String): List<Long>

    @Query("DELETE FROM messages")
    suspend fun clear()
}

@Dao
interface SnapDao {

    @Query("SELECT * FROM snaps ORDER BY capturedAt DESC")
    fun observeAll(): Flow<List<SnapEntity>>

    @Query("SELECT * FROM snaps ORDER BY capturedAt DESC")
    suspend fun all(): List<SnapEntity>

    @Query("SELECT * FROM snaps WHERE id = :id")
    suspend fun byId(id: Long): SnapEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(snap: SnapEntity)

    @Update
    suspend fun update(snap: SnapEntity)

    @Query("DELETE FROM snaps WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM snaps")
    suspend fun clear()

    @Query(
        "SELECT * FROM snaps WHERE title LIKE '%' || :kw || '%' " +
            "OR content LIKE '%' || :kw || '%' OR summary LIKE '%' || :kw || '%' " +
            "OR screenTitle LIKE '%' || :kw || '%' OR sourceLabel LIKE '%' || :kw || '%' " +
            "OR tags LIKE '%' || :kw || '%' ORDER BY capturedAt DESC"
    )
    suspend fun search(kw: String): List<SnapEntity>

    @Query("SELECT * FROM snaps WHERE category = :category ORDER BY capturedAt DESC")
    suspend fun byCategory(category: String): List<SnapEntity>

    @Query("SELECT * FROM snaps WHERE tags LIKE '%\"' || :tag || '\"%' ORDER BY capturedAt DESC")
    suspend fun byTag(tag: String): List<SnapEntity>

    @Query("SELECT COUNT(*) FROM snaps")
    suspend fun count(): Int

    @Query("SELECT * FROM snaps ORDER BY capturedAt ASC LIMIT :limit")
    suspend fun oldest(limit: Int): List<SnapEntity>

    @Query("SELECT COALESCE(MAX(id), 0) + 1 FROM snaps")
    suspend fun nextId(): Long

    @Query("SELECT DISTINCT sourcePackage, sourceLabel FROM snaps ORDER BY capturedAt DESC LIMIT :limit")
    suspend fun recentSources(limit: Int): List<SourceRow>
}

/** 来源聚合行（DISTINCT 查询需要具名返回结构）。 */
data class SourceRow(
    val sourcePackage: String,
    val sourceLabel: String
)
