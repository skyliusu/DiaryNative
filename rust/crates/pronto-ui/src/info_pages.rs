//! P3 信息类设置子页：更新设置 / 更新日志 / 用户协议 / 隐私政策 / 帮助。
//!
//! 更新偏好不塞进 `crate::prefs::Prefs`：本模块用独立 JSON 保存，避免与现有
//! `ui_prefs.json` 的整结构序列化互相覆盖。文件路径统一走 `pronto_core::paths`。

use dioxus::prelude::*;
use serde::{Deserialize, Serialize};

use crate::icons;
use crate::settings::{SetGroup, SetLink, SetSwitch, SettingsSubPage};

const CURRENT_VERSION: &str = "4.0.0 (161)";
const UPDATE_PREFS_FILE: &str = "update_settings.json";

/// 更新设置：本地静态检查 + 更新提醒 / Beta 通道开关。
#[component]
pub fn UpdateSettingsPage(on_back: EventHandler<()>) -> Element {
    let mut saved = use_signal(|| load_update_prefs());
    let mut result = use_signal(String::new);
    let mut prefs_error = use_signal(String::new);
    let current = *saved.read();
    let update_note = {
        let message = result.read();
        if message.trim().is_empty() {
            format!("当前版本 {CURRENT_VERSION}")
        } else {
            message.clone()
        }
    };

    rsx! {
        SettingsSubPage {
            title: "更新设置",
            on_back: on_back,
            SetGroup { title: "版本",
                SetLink {
                    label: "检查更新",
                    note: Some(update_note),
                    on_click: move |_| {
                        result.set(format!("拾光是目前最新版本 · {CURRENT_VERSION}"));
                    },
                }
                div { class: "set-div" }
                SetSwitch {
                    label: "更新提醒",
                    note: Some("有新版本时在启动后提示"),
                    checked: current.update_remind,
                    on_toggle: move || {
                        let mut next = *saved.read();
                        next.update_remind = !next.update_remind;
                        match save_update_prefs(&next) {
                            Ok(()) => {
                                saved.set(next);
                                prefs_error.set(String::new());
                            }
                            Err(error) => prefs_error.set(error),
                        }
                    },
                }
                div { class: "set-div" }
                SetSwitch {
                    label: "Beta 版更新",
                    note: Some("优先收到未稳定版本，可能存在问题"),
                    checked: current.beta_channel,
                    on_toggle: move || {
                        let mut next = *saved.read();
                        next.beta_channel = !next.beta_channel;
                        match save_update_prefs(&next) {
                            Ok(()) => {
                                saved.set(next);
                                prefs_error.set(String::new());
                            }
                            Err(error) => prefs_error.set(error),
                        }
                    },
                }
            }
            p { class: "set-info", "拾光为本地优先应用，更新包需要手动安装；更新不会删除已有记忆。" }
            if !prefs_error.read().is_empty() {
                p { class: "set-info", style: "color:var(--sg-danger)", "{prefs_error}" }
            }
        }
    }
}

/// 与 Kotlin `SettingsPrefs.updateRemind` / `betaChannel` 同默认值。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default, rename_all = "camelCase")]
struct UpdatePrefs {
    update_remind: bool,
    beta_channel: bool,
}

impl Default for UpdatePrefs {
    fn default() -> Self {
        Self {
            update_remind: true,
            beta_channel: false,
        }
    }
}

fn load_update_prefs() -> UpdatePrefs {
    std::fs::read_to_string(pronto_core::paths::file(UPDATE_PREFS_FILE))
        .ok()
        .and_then(|raw| serde_json::from_str(&raw).ok())
        .unwrap_or_default()
}

fn save_update_prefs(next: &UpdatePrefs) -> Result<(), String> {
    let json =
        serde_json::to_vec_pretty(next).map_err(|error| format!("更新设置序列化失败：{error}"))?;
    std::fs::write(pronto_core::paths::file(UPDATE_PREFS_FILE), json)
        .map_err(|error| format!("更新设置保存失败：{error}"))
}

/// Kotlin `AboutScreen.kt` 的完整基线更新日志（3.22.31 → 3.1.0）。
#[component]
pub fn ChangelogPage(on_back: EventHandler<()>) -> Element {
    rsx! {
        SettingsSubPage {
            title: "更新日志",
            subtitle: Some("按版本记录功能与修复"),
            on_back: on_back,
            for (version, items) in CHANGELOG.iter().copied() {
                div { class: "set-group", key: "{version}",
                    div { class: "set-group-title", "{version}" }
                    div { class: "set-card",
                        for (index, item) in items.iter().copied().enumerate() {
                            div { class: "set-bullet", key: "{index}",
                                span { class: "bullet-dot" }
                                span { class: "bullet-text", "{item}" }
                            }
                            if index + 1 < items.len() {
                                div { class: "set-div" }
                            }
                        }
                    }
                }
            }
        }
    }
}

const CHANGELOG: &[(&str, &[&str])] = &[
    (
        "v4.0.0",
        &[
            "Rust 版正式接管：同签名覆盖安装后直接使用原有数据（记忆/分组/聊天/截图），不再经过 Kotlin 主包。",
            "删除记忆时卡片向左下收拢成一条线再淡出；弹出菜单从右上角弹簧放大进入。",
            "应用锁与隐私空间 PIN 改为加盐哈希存储（PBKDF2-SHA256，120,000 轮），磁盘上不再有明文。",
            "页面转场、弹层与按压反馈统一为 iOS 风格弹簧/淡入；系统开启「减少动态效果」时自动关闭。",
            "设置二级页按 Kotlin 版重排：通知记忆、应用锁、隐私、AI、显示与主题/主题色/自定义图标/自定义底栏统一为行式设置卡与说明文案。",
            "详情页图片画廊支持左右滑动换页（含全屏大图），右下角显示 i/n，右上角可删除当前这张。",
            "备份与恢复、数据与存储、关于、更新设置、更新日志、帮助与反馈同步改为行式设置卡；更新日志按版本分组的要点列表。",
            "修复新建记忆/聊天里「添加图片」拉不起相册：Android 侧改为前台 400ms 轮询选图请求，Rust 侧轮询回写并合并图片。",
            "修复多选图片只出现一张：改用系统 Photo Picker（低版本回落 OPEN_DOCUMENT 多选），并在 Android 侧把每张图降采样到长边 1280 / JPEG 82 再落盘。",
            "首页底部导航栏整体缩小（图标/文字/内边距），并把隐私记忆入口从「更多」菜单改为首页顶部下拉触发。",
            "设置页移除通知记忆入口与提醒事项选项；记忆页背景改为缩略图网格选择；自定义底栏二级页改为功能开关 + 排序 + 快捷功能三段式。",
            "修复从明文备份恢复时记忆 id 撞上回收站软删行导致「UNIQUE constraint failed: memories.id」：恢复与新建改用库内真实 id 水位（含软删行）分配主键。",
            "底栏两侧端头（问拾光 / 新建）缩小 20%，与中间 tab 比例更协调。",
            "首页瀑布流开关改为实时生效：点顶栏图标或改设置都立刻切换，无需返回页面。",
            "记忆助手页视觉统一：顶栏改为与全站一致的玻璃与 23/30 标题，输入条/快捷胶囊/气泡/图片圆角对齐全局 token，右上新建记忆换成图标按钮。",
            "底栏改为按内容宽度收窄并居中，去掉两侧大块空白。",
            "适配系统预测性返回手势：返回栈有上一级时页面跟手缩小/右移/收圆角，松手可取消；根页面交还系统默认退出。",
            "页内二级页也接入返回手势：编辑页的「更多选项」、详情页的全屏看图先被返回关掉，再退到上一级页面。",
            "首页三页改为左右滑动切换：记忆/分组/提醒事项跟手翻页，点底栏标签仍然可用，纵向滚动与横向可滚区域不误触。",
            "底栏动作独立：「问拾光」与「新建记忆」从胶囊里拆出，成为两侧的圆形玻璃钮，中间胶囊只放三个标签。",
            "分组、提醒事项改为独立页面：顶栏去掉返回箭头，底部挂同一条导航栏，三个标签页对等切换。",
            "「新建记忆」按钮改为与导航栏一致的玻璃圆钮，不再使用实心主色。",
            "主题色改为每色一行开关：打开某个颜色即全局生效，关闭当前颜色恢复默认橙。",
            "「更多」菜单改为贴住顶栏动作钮展开（此前悬在筛选条下方，与按钮脱节）。",
            "设置里的「时间轴」改为时间轴设置页：可单独开关「年度回顾」「那年今日」与卡片图片，并可从这里打开时间轴。",
            "时间轴改为分批加载：首批 30 条，底部「加载更早的记忆」按需展开，不再一次渲染全部记录。",
            "修复时间轴横向溢出：长文本/图片/年度统计不再把卡片撑出屏幕，页面不再能左右拖动。",
            "修复一批数据一致与交互缺陷：通知写入的记忆立刻刷新、隐私锁回前台立刻重绘、相册多图删除不再删错、编辑页误触关闭先确认、『粘贴剪贴板』真正生效、聊天『重新生成』不再重复用户消息、新建对话后旧回复不再污染新会话。",
            "修复 WebDAV 备份在父目录不存在时失败（逐级 MKCOL）；模型请求补连接/读取超时，不再永远转圈；错误串脱敏，不再回显账号信息。",
        ],
    ),
    (
        "v3.22.31",
        &[
            "首次点击打不开记忆的根因修复：详情与新建页的内容改为等进场动画推进到可见后再组合，弹簧不再被整页组合吃掉头部。",
        ],
    ),
    (
        "v3.22.30",
        &["修复第一次打开记忆打不开：详情页不再重复尝试一镜到底，直接走应用内动画。"],
    ),
    (
        "v3.22.29",
        &["修复打开记忆快速退出再打开打不开：进场动画会取消并停掉残留的退场/拖拽动画。"],
    ),
    (
        "v3.22.28",
        &["修复保存后快速点刚存的记忆打不开：打开详情前先让退场中的表单让位。"],
    ),
    (
        "v3.22.27",
        &["删除条淡隐淡出动画放慢，出现更从容、消失更舒缓。"],
    ),
    (
        "v3.22.26",
        &["删除条托盘收窄到一半，动画改成柔和的淡隐淡出。"],
    ),
    (
        "v3.22.25",
        &["删除条托盘高度与首页导航栏对齐，两条玻璃栏完全一样大。"],
    ),
    (
        "v3.22.24",
        &["删除玻璃条改成与底部导航栏一致的尺寸和真玻璃，就地淡入淡出。"],
    ),
    (
        "v3.22.23",
        &["修复长按删除闪退：删除玻璃条改用安全采样源，不再递归采样自身。"],
    ),
    (
        "v3.22.22",
        &["首页删除改为底部导航栏位置的玻璃删除条，去掉了居中确认弹窗。"],
    ),
    ("v3.22.21", &["删除记忆时卡片会横向收拢成一条线再淡出。"]),
    (
        "v3.22.20",
        &["顶栏圆形按钮改成玻璃态：真实采样背后内容，滚动时透过按钮能看到壁纸在动。"],
    ),
    ("v3.22.19", &["去掉左右滑动切页，只保留点击底栏切页。"]),
    (
        "v3.22.18",
        &["顶栏模糊效果开关现在真正控制渐进模糊，开关即时生效。"],
    ),
    (
        "v3.22.17",
        &["修设置页闪退：玻璃顶栏不再采样包含自己的图层。"],
    ),
    (
        "v3.22.16",
        &["设置页与所有设置子页也用上渐进模糊顶栏，内容滚过标题下方被实时糊掉。"],
    ),
    (
        "v3.22.15",
        &["去掉状态栏下面那条横线：内容视口改从屏幕顶部开始。"],
    ),
    (
        "v3.22.14",
        &[
            "状态栏更沉浸：顶栏模糊满强度覆盖整个状态栏区。",
            "顶栏模糊加深：高斯半径 36dp → 48dp。",
        ],
    ),
    (
        "v3.22.13",
        &["修顶栏渐进模糊不显示：改用 alpha 掩码实现，模糊真正可见。"],
    ),
    (
        "v3.22.12",
        &[
            "首页内容真正滚到顶栏下面，顶栏渐进模糊生效（上糊下清）。",
            "顶部筛选区改为随列表滚动。",
        ],
    ),
    (
        "v3.22.11",
        &["顶栏去掉白雾：只保留内容模糊，不再加白罩层。"],
    ),
    (
        "v3.22.10",
        &["顶栏模糊加强为 HyperOS 白雾样式：更白、更浓。"],
    ),
    ("v3.22.9", &["去掉首页顶栏顶部的白色高亮线。"]),
    (
        "v3.22.8",
        &[
            "顶栏模糊改为渐进式：越靠顶栏越糊，内容滚入时平滑过渡。",
            "模糊半径加大到 36dp，去掉恒定玻璃带观感。",
        ],
    ),
    (
        "v3.22.7",
        &[
            "顶栏模糊改为 HyperOS 风格：内容滚到顶栏下实时模糊。",
            "玻璃底缘羽化渐隐，模糊区与清晰内容交叉渐变。",
            "设置里的「顶栏模糊」开关现在真正生效。",
        ],
    ),
    (
        "v3.22.6",
        &[
            "所有开关按钮开态改为跟随主题颜色（显示与主题 → 主题颜色）",
            "禁用态滑块与圆形对勾开关同步使用主题色",
        ],
    ),
    (
        "v3.22.5",
        &[
            "记忆背景选择区对齐 16dp 网格，行距统一 12dp。",
            "背景行改为扁平行样式，色块统一 36dp，与图标瓦片一致。",
            "相册行右端改标准箭头，与全站可点行一致。",
        ],
    ),
    (
        "v3.22.4",
        &[
            "设置行统一 64dp 行高、组间距统一 24dp，排版节奏对齐。",
            "副标题与底栏预览等文字左缘统一到 16dp 网格线。",
            "顶栏模糊与背景模糊合并为同一张卡片，减少单行碎卡。",
        ],
    ),
    (
        "v3.22.3",
        &[
            "【优化】打开记忆动画收尾更顺：几何形变贯穿整段弹簧，不再中途急刹",
            "【优化】新建记忆动画同步受益，落点由弹簧速度曲线自然收敛到零",
            "【精简】设置页「动效」组只保留预测性返回手势动画，其余开关下线",
        ],
    ),
    (
        "v3.22.2",
        &[
            "【优化】首页记忆卡片去掉玻璃态：纯白卡面 + 发丝线描边，滚动不再逐帧采样背景",
            "【优化】记忆详情与新建页换成纯白纸面，与首页冷灰底明确区分",
            "【优化】记忆内所有浮层（更多菜单 / 底部弹层 / 表单卡 / 滚轮）同步去玻璃，底栏玻璃保留",
        ],
    ),
    (
        "v3.22.1",
        &[
            "【修复】图片背景记忆打开时仍闪白板：首帧直接用预热好的位图绘制，不再退回近白底色",
            "【修复】自定义图片背景与夜景壁纸同样接入首帧预热缓存",
            "【修复】列表页背景冷启动从缓存同步读取，消除首帧白闪",
        ],
    ),
    (
        "v3.22.0",
        &[
            "【修复】打开/新建记忆首帧改为绘制真实背景，消除白色窗口一闪",
            "【修复】关闭记忆后立即重开同一条被吞：修复关闭动画与重开的竞态",
            "【修复】自定义图标页闪退：ComponentName 改用 applicationId、预览用前景 drawable",
            "【优化】打开动画改为卡片非等比撑开 + 弹簧显影，跟手无硬跳变",
            "【优化】设置页/详情页/选项页改用 LazyColumn，滚动更流畅",
            "【优化】记忆列表/时间线/回收站添加 item 进出场动画",
        ],
    ),
    (
        "v3.21.4",
        &["【修复】自定义图标页闪退：改用前景 drawable 预览，绕过自适应图标加载"],
    ),
    (
        "v3.21.3",
        &["【修复】自定义图标页闪退：AppIconSwitcher 全量异常防御"],
    ),
    (
        "v3.21.2",
        &["【修复】自定义图标页闪退：ComponentName 包名用 namespace 而非 applicationId"],
    ),
    (
        "v3.21.1",
        &["【修复】自定义图标页闪退：activity-alias 组件名包名错误"],
    ),
    (
        "v3.21.0",
        &[
            "【重构】接入 Material3 框架：主题壳 + 调色板/字阶映射",
            "【重构】SgText/按钮/输入框/开关内部迁移到 Material3 组件，API 不变",
        ],
    ),
    (
        "v3.20.0",
        &[
            "【优化】全页面视觉对齐：统一水平网格、卡片圆角、内边距、顶栏动作按钮",
            "【优化】删除未使用的空状态与工具栏死代码",
        ],
    ),
    (
        "v3.19.0",
        &["【新增】提醒事项卡片支持直接打开记忆详情（走一镜到底动画）"],
    ),
    (
        "v3.18.0",
        &[
            "【新增】一镜到底覆盖面扩大：时间线、隐私空间点开记忆详情也走 ITGSA 展开/收回动画",
            "【优化】主页卡片详情优先走系统一镜到底，不支持时自动回退应用内容器变换",
        ],
    ),
    (
        "v3.17.0",
        &[
            "【优化】玻璃表面性能大幅提升：关闭色散效果，点击更跟手",
            "【优化】底栏模糊半径降低，减少常驻渲染开销",
            "【优化】修复玻璃层偶发渲染鬼影问题",
        ],
    ),
    (
        "v3.1.0",
        &[
            "【新增】设置中心二级导航：显示与主题 / AI 与 MCP / 记忆能力 / 数据 / 系统 / 关于",
            "【新增】通知记忆：监听系统通知，命中关键词自动转记忆",
            "【新增】隐私记忆：单条记忆隐藏，PIN / 生物识别验证查看",
            "【新增】快捷功能：默认实时动态、自动 AI 分析、截屏后台分析、Shizuku 引导",
            "【新增】AI 助手思考过程粒子星系动效",
            "【优化】提醒设置滚轮选择器 + 提前量 / 重复规则",
            "【优化】事件提醒接入小米超级岛（需官方白名单）",
        ],
    ),
];

/// 用户协议（`SettingsPages.kt` 的五个实质章节与更新日期）。
#[component]
pub fn UserAgreementPage(on_back: EventHandler<()>) -> Element {
    legal_page("用户协议", USER_AGREEMENT_SECTIONS, on_back)
}

const USER_AGREEMENT_SECTIONS: &[(&str, &str)] = &[
    (
        "服务说明",
        "拾光是一款本地优先的个人日记与记忆管理应用，提供记录、整理、提醒与可选的 AI 辅助能力。",
    ),
    (
        "你的内容",
        "你创建的所有内容归你所有。应用不主张任何权利，也不会未经许可读取或传播。",
    ),
    (
        "使用规范",
        "请勿用本应用存储违法内容，或将其用于侵犯他人隐私的用途。",
    ),
    (
        "免责",
        "数据安全依赖你的设备与备份习惯，建议定期导出加密备份。",
    ),
    ("变更", "功能或条款调整时会在更新日志中说明。"),
];

/// 隐私政策（`SettingsPages.kt` 的五个实质章节与更新日期）。
#[component]
pub fn PrivacyPolicyPage(on_back: EventHandler<()>) -> Element {
    legal_page("隐私政策", PRIVACY_POLICY_SECTIONS, on_back)
}

const PRIVACY_POLICY_SECTIONS: &[(&str, &str)] = &[
    (
        "数据存放",
        "所有记忆、图片、分组与提醒默认保存在本机应用私有目录，不会上传到任何服务器。",
    ),
    (
        "AI 功能",
        "只有在你主动对话时，才会把当前问题与检索到的记忆片段发送给你配置的服务商；密钥保存在本机。",
    ),
    (
        "通知记忆",
        "通知内容在设备内解析，不含联网行为，可随时在设置里关闭。",
    ),
    (
        "备份",
        "加密备份由你自行选择存放位置（文件或自己的 WebDAV），拾光不参与传输。",
    ),
    (
        "权限",
        "通知使用权、相册、相机等权限仅在对应功能使用时申请，可随时在系统设置里收回。",
    ),
];

fn legal_page(
    title: &'static str,
    sections: &'static [(&'static str, &'static str)],
    on_back: EventHandler<()>,
) -> Element {
    rsx! {
        SettingsSubPage {
            title: title,
            on_back: on_back,
            for (heading, body) in sections.iter().copied() {
                div { class: "set-group", key: "{heading}",
                    div { class: "set-group-title", "{heading}" }
                    div { class: "set-card",
                        p { class: "detail-content", "{body}" }
                    }
                }
            }
            p { class: "set-version", "最后更新：2026-11" }
        }
    }
}

/// 帮助与反馈：大小写不敏感搜索 + 常见问题 + 无结果状态。
#[component]
pub fn HelpPage(on_back: EventHandler<()>) -> Element {
    let mut keyword = use_signal(String::new);
    let query = keyword.read().trim().to_lowercase();
    let filtered: Vec<&FaqItem> = if query.is_empty() {
        FAQ.iter().collect()
    } else {
        FAQ.iter()
            .filter(|faq| {
                faq.title.to_lowercase().contains(&query)
                    || faq.answer.to_lowercase().contains(&query)
            })
            .collect()
    };

    rsx! {
        SettingsSubPage {
            title: "帮助与反馈",
            on_back: on_back,
            div { class: "search-field", style: "margin-bottom:16px",
                {icons::icon("search")}
                input {
                    r#type: "search",
                    aria_label: "搜索帮助内容",
                    placeholder: "搜索帮助内容…",
                    value: "{keyword}",
                    oninput: move |event| keyword.set(event.value()),
                }
            }
            if filtered.is_empty() {
                div { class: "set-info", role: "status", "没有找到相关问题" }
            } else {
                div { class: "set-group",
                    div { class: "set-group-title", "常见问题" }
                    div { class: "set-card",
                        for (index, faq) in filtered.iter().copied().enumerate() {
                            div { class: "set-row", style: "cursor:default", key: "{faq.title}",
                                span { class: "set-row-main",
                                    span { class: "set-title", "{faq.title}" }
                                    span {
                                        class: "set-note",
                                        style: "margin-top:4px;font-size:13px;line-height:20px;font-weight:500",
                                        "{faq.answer}"
                                    }
                                }
                            }
                            if index + 1 < filtered.len() {
                                div { class: "set-div" }
                            }
                        }
                    }
                }
            }
        }
    }
}

#[derive(Clone, Copy)]
struct FaqItem {
    title: &'static str,
    answer: &'static str,
}

const FAQ: &[FaqItem] = &[
    FaqItem {
        title: "如何配置 AI 服务？",
        answer: "进入「设置 → AI 功能」，填写 API 地址、API Key 与模型名称，并开启「启用 AI 功能」即可。",
    },
    FaqItem {
        title: "怎么用 AI 生成标题？",
        answer: "新建或编辑记忆时，在顶部「标题」旁点「AI 生成」；它会结合正文和图片给出 6-16 字标题。标题已有内容时按钮会变成「AI 重写」。",
    },
    FaqItem {
        title: "实时动态/定时提醒不显示怎么办？",
        answer: "请确认已在系统设置中允许拾光发送通知，并将拾光的电池优化设为「无限制」。",
    },
    FaqItem {
        title: "AI 分析失败怎么办？",
        answer: "检查网络与 AI 接口配置是否正确；可在「AI 功能 → 体验配置」开启「分析失败时自动重试」。",
    },
    FaqItem {
        title: "删除的记忆还能恢复吗？",
        answer: "删除后记忆会进入回收站并保留 30 天：记忆页右上「更多 → 回收站」可恢复或彻底删除；删除后 5 秒内首页还会出现「撤销」条。也可以长按任意记忆卡片，在底部删除面板中直接移入回收站。",
    },
    FaqItem {
        title: "时间轴和年度回顾在哪里？",
        answer: "记忆页右上「更多 → 时间轴」。时间轴会按月串起记录，并在顶部显示年度回顾和「那年今日」。",
    },
    FaqItem {
        title: "怎么添加桌面小组件或快捷方式？",
        answer: "桌面长按空白处添加「拾光」小组件；长按拾光图标可直接新建记忆、打开时间轴、搜索或进入隐私记忆。",
    },
    FaqItem {
        title: "应用应该如何使用？",
        answer: "在首页点击「+」新建记忆，或点击左下角「✦ 问拾光」与 AI 对话；分享内容也会归档为记忆。",
    },
    FaqItem {
        title: "为什么通知划掉了还是会恢复？",
        answer: "循环提醒会在到点后自动推进到下一次。要停止请进入该记忆，在「提醒时间」中清除提醒。",
    },
    FaqItem {
        title: "为什么我的记忆没有自动进入分组？",
        answer: "分组需要手动选择。新建/编辑记忆时在「分组」中选择目标分组，或到「分组」页手动归类。",
    },
    FaqItem {
        title: "什么是分组？",
        answer: "分组用于整理记忆，例如「工作」「生活」。在底部导航进入「分组」页即可新建、重命名或删除分组；顺序可在「设置 → 记忆能力 → 分组排序」里调整。",
    },
    FaqItem {
        title: "数据存储在哪里？",
        answer: "所有记忆、会话、识记均保存在本机 Room 数据库（应用私有目录），不经过服务器；可通过「设置 → 数据 → 备份与迁移」导出加密文件。",
    },
    FaqItem {
        title: "时间轴、回收站在哪里？",
        answer: "都在记忆页右上「更多」菜单里：「更多 → 时间轴」按月串起记录并显示年度回顾与「那年今日」；「更多 → 回收站」可恢复 30 天内删除的记忆。",
    },
    FaqItem {
        title: "怎么调整底栏的页签顺序？",
        answer: "进入「设置 → 记忆能力 → 底栏排序」，用上移/下移调整各页签的先后顺序；想隐藏某个页签可在「显示与主题 → 底栏与图标」里取消勾选。",
    },
    FaqItem {
        title: "怎么让小爱接入拾光？",
        answer: "在「设置 → AI 功能 → 小爱 / MCP」开启 MCP Server，复制地址和 Token；超级小爱需借助 MiAIPlus 等支持 HTTP MCP 的模块，在「插件 → MCP 插件」添加上地址与 Token，协议选 2025-11-25 或 2025-06-18。原生小爱不直接支持 MCP。",
    },
    FaqItem {
        title: "备份包含图片吗？",
        answer: "加密备份默认包含记忆、标签、分组、对话和识记数据；可在备份页打开「包含图片」，把图片一起加密（单张 ≤3MB，总计 ≤30MB），文件会明显变大。",
    },
    FaqItem {
        title: "怎么换主题色和应用图标？",
        answer: "「设置 → 显示与主题 → 主题色」可选六套强调色，选中立即生效；「应用图标」可切换默认 / 玻璃 / 单色三种风格，切换后桌面可能需要重新添加图标才刷新。",
    },
    FaqItem {
        title: "隐私空间怎么更安全？",
        answer: "在「设置 → 隐私记忆」里可设置独立隐私密码和诱饵 PIN。隐私页会禁止截屏、在最近任务中隐藏预览，切到后台自动上锁；诱饵 PIN 会进入空白隐私页。",
    },
];
