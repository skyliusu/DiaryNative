# settings-preview

为什么要它：任何链接了 `pronto_ui` 的可执行程序在本机加载期必崩（`0xC0000005`，缺 mingw dlltool 的历史问题），`cargo run --bin pronto-ui-snapshot` 跑不了；也没有真机（`adb devices` 为空）。唯一可行的本地视觉验证是「抽真实 CSS + 手写镜像 RSX 的 HTML + Edge 无头截图」。

抽取的源文件：`theme.rs`（`BASE_CSS` 原文、`LIGHT`/`DARK` 调色板、`fn vars` 映射、`Radius`/`Space` 常量、`global_css()` 拼接形状）、`icons_data.rs`（path）、`icons.rs`（`canonical`/`lookup` 与 svg 规格）、`settings.rs`（分组与行文案）。

运行：`python tools/settings-preview/build.py`，一条命令跑完抽取→生成→截图→像素校验，纯幂等；`--skip-shot` 只出 css/html。需要 Python 3（Pillow 可选，缺了跳过像素校验）、`bash`、Edge。

产物：`rust/target/preview/settings.css`、`rust/target/preview/settings.html`、`.workbuddy/shots/settings_rs_preview.png`（360×800 CSS 视口 @2x = 720×1600）。

局限：DOM 是手写镜像而非 Dioxus 渲染，分叉靠解析断言 + 卡片数/像素采样兜底，不构成真机保证；交互动效（`:active` 缩放、顶栏滚动模糊、`guard-scrim`/`confirm-dialog` 弹窗）一律不出现；`prefs` 的用户偏好覆盖层（主题色、背景图、分割线开关）按默认值处理即不生成；因为 headless Edge 把布局视口夹到 ~483 CSS px，截图实际外套了一个 360×800 的 iframe（`rust/target/preview/_frame.html`，可随时删）。
