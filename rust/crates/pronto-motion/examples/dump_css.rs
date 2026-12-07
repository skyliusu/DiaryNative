//! 把 P5 动效层的生成 CSS 打到 stdout。
//!
//! 用途：没有真机时，用浏览器（`msedge --headless --dump-dom`）加载
//! 生成的 CSS 做逐帧采样，核对 keyframe 形态；产物是一次性的，不属于运行时依赖。
//!
//! 用法：`cargo run -q -p pronto-motion --example dump_css > motion.css`

fn main() {
    print!("{}", pronto_motion::css());
}
