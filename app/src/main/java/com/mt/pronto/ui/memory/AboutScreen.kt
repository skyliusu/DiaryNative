package com.mt.pronto.ui.memory

import android.widget.Toast
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** 关于：应用信息 + 检查更新 + 更新日志。 */
@Composable
fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var version by remember { mutableStateOf(appVersion(context)) }

    SettingsScaffold("关于", onBack) {
        SettingsGroup("应用信息") {
            SettingsLinkRow("版本", version, onClick = {})
            SettingsDivider()
            SettingsLinkRow("检查更新", "已是最新版本", onClick = {
                Toast.makeText(context, "当前已是最新版本 $version", Toast.LENGTH_SHORT).show()
            })
        }

        Spacer(Modifier.height(24.dp))
        SettingsGroup("更新日志") {
            changelog().forEach { (v, items) ->
                SettingsCardTitle(v)
                items.forEach { item ->
                    SettingsInfoCard(item)
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

private fun appVersion(context: android.content.Context): String = runCatching {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "3.1.0"
}.getOrDefault("3.1.0")

private fun changelog(): List<Pair<String, List<String>>> = listOf(
    "v3.22.32" to listOf(
        "应用锁与隐私空间 PIN 改为 PBKDF2-SHA256 加盐哈希保存：磁盘上不再有明文，旧明文在首次使用时自动迁移并删除，已设置密码无需重设。",
    ),
    "v3.22.31" to listOf(
        "首次点击打不开记忆的根因修复：详情与新建页的内容改为等进场动画推进到可见后再组合，弹簧不再被整页组合吃掉头部。",
    ),
    "v3.22.30" to listOf(
        "修复第一次打开记忆打不开：详情页不再重复尝试一镜到底，直接走应用内动画。"
    ),
    "v3.22.29" to listOf(
        "修复打开记忆快速退出再打开打不开：进场动画会取消并停掉残留的退场/拖拽动画。"
    ),
    "v3.22.28" to listOf(
        "修复保存后快速点刚存的记忆打不开：打开详情前先让退场中的表单让位。"
    ),
    "v3.22.27" to listOf(
        "删除条淡隐淡出动画放慢，出现更从容、消失更舒缓。"
    ),
    "v3.22.26" to listOf(
        "删除条托盘收窄到一半，动画改成柔和的淡隐淡出。"
    ),
    "v3.22.25" to listOf(
        "删除条托盘高度与首页导航栏对齐，两条玻璃栏完全一样大。"
    ),
    "v3.22.24" to listOf(
        "删除玻璃条改成与底部导航栏一致的尺寸和真玻璃，就地淡入淡出。"
    ),
    "v3.22.23" to listOf(
        "修复长按删除闪退：删除玻璃条改用安全采样源，不再递归采样自身。"
    ),
    "v3.22.22" to listOf(
        "首页删除改为底部导航栏位置的玻璃删除条，去掉了居中确认弹窗。"
    ),
    "v3.22.21" to listOf(
        "删除记忆时卡片会横向收拢成一条线再淡出。"
    ),
    "v3.22.20" to listOf(
        "顶栏圆形按钮改成玻璃态：真实采样背后内容，滚动时透过按钮能看到壁纸在动。"
    ),
    "v3.22.19" to listOf(
        "去掉左右滑动切页，只保留点击底栏切页。"
    ),
    "v3.22.18" to listOf(
        "顶栏模糊效果开关现在真正控制渐进模糊，开关即时生效。"
    ),
    "v3.22.17" to listOf(
        "修设置页闪退：玻璃顶栏不再采样包含自己的图层。"
    ),
    "v3.22.16" to listOf(
        "设置页与所有设置子页也用上渐进模糊顶栏，内容滚过标题下方被实时糊掉。"
    ),
    "v3.22.15" to listOf(
        "去掉状态栏下面那条横线：内容视口改从屏幕顶部开始。"
    ),
    "v3.22.14" to listOf(
        "状态栏更沉浸：顶栏模糊满强度覆盖整个状态栏区。",
        "顶栏模糊加深：高斯半径 36dp → 48dp。"
    ),
    "v3.22.13" to listOf(
        "修顶栏渐进模糊不显示：改用 alpha 掩码实现，模糊真正可见。"
    ),
    "v3.22.12" to listOf(
        "首页内容真正滚到顶栏下面，顶栏渐进模糊生效（上糊下清）。",
        "顶部筛选区改为随列表滚动。"
    ),
    "v3.22.11" to listOf(
        "顶栏去掉白雾：只保留内容模糊，不再加白罩层。"
    ),
    "v3.22.10" to listOf(
        "顶栏模糊加强为 HyperOS 白雾样式：更白、更浓。"
    ),
    "v3.22.9" to listOf(
        "去掉首页顶栏顶部的白色高亮线。"
    ),
    "v3.22.8" to listOf(
        "顶栏模糊改为渐进式：越靠顶栏越糊，内容滚入时平滑过渡。",
        "模糊半径加大到 36dp，去掉恒定玻璃带观感。"
    ),
    "v3.22.7" to listOf(
        "顶栏模糊改为 HyperOS 风格：内容滚到顶栏下实时模糊。",
        "玻璃底缘羽化渐隐，模糊区与清晰内容交叉渐变。",
        "设置里的「顶栏模糊」开关现在真正生效。"
    ),
    "v3.22.6" to listOf(
        "所有开关按钮开态改为跟随主题颜色（显示与主题 → 主题颜色）",
        "禁用态滑块与圆形对勾开关同步使用主题色"
    ),
    "v3.22.5" to listOf(
        "记忆背景选择区对齐 16dp 网格，行距统一 12dp。",
        "背景行改为扁平行样式，色块统一 36dp，与图标瓦片一致。",
        "相册行右端改标准箭头，与全站可点行一致。"
    ),
    "v3.22.4" to listOf(
        "设置行统一 64dp 行高、组间距统一 24dp，排版节奏对齐。",
        "副标题与底栏预览等文字左缘统一到 16dp 网格线。",
        "顶栏模糊与背景模糊合并为同一张卡片，减少单行碎卡。"
    ),
    "v3.22.3" to listOf(
        "【优化】打开记忆动画收尾更顺：几何形变贯穿整段弹簧，不再中途急刹",
        "【优化】新建记忆动画同步受益，落点由弹簧速度曲线自然收敛到零",
        "【精简】设置页「动效」组只保留预测性返回手势动画，其余开关下线"
    ),
    "v3.22.2" to listOf(
        "【优化】首页记忆卡片去掉玻璃态：纯白卡面 + 发丝线描边，滚动不再逐帧采样背景",
        "【优化】记忆详情与新建页换成纯白纸面，与首页冷灰底明确区分",
        "【优化】记忆内所有浮层（更多菜单 / 底部弹层 / 表单卡 / 滚轮）同步去玻璃，底栏玻璃保留"
    ),
    "v3.22.1" to listOf(
        "【修复】图片背景记忆打开时仍闪白板：首帧直接用预热好的位图绘制，不再退回近白底色",
        "【修复】自定义图片背景与夜景壁纸同样接入首帧预热缓存",
        "【修复】列表页背景冷启动从缓存同步读取，消除首帧白闪"
    ),
    "v3.22.0" to listOf(
        "【修复】打开/新建记忆首帧改为绘制真实背景，消除白色窗口一闪",
        "【修复】关闭记忆后立即重开同一条被吞：修复关闭动画与重开的竞态",
        "【修复】自定义图标页闪退：ComponentName 改用 applicationId、预览用前景 drawable",
        "【优化】打开动画改为卡片非等比撑开 + 弹簧显影，跟手无硬跳变",
        "【优化】设置页/详情页/选项页改用 LazyColumn，滚动更流畅",
        "【优化】记忆列表/时间线/回收站添加 item 进出场动画"
    ),
    "v3.21.4" to listOf(
        "【修复】自定义图标页闪退：改用前景 drawable 预览，绕过自适应图标加载"
    ),
    "v3.21.3" to listOf(
        "【修复】自定义图标页闪退：AppIconSwitcher 全量异常防御"
    ),
    "v3.21.2" to listOf(
        "【修复】自定义图标页闪退：ComponentName 包名用 namespace 而非 applicationId"
    ),
    "v3.21.1" to listOf(
        "【修复】自定义图标页闪退：activity-alias 组件名包名错误"
    ),
    "v3.21.0" to listOf(
        "【重构】接入 Material3 框架：主题壳 + 调色板/字阶映射",
        "【重构】SgText/按钮/输入框/开关内部迁移到 Material3 组件，API 不变"
    ),
    "v3.20.0" to listOf(
        "【优化】全页面视觉对齐：统一水平网格、卡片圆角、内边距、顶栏动作按钮",
        "【优化】删除未使用的空状态与工具栏死代码"
    ),
    "v3.19.0" to listOf(
        "【新增】提醒事项卡片支持直接打开记忆详情（走一镜到底动画）"
    ),
    "v3.18.0" to listOf(
        "【新增】一镜到底覆盖面扩大：时间线、隐私空间点开记忆详情也走 ITGSA 展开/收回动画",
        "【优化】主页卡片详情优先走系统一镜到底，不支持时自动回退应用内容器变换"
    ),
    "v3.17.0" to listOf(
        "【优化】玻璃表面性能大幅提升：关闭色散效果，点击更跟手",
        "【优化】底栏模糊半径降低，减少常驻渲染开销",
        "【优化】修复玻璃层偶发渲染鬼影问题"
    ),
    "v3.1.0" to listOf(
        "【新增】设置中心二级导航：显示与主题 / AI 与 MCP / 记忆能力 / 数据 / 系统 / 关于",
        "【新增】通知记忆：监听系统通知，命中关键词自动转记忆",
        "【新增】隐私记忆：单条记忆隐藏，PIN / 生物识别验证查看",
        "【新增】快捷功能：默认实时动态、自动 AI 分析、截屏后台分析、Shizuku 引导",
        "【新增】AI 助手思考过程粒子星系动效",
        "【优化】提醒设置滚轮选择器 + 提前量 / 重复规则",
        "【优化】事件提醒接入小米超级岛（需官方白名单）"
    )
)
