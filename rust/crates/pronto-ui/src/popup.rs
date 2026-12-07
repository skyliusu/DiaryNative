//! 「更多」菜单（`.detail-menu`）的退场状态机。
//!
//! Kotlin `sgPopupExit` = 200ms 淡出（EaseAccelerate）+ 弹簧缩小到 `.94`。
//! 这里不卸载节点，而是先加 `.closing` 让 CSS 播退场，再在新任务里等
//! `FADE_OUT_MS + 16ms` 后把 `menu_open` 置 false。与 `DeleteCollapseSpec`
//! 的 240ms + 16ms 是同一套「先播完再改数据」的做法。

use dioxus::prelude::*;

/// 请求关闭菜单：若已在退场中则忽略，避免重复动画/重复计时。
pub(crate) fn close(mut menu_open: Signal<bool>, mut menu_exiting: Signal<bool>) {
    if *menu_exiting.peek() {
        return;
    }
    menu_exiting.set(true);
    spawn(async move {
        tokio::time::sleep(std::time::Duration::from_millis(
            pronto_motion::FADE_OUT_MS as u64 + 16,
        ))
        .await;
        menu_exiting.set(false);
        menu_open.set(false);
    });
}
