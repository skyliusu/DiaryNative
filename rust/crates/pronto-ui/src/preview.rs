//! 桌面预览入口（只在 `--features preview` 时编译）。
//!
//! 安卓上 UI 由 Kotlin 壳加载 `libpronto_ui.so` 后调进 `main` 符号；桌面上没有壳，
//! 就由这个 bin 直接拉起窗口，把同一套 RSX/CSS 渲染进 WebView2。
//! 用途：手边没有安卓设备时对照 UI、调布局与玻璃效果（真机仍是唯一验收标准）。
//!
//! ```text
//! cargo run -p pronto-ui --features preview --release
//! ```

fn main() {
    pronto_ui::run();
}
