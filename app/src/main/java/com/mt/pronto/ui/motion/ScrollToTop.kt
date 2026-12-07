package com.mt.pronto.ui.motion

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * 底栏双击回顶（对齐大狗记「底栏双击回顶时的动画效果」）。
 *
 * [request] 是自增计数器：每变一次就回顶一次。用计数而不是布尔，
 * 是为了让连续双击都能触发——布尔取反在动画未结束时会互相抵消。
 *
 * 回顶用 [LazyListState.animateScrollToItem] 而不是瞬跳：
 * 用户在列表中段时，瞬移会直接丢失位置感；Compose 的动画滚动对远距离做了
 * 加速处理，几千项也不会拖很久。已经在顶部时不做任何事，避免「滚了 0.5px」的抖动。
 */
@Composable
fun rememberScrollToTopState(request: Int): LazyListState {
    val state = rememberLazyListState()
    ScrollToTopEffect(request) {
        if (state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0) return@ScrollToTopEffect
        state.animateScrollToItem(0)
    }
    return state
}

/** 瀑布流版本：逻辑同 [rememberScrollToTopState]。 */
@Composable
fun rememberStaggeredScrollToTopState(request: Int): LazyStaggeredGridState {
    val state = rememberLazyStaggeredGridState()
    ScrollToTopEffect(request) {
        if (state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0) return@ScrollToTopEffect
        state.animateScrollToItem(0)
    }
    return state
}

/**
 * 公共副作用：只在 [request] 真正变化时回顶。
 * 首次组合时 request 的初值会被记下来，因此冷启动不会莫名其妙滚一下。
 */
@Composable
private fun ScrollToTopEffect(request: Int, action: suspend () -> Unit) {
    var lastRequest by remember { mutableIntStateOf(request) }
    LaunchedEffect(request) {
        if (request == lastRequest) return@LaunchedEffect
        lastRequest = request
        runCatching { action() }
    }
}
