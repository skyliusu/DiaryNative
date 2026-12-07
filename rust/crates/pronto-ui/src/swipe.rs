//! 首页分页左右滑动：在「记忆 / 分组 / 提醒事项」三页之间用横向滑动切换。
//!
//! 为什么放在 JS 里：横向手势要先看页面有没有可横向滚动的祖先（筛选胶囊、
//! 图片画廊、时间轴横排卡片都会吞横向滑动），Rust 侧读不到这些 DOM 状态。
//!
//! 通道沿用深链/返回键那套：JS 通过 `Eval::send` 写进来，UI 轮询代数变化后消费。
//! JNI/JS 都不在 Dioxus 运行时线程，不能直接写 `Signal`。

use std::collections::VecDeque;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Mutex;

/// 触发滑动的最小横向位移（px）。
const SWIPE_MIN_X: i32 = 64;
/// 横向位移必须大于纵向位移的这个倍数，避免斜着滚列表时误切页。
const SWIPE_DOMINANCE: f64 = 1.4;

static GEN: AtomicU64 = AtomicU64::new(0);
static INBOX: Mutex<VecDeque<Slide>> = Mutex::new(VecDeque::new());

/// 滑动方向：按底部标签顺序的前进/后退。
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Slide {
    /// 内容向左滑：去下一个标签页。
    Next,
    /// 内容向右滑：回上一个标签页。
    Prev,
}

/// 当前代数：UI 比对这个值判断有没有新的滑动事件。
pub fn generation() -> u64 {
    GEN.load(Ordering::SeqCst)
}

/// 取走一条待处理的滑动事件。
pub fn take() -> Option<Slide> {
    match INBOX.lock() {
        Ok(mut q) => q.pop_front(),
        Err(_) => None,
    }
}

fn publish(direction: Slide) {
    if let Ok(mut q) = INBOX.lock() {
        q.push_back(direction);
    }
    GEN.fetch_add(1, Ordering::SeqCst);
}

/// 切换后的入场动画：新页从滑动来的方向推入，再落到原位。
/// 只动根节点，不重排布局；`fill: none` 让动画结束后 `transform` 归位，
/// 页面里的 `position: fixed` 底栏不会因为残留变换而错位。
pub fn animate(direction: Slide) {
    let from = match direction {
        Slide::Next => "translateX(56px)",
        Slide::Prev => "translateX(-56px)",
    };
    let script = format!(
        r#"
requestAnimationFrame(() => requestAnimationFrame(() => {{
  const el = document.querySelector('.app, .chat-app, .detail-page, .editor-sheet');
  if (!el || !el.animate) return;
  el.animate(
    [
      {{ transform: '{from}', opacity: 0.35 }},
      {{ transform: 'none', opacity: 1 }},
    ],
    {{ duration: 300, easing: 'cubic-bezier(.22,.8,.24,1)', fill: 'none' }},
  );
}}));
await new Promise(() => {{}});
"#
    );
    let _ = dioxus::document::eval(&script);
}

fn script() -> String {
    format!(
        r#"
const MIN_X = {SWIPE_MIN_X};
const DOMINANCE = {SWIPE_DOMINANCE};
let startX = null, startY = null, ignore = false, fired = false;
// 从触点往上找可横向滚动的祖先：命中就不把这次手势当成切页。
function inHorizontalScroller(node) {{
  for (let el = node; el && el !== document.body; el = el.parentElement) {{
    const style = getComputedStyle(el);
    if ((style.overflowX === 'auto' || style.overflowX === 'scroll')
        && el.scrollWidth > el.clientWidth + 8) {{
      return true;
    }}
  }}
  return false;
}}
document.addEventListener('touchstart', (e) => {{
  fired = false;
  if (e.touches.length !== 1) {{ startX = null; return; }}
  startX = e.touches[0].clientX;
  startY = e.touches[0].clientY;
  ignore = inHorizontalScroller(e.target);
}}, {{ passive: true }});
document.addEventListener('touchmove', (e) => {{
  if (startX === null || fired || ignore) return;
  const dx = e.touches[0].clientX - startX;
  const dy = e.touches[0].clientY - startY;
  if (Math.abs(dx) < MIN_X || Math.abs(dx) < Math.abs(dy) * DOMINANCE) return;
  fired = true;
  dioxus.send(dx < 0 ? 'l' : 'r');
}}, {{ passive: true }});
document.addEventListener('touchend', () => {{ startX = null; startY = null; ignore = false; }}, {{ passive: true }});
document.addEventListener('touchcancel', () => {{ startX = null; startY = null; ignore = false; }}, {{ passive: true }});
await new Promise(() => {{}});
"#
    )
}

/// 启动监听（只调用一次，挂在 `App` 根组件上）。
pub async fn listen() {
    let mut eval = dioxus::document::eval(&script());
    loop {
        match eval.recv::<String>().await {
            Ok(direction) => publish(if direction == "l" {
                Slide::Next
            } else {
                Slide::Prev
            }),
            Err(_) => break,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn slides_are_consumed_in_order() {
        publish(Slide::Next);
        publish(Slide::Prev);
        assert_eq!(take(), Some(Slide::Next));
        assert_eq!(take(), Some(Slide::Prev));
        assert_eq!(take(), None);
    }
}
