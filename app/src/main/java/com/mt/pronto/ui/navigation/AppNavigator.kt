package com.mt.pronto.ui.navigation

import androidx.navigation.NavHostController

/**
 * 导航动作的门面。
 *
 * 骨架阶段先提供 remember 帮助函数与统一的 navigate 扩展，
 * 后续 ViewModel 通过 Channel<NavigationEffect> 发送意图，由宿主收集后调用此处。
 */
object AppNavigator {
    fun navigate(navController: NavHostController, route: Route) {
        navController.navigate(route) {
            // 单任务宿主：避免把同一个目的地重复压栈。
            launchSingleTop = true
        }
    }

    fun navigateAndClear(navController: NavHostController, route: Route) {
        navController.navigate(route) {
            popUpTo(navController.graph.startDestinationId) { inclusive = true }
            launchSingleTop = true
        }
    }
}
