//! 静态快照：把 `App` 用 `dioxus-ssr` 渲染成一份独立 index.html。
//!
//! 为什么需要它：安卓真机暂时拿不到、桌面 WebView（WebView2 + GNU 工具链）会崩，
//! 但布局/配色/玻璃效果必须能看见才能做 P1–P3 的界面迁移。这个 bin 输出的是
//! **同一套 RSX** 渲染出的静态 DOM（不是手写 HTML 复制品），所以「看到的」就是
//! 页面的真实结构，只有交互是缺的。
//!
//! ```text
//! cargo run -p pronto-ui --features snapshot --bin pronto-ui-snapshot -- <输出路径>
//! # 再截图（脚本封装了这一步）：
//! bash .workbuddy/shot.sh rust/target/preview/index.html .workbuddy/shots/p1-home.png
//! ```

fn main() {
    eprintln!("[snapshot] start");
    let out = std::env::args()
        .nth(1)
        .unwrap_or_else(|| "target/preview/index.html".to_string());
    let path = std::path::PathBuf::from(&out);
    if let Some(dir) = path.parent() {
        if !dir.as_os_str().is_empty() {
            let _ = std::fs::create_dir_all(dir);
        }
    }
    eprintln!("[snapshot] rendering");
    let html = pronto_ui::render_static_html();
    eprintln!("[snapshot] rendered {} bytes", html.len());
    match std::fs::write(&path, html) {
        Ok(()) => println!("wrote {} ({} bytes)", path.display(), std::fs::metadata(&path).map(|m| m.len()).unwrap_or(0)),
        Err(err) => {
            eprintln!("failed to write {}: {err}", path.display());
            std::process::exit(1);
        }
    }
}
