//! 系统返回键 → 应用内「上一级」路由。
//!
//! 背景：Dioxus 这套 UI 的路由是纯 `Signal<Route>`（见 [`crate::Route`]），WebView 从不
//! 产生历史记录，于是 `WryActivity.onKeyDown` 里的 `mWebView.canGoBack()` 恒为 false，
//! Android 返回键落到 Activity 默认行为，直接 finish 回桌面。
//!
//! 做法：Rust 侧维护一个路由栈。
//! - UI 每次前进（`route.set` 到非栈顶的页面）时把上一级压栈；
//! - Kotlin `MainActivity` 把返回键/手势交给 JNI [`request_back`]：栈非空就弹出一级、
//!   投递到收件箱并返回 true（Activity 不 finish）；栈空返回 false（根页面，正常退出）；
//! - UI 每 60ms 轮询 [`take_target`]，用 `route.set` 回到上一级（与深链同一套
//!   「收件箱 + 代数」机制，避免跨线程写 Dioxus Signal）。
//!
//! 界面里的返回按钮仍是直接 `route.set(上一级)`；[`record`] 发现新路由正好是栈顶时
//! 视为后退、弹栈，保证两套导航方式不会把栈撑乱。
//!
//! 二级页 / 页内浮层：新建记忆的「更多选项」、详情页的全屏图片查看器这类没有独立
//! `Route` 的内层页面，由 [`use_layer_back`] 登记。只要有一层展开，[`can_back`] 就返回
//! true（预测性返回跟手动画照常显示），[`request_back`] 则把请求投给 [`take_layer_back`]，
//! 由 UI 侧 bump [`BackLayerRequest`] 信号，页面自己关掉这一层而不退出整个页面。

use std::collections::VecDeque;
use std::sync::Mutex;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};

use dioxus::prelude::*;

use crate::Route;

/// 路由栈上限：超了就丢最旧的一条，避免长时间使用无限增长。
pub(crate) const MAX_DEPTH: usize = 32;

static STACK: Mutex<Vec<Route>> = Mutex::new(Vec::new());
static INBOX: Mutex<VecDeque<Route>> = Mutex::new(VecDeque::new());
static GEN: AtomicU64 = AtomicU64::new(0);
static SUPPRESS_PUSH: AtomicBool = AtomicBool::new(false);
/// 当前页面里是否展开着「页内二级页 / 浮层」。
static LAYER_OPEN: AtomicBool = AtomicBool::new(false);
/// 待消费的「关闭一层」请求（由 JNI 线程置位，UI 轮询取走）。
static LAYER_BACK: AtomicBool = AtomicBool::new(false);

/// 返回手势关闭页内二级页的信号：App 在轮询里递增，二级页的 effect 订阅它。
///
/// 用「代数 + 信号」而不是直接存回调，是因为 JNI 线程不能写 Dioxus Signal；
/// 页面只依赖一个 Copy 的 `Signal<u32>`，不引入更多全局可变状态。
#[derive(Clone, Copy)]
pub(crate) struct BackLayerRequest(pub Signal<u32>);

/// 页面登记 / 注销「页内二级页已展开」。
pub(crate) fn set_layer_open(open: bool) {
    LAYER_OPEN.store(open, Ordering::SeqCst);
}

/// 是否有页内二级页展开（未展开就直接查路由栈）。
fn layer_open() -> bool {
    LAYER_OPEN.load(Ordering::SeqCst)
}

/// UI 轮询：取走「关闭一层」请求。
pub(crate) fn take_layer_back() -> bool {
    LAYER_BACK.swap(false, Ordering::SeqCst)
}

/// 让页内二级页参与系统返回手势。
///
/// - `open` 展开时登记一层，`can_back()` 随之放行（预测性返回跟手动画照常出现）；
/// - 收到返回请求且这一层仍展开时调用 `close`（只关这一层，不退出整个页面）；
/// - 组件卸载时自动注销，避免残留状态让根页面误判「还有上一级」。
///
/// 只在 App 提供的 [`BackLayerRequest`] 上下文下生效（静态快照/预览渲染时没有上下文，
/// 直接空跑，不影响页面组合）。
pub(crate) fn use_layer_back(mut open: Signal<bool>, mut close: impl FnMut() + 'static) {
    let Some(request) = try_consume_context::<BackLayerRequest>() else {
        return;
    };
    let mut seen = use_signal(|| *request.0.peek());
    use_effect(move || {
        set_layer_open(*open.read());
    });
    use_effect(move || {
        let now = *request.0.read();
        if now == *seen.peek() {
            return;
        }
        seen.set(now);
        if *open.peek() {
            close();
        }
    });
    use_drop(move || set_layer_open(false));
}


/// 记录一次路由变化：新路由 == 栈顶 → 界面返回按钮（弹栈）；否则前进（把上一级压栈）。
pub(crate) fn record(prev: Route, current: &Route) {
    let Ok(mut stack) = STACK.lock() else {
        return;
    };
    if stack.last() == Some(current) {
        stack.pop();
        return;
    }
    stack.push(prev);
    if stack.len() > MAX_DEPTH {
        stack.remove(0);
    }
}

/// JNI：当前是否还有上一级可退（只读，不弹栈）。
///
/// 给 Kotlin 的预测性返回用：只有确实还有上一级时才启用 `OnBackPressedCallback`，
/// 根页面保持禁用、把返回交还系统默认退出（与 Kotlin 参考实现同一策略，
/// 避免「滑了有跟手动画，松手却直接退到桌面」的割裂）。
#[cfg_attr(not(target_os = "android"), allow(dead_code))]
pub(crate) fn can_back() -> bool {
    layer_open() || STACK.lock().map(|stack| !stack.is_empty()).unwrap_or(false)
}

/// JNI：请求返回一级。
///
/// 页内二级页展开时优先关它（置位 [`take_layer_back`]，返回 true，不弹路由栈）；
/// 否则栈非空则弹栈并投递目标，返回 true；根页面返回 false。
#[cfg_attr(not(target_os = "android"), allow(dead_code))]
pub(crate) fn request_back() -> bool {
    if layer_open() {
        LAYER_BACK.store(true, Ordering::SeqCst);
        return true;
    }
    let Ok(mut stack) = STACK.lock() else {
        return false;
    };
    let Some(prev) = stack.pop() else {
        return false;
    };
    if let Ok(mut inbox) = INBOX.lock() {
        if inbox.len() >= MAX_DEPTH {
            inbox.pop_front();
        }
        inbox.push_back(prev);
    }
    GEN.fetch_add(1, Ordering::SeqCst);
    true
}

/// UI 侧取走待处理目标（没有则 None）。取走时也推进代数，避免批量投递只剩队首。
pub(crate) fn take_target() -> Option<Route> {
    let target = INBOX.lock().ok().and_then(|mut inbox| inbox.pop_front());
    if target.is_some() {
        GEN.fetch_add(1, Ordering::SeqCst);
    }
    target
}

/// 下一步路由变化来自返回键，effect 里不要当新的一层压栈。
pub(crate) fn mark_suppress() {
    SUPPRESS_PUSH.store(true, Ordering::SeqCst);
}

/// 消费「本次路由变化不需要压栈」的标记。
pub(crate) fn take_suppress() -> bool {
    SUPPRESS_PUSH.swap(false, Ordering::SeqCst)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn reset() {
        if let Ok(mut stack) = STACK.lock() {
            stack.clear();
        }
        if let Ok(mut inbox) = INBOX.lock() {
            inbox.clear();
        }
        let _ = take_suppress();
        set_layer_open(false);
        let _ = take_layer_back();
    }

    #[test]
    fn layer_back_closes_in_page_level_before_route() {
        reset();
        record(Route::Home, &Route::Editor(None));
        set_layer_open(true);
        assert!(can_back());
        // 二级页展开：请求先投给页内层，不弹路由栈。
        assert!(request_back());
        assert!(take_layer_back());
        assert!(!take_layer_back());
        assert!(can_back());
        // 关掉二级页后，返回才退到上一级路由。
        set_layer_open(false);
        assert!(request_back());
        assert!(matches!(take_target(), Some(Route::Home)));
        assert!(!can_back());
    }

    #[test]
    fn stack_tracks_forward_and_ui_back() {
        reset();
        assert!(!can_back());
        record(Route::Home, &Route::Detail(1));
        record(Route::Detail(1), &Route::Editor(None));
        assert!(can_back());
        // 界面返回按钮：新路由 == 栈顶，弹栈，不新增。
        record(Route::Editor(None), &Route::Detail(1));
        assert!(request_back());
        assert!(matches!(take_target(), Some(Route::Home)));
        assert!(!request_back());
        assert!(!can_back());
    }

    #[test]
    fn suppress_flag_is_consumed_once() {
        reset();
        assert!(!take_suppress());
        mark_suppress();
        assert!(take_suppress());
        assert!(!take_suppress());
    }
}
