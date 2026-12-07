package com.mt.pronto.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable

/**
 * 导航骨架。
 *
 * 骨架阶段只注册唯一的 [Route.Home] 目的地，并把现有的 MainShell 作为它的内容
 * 原样嵌入。这样做的代价是当前没有真正的多页面导航，好处是：
 * - MainActivity 里现成的浮层状态机、BackHandler 链与深链逻辑零改动；
 * - 单目的地时 Navigation 不会消费系统返回，返回行为完全交给现有 BackHandler。
 *
 * 后续迁移可按"主页 tab → 浮层子页"的顺序，把浮层逐个提升为真正的 destination，
 * 每提升一个就在这里增加一个 composable<Route.X>。
 */
@Composable
fun ProntoNavHost(
    navController: NavHostController,
    home: @Composable () -> Unit,
) {
    NavHost(
        navController = navController,
        startDestination = Route.Home,
    ) {
        composable<Route.Home> { home() }
    }
}
