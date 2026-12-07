package com.mt.pronto.data.db

import android.os.Parcelable
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import com.mt.pronto.snap.SnapCategory
import com.mt.pronto.snap.SnapElement
import kotlinx.parcelize.Parcelize
import org.json.JSONArray
import org.json.JSONObject

/**
 * Room 数据模型：与澎湃记的 `OrderEntity` 一样，实体即领域模型，
 * 避免「Entity ↔ Domain」双份模型带来的映射成本。
 */

@Parcelize
@kotlinx.serialization.Serializable
@Entity(tableName = "memories", indices = [Index("updatedAt"), Index("source")])
@TypeConverters(Converters::class)
data class MemoryEntity(
    @PrimaryKey(autoGenerate = false) val id: Long = 0L,
    val title: String = "",
    val content: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    /** 已归档图片的绝对路径（JSON 数组存储）。 */
    val images: List<String> = emptyList(),
    /** manual / chat / shared / agent */
    val source: String = "manual",
    val thumbnailPath: String? = null,
    /** 图片内容 SHA-256，用于分享去重。 */
    val imageHashes: List<String> = emptyList(),
    /** 来源链接，用于链接去重与检索。 */
    val links: List<String> = emptyList(),
    /** 分类 id（MemoryCategories），列带默认值以便 1→2 迁移对齐 schema。 */
    @ColumnInfo(defaultValue = "note") val category: String = "note",
    /** 所属分组 id，0 = 未分组。 */
    @ColumnInfo(defaultValue = "0") val groupId: Long = 0L,
    /** 提醒时间（epoch ms），0 = 无提醒。循环提醒时存的是「下一次」目标时刻。 */
    @ColumnInfo(defaultValue = "0") val reminderAt: Long = 0L,
    /** 提前提醒分钟数：到点前 N 分钟触发（0 = 准时）。 */
    @ColumnInfo(defaultValue = "0") val reminderLeadMin: Int = 0,
    /**
     * 重复规则：0 不重复 / 1 每天 / 2 每周 / 3 每月 / 4 每年 /
     * >=10 为自定义「每 (值-10) 天」。
     */
    @ColumnInfo(defaultValue = "0") val reminderRepeat: Int = 0,
    /** 实时动态。 */
    @ColumnInfo(defaultValue = "0") val realtime: Boolean = false,
    /** 隐私记忆：开启后仅在该记忆解锁可见，主页列表默认隐藏。 */
    @ColumnInfo(defaultValue = "0") val privacy: Boolean = false,
    /** 已归档。 */
    @ColumnInfo(defaultValue = "0") val archived: Boolean = false,
    /** 移入回收站的时间（epoch ms）；null = 未删除。30 天后自动清理。 */
    val deletedAt: Long? = null,
    /**
     * 标签：`人物:张三` / `地点:上海` / 普通标签 `旅行`。
     * 人物与地点用于关系图谱，普通标签用于全局搜索筛选。
     */
    @ColumnInfo(defaultValue = "[]") val tags: List<String> = emptyList(),
    /** 图片内容索引（AI 生成的短关键词），用于「以图搜记忆」。 */
    @ColumnInfo(defaultValue = "[]") val imageLabels: List<String> = emptyList(),
    /** 生日：BirthdayUtils 编码串，空 = 无。 */
    @ColumnInfo(defaultValue = "''") val birthday: String = ""
) : Parcelable {
    /** 是否设置了提醒。 */
    val hasReminder: Boolean get() = reminderAt > 0L
}

/** 分组（记忆的组织容器，对应视频版「分组」页）。 */
@Parcelize
@kotlinx.serialization.Serializable
@Entity(tableName = "memory_groups", indices = [Index("createdAt")])
data class GroupEntity(
    @PrimaryKey(autoGenerate = false) val id: Long = 0L,
    val name: String = "",
    val createdAt: Long = System.currentTimeMillis()
) : Parcelable

@Entity(tableName = "sessions", indices = [Index("updatedAt")])
data class SessionEntity(
    @PrimaryKey(autoGenerate = false) val id: Long = 0L,
    val title: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "messages", indices = [Index("sessionId"), Index("sortOrder")])
@TypeConverters(Converters::class)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sessionId: Long = 0L,
    val role: String = "user",
    val content: String = "",
    val sortOrder: Int = 0,
    val images: List<String> = emptyList(),
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "snaps", indices = [Index("capturedAt"), Index("category")])
@TypeConverters(Converters::class)
data class SnapEntity(
    @PrimaryKey(autoGenerate = false) val id: Long = 0L,
    val title: String = "",
    val summary: String = "",
    val content: String = "",
    val category: SnapCategory = SnapCategory.OTHER,
    val tags: List<String> = emptyList(),
    val sourcePackage: String = "",
    val sourceLabel: String = "",
    val screenTitle: String = "",
    val capturedAt: Long = System.currentTimeMillis(),
    val imagePath: String? = null,
    val elements: List<SnapElement> = emptyList(),
    val trigger: String = "manual"
)

/** List<String> / List<SnapElement> 与 JSON 字符串互转。 */
class Converters {

    @TypeConverter
    fun fromStringList(value: List<String>?): String =
        JSONArray().apply { value?.forEach { put(it) } }.toString()

    @TypeConverter
    fun toStringList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val out = mutableListOf<String>()
            for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { out.add(it) }
            out
        }.getOrDefault(emptyList())
    }

    @TypeConverter
    fun fromElements(value: List<SnapElement>?): String =
        JSONArray().apply {
            value?.forEach { e ->
                put(
                    JSONObject().apply {
                        put("text", e.text)
                        put("type", e.type)
                        put("clickable", e.clickable)
                        put("bounds", e.bounds)
                    }
                )
            }
        }.toString()

    @TypeConverter
    fun toElements(raw: String?): List<SnapElement> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val out = mutableListOf<SnapElement>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    SnapElement(
                        text = o.optString("text"),
                        type = o.optString("type"),
                        clickable = o.optBoolean("clickable"),
                        bounds = o.optString("bounds")
                    )
                )
            }
            out
        }.getOrDefault(emptyList())
    }
}
