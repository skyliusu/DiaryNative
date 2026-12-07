package com.mt.pronto.ui.navigation

import kotlinx.serialization.Serializable

/**
 * 类型安全的导航目的地。
 *
 * 骨架阶段仅启用 [Home]，其余目的地为后续逐页迁移预留：
 * 现有 MainShell 内部的浮层状态机、BackHandler 链与深链原封保留，
 * 后续可按"主页 tab → 浮层子页"的顺序把它们逐步提升为真正的 destination。
 */
@Serializable
sealed interface Route {

    @Serializable
    data object Home : Route

    @Serializable
    data class Detail(val id: Long) : Route

    @Serializable
    data object Chat : Route

    @Serializable
    data object Search : Route

    @Serializable
    data object Timeline : Route

    @Serializable
    data object Trash : Route

    @Serializable
    data object Privacy : Route

    @Serializable
    data class Settings(val page: String = "root") : Route
}
