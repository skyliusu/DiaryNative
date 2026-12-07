package com.mt.pronto.data.db

import androidx.compose.ui.graphics.Color

/**
 * 记忆分类模型：与视频版记忆助手对齐。
 *
 * 结构：三个分组（生活 / 工作 / 随手记），分组下挂具体分类，
 * 每个分类带一个固定彩色圆点（列表 / 选择器共用）。
 */
data class MemoryCategory(
    /** 持久化 id（memories.category 列存该值）。 */
    val id: String,
    val label: String,
    /** 圆点颜色。 */
    val color: Color
)

/** 记忆分组（筛选项）：全部 / 生活 / 工作 / 随手记。 */
data class MemorySection(
    /** 持久化 / 检索用 id；「全部」用空串表示不过滤。 */
    val id: String,
    val label: String,
    val categories: List<MemoryCategory>
)

object MemorySections {

    /** 生日分类 id：选中它时编辑页显示生日选择器。 */
    const val BIRTHDAY_ID = "birthday"


    val LIFE = MemorySection(
        id = "life",
        label = "生活",
        categories = listOf(
            MemoryCategory("account", "账号", Color(0xFF6366F1)),
            MemoryCategory("meal", "取餐", Color(0xFFFF7043)),
            MemoryCategory("parcel", "快递", Color(0xFF42A5F5)),
            MemoryCategory("card", "卡证", Color(0xFF8D6E63)),
            MemoryCategory("ticket", "票券", Color(0xFFAB47BC)),
            MemoryCategory("queue", "排队", Color(0xFF26C6DA)),
            MemoryCategory("appointment", "预约", Color(0xFFEC407A)),
            MemoryCategory(BIRTHDAY_ID, "生日", Color(0xFFFF6F91))
        )
    )

    val WORK = MemorySection(
        id = "work",
        label = "工作",
        categories = listOf(
            MemoryCategory("todo", "待办", Color(0xFF66BB6A)),
            MemoryCategory("schedule", "日程", Color(0xFF4C8DFF))
        )
    )

    val NOTE = MemorySection(
        id = "note",
        label = "随手记",
        categories = listOf(
            MemoryCategory("note", "随手记", Color(0xFFFFC107))
        )
    )

    /** 筛选栏顺序：全部 / 生活 / 工作 / 随手记。 */
    val all: List<MemorySection> = listOf(LIFE, WORK, NOTE)

    private val categoryIndex: Map<String, MemoryCategory> =
        all.flatMap { it.categories }.associateBy { it.id }

    private val sectionIndex: Map<String, MemorySection> =
        all.associateBy { it.id }

    /** 默认分类：随手记。 */
    val defaultCategory: MemoryCategory = NOTE.categories.first()

    fun categoryById(id: String): MemoryCategory? = categoryIndex[id]

    fun sectionById(id: String): MemorySection? = sectionIndex[id]

    /** 分类所属分组 id（未知分类回落到随手记分组）。 */
    fun sectionIdOfCategory(categoryId: String): String =
        all.firstOrNull { section -> section.categories.any { it.id == categoryId } }?.id
            ?: NOTE.id

    /** 分类展示名（未知 id 原样返回）。 */
    fun labelOf(categoryId: String): String =
        categoryById(categoryId)?.label ?: categoryId

    /** 分类圆点颜色（未知 id 用强调蓝）。 */
    fun colorOf(categoryId: String): Color =
        categoryById(categoryId)?.color ?: Color(0xFF4C8DFF)
}
