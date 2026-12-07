//! 首页下滑手势：页面滚到顶部后继续向下拉，进入「隐私记忆」。
//!
//! 为什么放在 JS 里：`pronto-ui` 没有 `web-sys`，Rust 侧读不到 `window.scrollY`，
//! 只能在页面顶部这一前提下才允许触发（否则列表正常上滑也会误触）。
//!
//! 通道沿用深链/返回键那套：JS 通过 `Eval::send` 写进来，UI 轮询代数变化后消费。
//! JNI/JS 都不在 Dioxus 运行时线程，不能直接写 `Signal`。

use std::collections::VecDeque;
use std::sync::Mutex;
use std::sync::atomic::{AtomicU64, Ordering};

/// 下拉触发阈值（px）：比常见 64px 更钝一点，避免列表顶部轻微回弹就进隐私页。
const PULL_THRESHOLD: i32 = 110;
/// 允许的横向偏移（px）：斜着划不算下拉。
const MAX_DRIFT: i32 = 60;

static GEN: AtomicU64 = AtomicU64::new(0);
static INBOX: Mutex<VecDeque<()>> = Mutex::new(VecDeque::new());

/// 当前代数：UI 比对这个值判断有没有新的下拉事件。
pub fn generation() -> u64 {
    GEN.load(Ordering::SeqCst)
}

/// 取走一条待处理的下拉事件。
pub fn take() -> bool {
    match INBOX.lock() {
        Ok(mut q) => {
            let had = !q.is_empty();
            q.clear();
            had
        }
        Err(_) => false,
    }
}

fn publish() {
    if let Ok(mut q) = INBOX.lock() {
        q.push_back(());
    }
    GEN.fetch_add(1, Ordering::SeqCst);
}

fn script() -> String {
    format!(
        r#"
const PULL_THRESHOLD = {PULL_THRESHOLD};
const MAX_DRIFT = {MAX_DRIFT};
let startY = null, startX = null, armed = false, fired = false;
document.addEventListener('touchstart', (e) => {{
  if (e.touches.length !== 1 || window.scrollY > 4) {{ armed = false; return; }}
  startY = e.touches[0].clientY;
  startX = e.touches[0].clientX;
  armed = true;
  fired = false;
}}, {{ passive: true }});
document.addEventListener('touchmove', (e) => {{
  if (!armed || fired || startY === null) return;
  const dy = e.touches[0].clientY - startY;
  const dx = Math.abs(e.touches[0].clientX - startX);
  if (dy > PULL_THRESHOLD && dx < MAX_DRIFT) {{
    fired = true;
    armed = false;
    dioxus.send('privacy');
  }}
}}, {{ passive: true }});
document.addEventListener('touchend', () => {{ armed = false; startY = null; startX = null; }}, {{ passive: true }});
await new Promise(() => {{}});
"#
    )
}

/// 启动监听（只调用一次，挂在 `App` 根组件上）。
pub async fn listen() {
    let mut eval = dioxus::document::eval(&script());
    loop {
        match eval.recv::<String>().await {
            Ok(_) => publish(),
            Err(_) => break,
        }
    }
}
