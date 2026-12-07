//! P5 动效层（UI 侧入口）。
//!
//! 弹簧数学、`linear()` 采样与动效 CSS 都在纯 crate `pronto-motion` 里：
//! `pronto-ui` 的 test harness 在 Windows 上启动即 STATUS_ACCESS_VIOLATION
//! （dioxus/wry 链接产物问题），拆出去才能让 `cargo test -p pronto-motion` 真正跑单测。
//! 这里只做转出，调用方写法仍是 `motion::css()`。

pub use pronto_motion::*;
