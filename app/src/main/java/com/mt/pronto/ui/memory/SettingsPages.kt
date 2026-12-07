package com.mt.pronto.ui.memory

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mt.pronto.AgentPrefs
import com.mt.pronto.R
import com.mt.pronto.SettingsPrefs
import com.mt.pronto.data.db.GroupEntity
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.SgIcon
import com.mt.pronto.ui.SgIcons
import com.mt.pronto.ui.SgShape
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.SuperellipseShape
import com.mt.pronto.ui.sgInteractive
import com.mt.pronto.viewmodel.MemoryViewModel

/* ----------------------------------------------------------------------------
 * 设置 · 二级页面集合（对齐「大狗记」设置页的分类层级）
 * ------------------------------------------------------------------------- */

/** 主题色：六套预设，选中即写入 SettingsPrefs 并由 SgTheme 实时换色。 */
@Composable
fun ThemeColorScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var current by remember { mutableStateOf(SettingsPrefs.themeColor(context)) }

    SettingsScaffold("主题色", onBack, subtitle = "选择后立即生效，莫奈取色开启时以系统壁纸配色为准") {
        SettingsGroup("强调色") {
            SettingsPrefs.themeColorNames.forEachIndexed { index, (key, label) ->
                if (index > 0) SettingsDivider()
                ThemeColorRow(
                    label = label,
                    selected = key == current,
                    onClick = {
                        current = key
                        SettingsPrefs.setThemeColor(context, key)
                    }
                )
            }
        }
        Spacer(Modifier.height(24.dp))
        SettingsInfoCard("主题色只影响强调色与高亮元素，界面底色保持中性，避免彩色底衬影响阅读。")
    }
}

@Composable
private fun ThemeColorRow(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = LocalSgColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .sgInteractive(shape = SgShape.small, semanticRole = null, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SgText(label, SgTextRole.BodyLarge, colors.onSurface, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        if (selected) {
            SgIcon(SgIcons.Check, null, tint = colors.accent, size = 18.dp)
        }
    }
}

/** 应用图标：分组大图标网格 + 真正切换（activity-alias + setComponentEnabledSetting）。 */
@Composable
fun AppIconScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var current by remember { mutableStateOf(com.mt.pronto.AppIconSwitcher.current(context)) }

    SettingsScaffold("自定义图标", onBack) {
        SettingsPrefs.appIconNames.forEachIndexed { index, (key, label) ->
            if (index > 0) Spacer(Modifier.height(24.dp))
            SettingsGroup(label) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    AppIconTile(
                        resId = when (key) {
                            // 用前景 drawable 而非 mipmap 自适应图标，
                            // 避免 painterResource 加载 adaptive-icon XML 在部分设备上崩溃
                            SettingsPrefs.ICON_GLASS -> R.drawable.ic_launcher_glass_foreground
                            SettingsPrefs.ICON_MONO -> R.drawable.ic_launcher_monochrome
                            // 默认图标同样用纯位图前景 drawable，绝不加载 mipmap 的自适应图标 XML：
                            // painterResource 解析 adaptive-icon 在部分 HyperOS/小米桌面会抛异常闪退。
                            else -> R.drawable.ic_launcher_foreground
                        },
                        selected = key == current,
                        onClick = {
                            current = key
                            SettingsPrefs.setAppIcon(context, key)
                            com.mt.pronto.AppIconSwitcher.apply(context, key)
                        }
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        SgText(
            "更换后桌面图标可能需要几秒钟到几分钟才能更新",
            role = SgTextRole.Label,
            color = LocalSgColors.current.onSurfaceTertiary,
            modifier = Modifier.padding(horizontal = 20.dp)
        )
    }
}

/** 图标预览瓦片：88dp 圆角图标 + 选中右下角勾。 */
@Composable
private fun AppIconTile(resId: Int, selected: Boolean, onClick: () -> Unit) {
    val colors = LocalSgColors.current
    Box(
        modifier = Modifier
            .size(88.dp)
            .clip(SuperellipseShape(22.dp))
            .sgInteractive(
                shape = SuperellipseShape(22.dp),
                semanticRole = androidx.compose.ui.semantics.Role.RadioButton,
                pressedScale = 0.94f,
                onClick = onClick
            )
    ) {
        Image(
            painter = painterResource(resId),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit
        )
        if (selected) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(22.dp)
                    .clip(SgShape.full)
                    .background(colors.action),
                contentAlignment = Alignment.Center
            ) {
                SgIcon(SgIcons.Check, null, tint = colors.onAction, size = 13.dp)
            }
        }
    }
}

/** 通知记忆：监听通知生成记忆的总开关与规则。 */
@Composable
fun NotificationMemoryScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var on by remember { mutableStateOf(AgentPrefs.notificationMemoryOn(context)) }
    var separate by remember { mutableStateOf(AgentPrefs.notificationMemorySeparate(context)) }
    var keywords by remember { mutableStateOf(AgentPrefs.notificationKeywords(context)) }

    SettingsScaffold("通知记忆", onBack, subtitle = "从通知里自动捕捉值得记住的内容") {
        SettingsGroup("开关") {
            SettingsSwitchRow(
                title = "启用通知记忆",
                subtitle = "需要授予通知使用权，否则无法读取通知内容",
                checked = on,
                onCheckedChange = {
                    on = it
                    AgentPrefs.setNotificationMemoryOn(context, it)
                }
            )
            SettingsDivider()
            SettingsSwitchRow(
                title = "独立空间存放",
                subtitle = "通知生成的记忆与手动记录分开",
                checked = separate,
                enabled = on,
                onCheckedChange = {
                    separate = it
                    AgentPrefs.setNotificationMemorySeparate(context, it)
                }
            )
        }
        Spacer(Modifier.height(24.dp))
        SettingsGroup("关键词") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                SgText(
                    "只记录包含这些词的通知",
                    SgTextRole.BodyLarge,
                    color = LocalSgColors.current.onSurface,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(8.dp))
                com.mt.pronto.ui.SgTextField(
                    value = keywords,
                    onValueChange = {
                        keywords = it
                        AgentPrefs.setNotificationKeywords(context, it)
                    },
                    placeholder = "用逗号分隔，例如：快递,航班,会议",
                    singleLine = true
                )
            }
        }
        Spacer(Modifier.height(24.dp))
        SettingsInfoCard("通知记忆完全在本机处理，不会上传任何通知内容。")
    }
}

/** 分组排序：把分组按使用频率重新排。 */
@Composable
fun GroupOrderScreen(viewModel: MemoryViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val groups by viewModel.groups.collectAsState()
    var ordered by remember { mutableStateOf<List<GroupEntity>>(emptyList()) }

    // 首次拿到分组时按已保存顺序排序
    if (ordered.isEmpty() && groups.isNotEmpty()) {
        val saved = SettingsPrefs.groupOrder(context)
        ordered = if (saved.isEmpty()) groups else groups.sortedBy {
            val i = saved.indexOf(it.id)
            if (i >= 0) i else Int.MAX_VALUE
        }
    }

    fun persist(list: List<GroupEntity>) {
        ordered = list
        SettingsPrefs.setGroupOrder(context, list.map { it.id })
    }

    SettingsScaffold("分组排序", onBack, subtitle = "排序会用在首页分组入口与分组页列表") {
        if (ordered.isEmpty()) {
            SettingsGroup("分组") {
                Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                    SgText("还没有分组", SgTextRole.Body, color = LocalSgColors.current.onSurfaceSecondary)
                }
            }
        } else {
            SettingsGroup("分组") {
                ordered.forEachIndexed { index, group ->
                    if (index > 0) SettingsDivider()
                    OrderRow(
                        title = group.name.ifBlank { "未命名分组" },
                        canUp = index > 0,
                        canDown = index < ordered.lastIndex,
                        onUp = {
                            val list = ordered.toMutableList()
                            list.add(index - 1, list.removeAt(index))
                            persist(list)
                        },
                        onDown = {
                            val list = ordered.toMutableList()
                            list.add(index + 1, list.removeAt(index))
                            persist(list)
                        }
                    )
                }
            }
        }
    }
}

/** 排序行：左侧图标 + 标题（可带副标题）+ 右侧上下箭头（等价于拖拽手柄）。 */
@Composable
private fun OrderRow(
    title: String,
    canUp: Boolean,
    canDown: Boolean,
    onUp: () -> Unit,
    onDown: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    subtitle: String? = null
) {
    val colors = LocalSgColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(SuperellipseShape(10.dp))
                    .background(colors.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                SgIcon(icon, null, tint = colors.onSurfaceSecondary, size = 18.dp)
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            SgText(title, SgTextRole.BodyLarge, colors.onSurface, fontWeight = FontWeight.SemiBold)
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                SgText(subtitle, SgTextRole.Label, color = colors.onSurfaceSecondary)
            }
        }
        OrderButton(SgIcons.ArrowUpward, "上移", canUp, onUp)
        Spacer(Modifier.width(8.dp))
        OrderButton(SgIcons.ArrowDownward, "下移", canDown, onDown)
    }
}

@Composable
private fun OrderButton(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = LocalSgColors.current
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(SuperellipseShape(11.dp))
            .background(colors.surfaceVariant)
            .then(
                if (enabled) Modifier.sgInteractive(shape = SuperellipseShape(11.dp), semanticRole = null, onClick = onClick)
                else Modifier
            ),
        contentAlignment = Alignment.Center
    ) {
        SgIcon(icon, desc, tint = if (enabled) colors.onSurface else colors.onSurfaceTertiary, size = 16.dp)
    }
}

/** 底栏排序：与个性化页的底栏设置同源，这里只做顺序。 */
@Composable
fun TabOrderScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var tabs by remember { mutableStateOf(parseBottomBarTabs(AgentPrefs.bottomBarTabs(context))) }

    fun persist(list: List<MemoryPage>) {
        tabs = list
        AgentPrefs.setBottomBarTabs(context, list.joinToString(",") { it.name })
    }

    SettingsScaffold("自定义底栏", onBack) {
        SettingsGroup("功能开关") {
            SettingsSwitchRow(
                title = "显示提醒事项",
                checked = tabs.contains(MemoryPage.REMINDERS),
                onCheckedChange = { on ->
                    val next = if (on) tabs + MemoryPage.REMINDERS else tabs - MemoryPage.REMINDERS
                    if (next.isNotEmpty()) persist(MemoryPage.entries.filter { it in next })
                }
            )
        }
        SgText(
            "关闭后将隐藏底栏中的提醒事项标签页",
            role = SgTextRole.Label,
            color = LocalSgColors.current.onSurfaceTertiary,
            modifier = Modifier.padding(start = 20.dp, top = 8.dp, end = 20.dp)
        )

        Spacer(Modifier.height(24.dp))
        SettingsGroup("底栏排序") {
            tabs.forEachIndexed { index, page ->
                if (index > 0) SettingsDivider()
                OrderRow(
                    title = page.label,
                    canUp = index > 0,
                    canDown = index < tabs.lastIndex,
                    icon = page.icon,
                    subtitle = if (index == 0) "默认启动页" else null,
                    onUp = {
                        val list = tabs.toMutableList()
                        list.add(index - 1, list.removeAt(index))
                        persist(list)
                    },
                    onDown = {
                        val list = tabs.toMutableList()
                        list.add(index + 1, list.removeAt(index))
                        persist(list)
                    }
                )
            }
        }
        SgText(
            "用上下箭头调整标签页顺序",
            role = SgTextRole.Label,
            color = LocalSgColors.current.onSurfaceTertiary,
            modifier = Modifier.padding(start = 20.dp, top = 8.dp, end = 20.dp)
        )
        Spacer(Modifier.height(4.dp))
        SgText(
            "排在第一位的标签页将作为应用启动时的默认页面",
            role = SgTextRole.Label,
            color = LocalSgColors.current.onSurfaceTertiary,
            modifier = Modifier.padding(horizontal = 20.dp)
        )
    }
}

private fun parseBottomBarTabs(raw: String): List<MemoryPage> {
    val list = raw.split(",").mapNotNull { name ->
        MemoryPage.entries.firstOrNull { it.name == name.trim() }
    }
    return if (list.isEmpty()) MemoryPage.entries.toList() else list
}

/** 快捷功能：新建记忆弹层里露出哪些快捷键。 */
@Composable
fun QuickFeaturesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var selected by remember { mutableStateOf(SettingsPrefs.quickFeatures(context).toSet()) }

    val catalog = listOf(
        "new" to "新建记忆",
        "timeline" to "时间轴",
        "search" to "全局搜索",
        "privacy" to "隐私空间"
    )

    fun toggle(key: String) {
        val next = if (key in selected) selected - key else selected + key
        selected = next
        SettingsPrefs.setQuickFeatures(context, next.toList())
    }

    SettingsScaffold("快捷功能", onBack, subtitle = "选中后会出现在首页快捷入口") {
        SettingsGroup("可用快捷入口") {
            catalog.forEachIndexed { index, (key, label) ->
                if (index > 0) SettingsDivider()
                SettingsSwitchRow(
                    title = label,
                    checked = key in selected,
                    onCheckedChange = { toggle(key) }
                )
            }
        }
    }
}

/** 更新设置：检查更新 / 更新提醒 / Beta 通道。 */
@Composable
fun UpdateSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var remind by remember { mutableStateOf(SettingsPrefs.updateRemind(context)) }
    var beta by remember { mutableStateOf(SettingsPrefs.betaChannel(context)) }
    var checking by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }

    SettingsScaffold("更新设置", onBack) {
        SettingsGroup("版本") {
            SettingsLinkRow(
                title = if (checking) "正在检查…" else "检查更新",
                subtitle = result ?: "当前版本 ${com.mt.pronto.BuildConfig.VERSION_NAME}",
                onClick = {
                    if (!checking) {
                        checking = true
                        result = "拾光是目前最新版本"
                    }
                }
            )
            SettingsDivider()
            SettingsSwitchRow(
                title = "更新提醒",
                subtitle = "有新版本时在启动后提示",
                checked = remind,
                onCheckedChange = {
                    remind = it
                    SettingsPrefs.setUpdateRemind(context, it)
                }
            )
            SettingsDivider()
            SettingsSwitchRow(
                title = "Beta 版更新",
                subtitle = "优先收到未稳定版本，可能存在问题",
                checked = beta,
                onCheckedChange = {
                    beta = it
                    SettingsPrefs.setBetaChannel(context, it)
                }
            )
        }
        Spacer(Modifier.height(24.dp))
        SettingsInfoCard("拾光为本地优先应用，更新包需要手动安装；更新不会删除已有记忆。")
    }
}

/** 更新日志。 */
@Composable
fun ChangelogScreen(onBack: () -> Unit) {
    val entries = listOf(
        "3.22.32 · 密码改为加密存储" to listOf(
            "应用锁与隐私空间 PIN 改为加盐哈希保存，磁盘上不再有明文；已设置的 PIN 无需重设，升级后首次解锁时自动迁移。",
        ),
        "3.22.31 · 修复首次点击打不开" to listOf(
            "详情与新建页等进场动画可见后再组合整页，首次点击即可打开。",
        ),
        "3.22.30 · 修复首次打开记忆" to listOf(
            "详情页不再重复尝试一镜到底，第一次点击即可打开。"
        ),
        "3.22.29 · 修复快速退出再打开" to listOf(
            "进场动画会取消残留退场，详情不再停在缩起状态。"
        ),
        "3.22.28 · 修复保存后快速打开详情" to listOf(
            "编辑弹层退场动画不再遮挡刚打开的新记忆详情。"
        ),
        "3.22.27 · 淡隐淡出放慢" to listOf(
            "删除条淡隐淡出动画放慢，出现更从容、消失更舒缓。"
        ),
        "3.22.26 · 删除条收窄淡隐" to listOf(
            "删除条托盘收窄到一半，动画改成柔和的淡隐淡出。"
        ),
        "3.22.25 · 删除条等高导航栏" to listOf(
            "删除条托盘高度与首页导航栏对齐，两条完全一样大。"
        ),
        "3.22.24 · 删除条对齐导航栏" to listOf(
            "尺寸与材质和底部导航栏完全一致，改为真玻璃就地淡入淡出。"
        ),
        "3.22.23 · 修复长按删除闪退" to listOf(
            "删除玻璃条不再采样包含自身的图层，避免递归崩溃。"
        ),
        "3.22.22 · 删除玻璃条" to listOf(
            "长按记忆后在导航栏位置浮出玻璃删除条，去掉了居中确认弹窗。"
        ),
        "3.22.21 · 删除收拢动画" to listOf(
            "删除时卡片横向收拢成细线并淡出。"
        ),
        "3.22.20 · 顶栏按钮玻璃态" to listOf(
            "返回、搜索、列表、更多等顶栏圆钮改为真实玻璃，滚动时采样背后内容。"
        ),
        "3.22.19 · 去掉滑动切页" to listOf(
            "切页只保留点击底栏，移除左右滑动手势。"
        ),
        "3.22.18 · 模糊开关生效" to listOf(
            "顶栏模糊效果开关接上渐进模糊。"
        ),
        "3.22.17 · 修复设置页闪退" to listOf(
            "顶栏玻璃改为与采样层平级，不再递归采样自身。"
        ),
        "3.22.16 · 设置页渐进模糊顶栏" to listOf(
            "设置主页与每个设置子页都换成悬浮模糊顶栏，上滑时内容在标题下方渐隐。"
        ),
        "3.22.15 · 去掉状态栏下的横线" to listOf(
            "内容视口改从屏幕顶部开始，顶栏模糊不再在状态栏下沿留下一条硬边。"
        ),
        "3.22.14 · 状态栏沉浸 + 模糊加深" to listOf(
            "状态栏更沉浸：顶栏模糊满强度覆盖整个状态栏区。",
            "顶栏模糊加深：高斯半径 36dp → 48dp。"
        ),
        "3.22.13 · 顶栏模糊修好" to listOf(
            "修顶栏渐进模糊不显示：改用 alpha 掩码实现，模糊真正可见。"
        ),
        "3.22.12 · 顶栏渐进模糊生效" to listOf(
            "首页内容真正滚到顶栏下面，顶栏渐进模糊生效（上糊下清）。",
            "顶部筛选区改为随列表滚动。"
        ),
        "3.22.11 · 顶栏纯模糊" to listOf(
            "去掉白雾，顶栏只保留模糊效果。"
        ),
        "3.22.10 · 顶栏 HyperOS 白雾" to listOf(
            "顶栏白雾更白更浓，对齐 HyperOS 观感。"
        ),
        "3.22.9 · 去顶栏白线" to listOf(
            "去掉首页顶栏顶部的白色高亮线。"
        ),
        "3.22.8 · 顶栏渐进模糊" to listOf(
            "越靠顶栏越模糊，内容滚入时平滑渐进。",
            "模糊半径加大到 36dp，去掉恒定玻璃带。"
        ),
        "3.22.7 · 顶栏 HyperOS 玻璃" to listOf(
            "内容滚到顶栏下实时模糊，HyperOS 同款通透感。",
            "玻璃底缘羽化渐隐，不再是一条硬切线。",
            "显示与主题的「顶栏模糊」开关现在真正生效。"
        ),
        "3.22.6 · 开关跟随主题色" to listOf(
            "所有开关按钮开态改为跟随设置里的主题颜色。",
            "禁用态滑块与圆形对勾开关同步更新。"
        ),
        "3.22.5 · 记忆背景对齐" to listOf(
            "记忆背景选择区对齐 16dp 网格，行距统一 12dp。",
            "背景行改为扁平行样式，色块统一 36dp，与图标瓦片一致。",
            "相册行右端改标准箭头，与全站可点行一致。"
        ),
        "3.22.4 · 设置排版对齐" to listOf(
            "设置行统一 64dp 行高、组间距统一 24dp，分隔节奏一致。",
            "文字左缘统一 16dp 网格：页级副标题、底栏预览、FAQ、图标行。",
            "顶栏模糊与背景模糊合并为同一张卡片，减少单行碎卡。"
        ),
        "3.22.3 · 打开动画更顺" to listOf(
            "打开记忆：几何形变与弹簧同进度，收尾连续无跳变",
            "新建记忆：同一条弹簧曲线，落点速度自然收敛",
            "设置页动效组精简，只留预测性返回手势动画"
        ),
        "3.22.2 · 去玻璃 + 纯白记忆" to listOf(
            "首页记忆卡片改纯白卡面 + 发丝线描边，去掉玻璃采样",
            "记忆详情与新建页背景改纯白，与首页冷灰底区分",
            "记忆内浮层（菜单 / 弹层 / 表单 / 滚轮）同步去玻璃，底栏玻璃保留"
        ),
        "3.22.1 · 白板修复" to listOf(
            "图片背景记忆打开时不再闪近白白板，首帧直接绘制真实照片",
            "自定义图片背景与夜景壁纸接入首帧预热缓存",
            "列表页背景冷启动同步读缓存，消除首帧白闪"
        ),
        "3.22 · 动画与修复" to listOf(
            "打开/新建记忆首帧绘制真实背景，消除白色窗口一闪",
            "修复关闭记忆后立即重开同一条被吞的竞态",
            "修复自定义图标页闪退（包名与预览图标）",
            "打开动画改为卡片非等比撑开 + 弹簧显影",
            "设置页/详情页/选项页改用 LazyColumn，滚动更流畅",
            "列表添加 item 进出场动画（animateItem）"
        ),
        "3.21.4 · 图标预览修复" to listOf(
            "图标预览改用前景 drawable，绕过自适应图标加载崩溃"
        ),
        "3.21.3 · 图标页防御" to listOf(
            "AppIconSwitcher 全量异常防御，杜绝闪退"
        ),
        "3.21.2 · 图标页修复" to listOf(
            "修复自定义图标页闪退（ComponentName 包名错误）"
        ),
        "3.21.1 · 图标页修复" to listOf(
            "修复自定义图标页闪退（activity-alias 组件名包名错误）"
        ),
        "3.21 · Material3 重构" to listOf(
            "接入 Material3 MaterialTheme 主题壳，调色板与字阶自动映射",
            "SgText/按钮/输入框/开关内部迁移到 Material3 组件",
            "对外 API 完全不变，239 处调用零改动"
        ),
        "3.20 · 视觉对齐" to listOf(
            "设置页水平网格统一为 20dp，与内容页同网格",
            "卡片圆角统一 24dp、内边距统一 16dp",
            "顶栏动作按钮统一为标准 40dp 拟物钮",
            "删除未使用的空状态与工具栏死代码"
        ),
        "3.19 · 提醒可打开" to listOf(
            "提醒事项卡片新增「打开」按钮，直接查看记忆详情"
        ),
        "3.18 · 一镜到底扩面" to listOf(
            "时间线、隐私空间点开记忆详情也走 ITGSA 系统一镜到底",
            "主页卡片详情优先系统转场，不支持时自动回退应用内容器变换"
        ),
        "3.17 · 玻璃性能优化" to listOf(
            "关闭玻璃色散效果，shader 成本降三倍，点击更跟手",
            "底栏模糊半径 28dp → 16dp，减少常驻渲染开销",
            "修复玻璃层偶发渲染鬼影"
        ),
        "3.16 · 设置页分层" to listOf(
            "设置改为「分组 → 子页」二级结构，按用途收拢入口",
            "新增主题色、应用图标、通知记忆、分组排序、底栏排序",
            "新增更新设置、更新日志、调试、高级、快捷功能",
            "新增用户协议与隐私政策"
        ),
        "3.15 · 玻璃与照片背景" to listOf(
            "玻璃态改用真实背景采样（模糊 + 饱和 + 边缘折射）",
            "记忆背景换成内置实拍照片：云海 / 海面 / 沙丘",
            "卡片改大圆角半透悬浮，文字下方加可读性压暗"
        ),
        "3.14 · 表面系统重构" to listOf(
            "移除新拟态，统一为玻璃态表面引擎",
            "引入 Miuix 组件层"
        ),
        "3.13 · 去阴影" to listOf(
            "全应用去掉投影，浮起感改由明暗渐变承担"
        )
    )

    SettingsScaffold("更新日志", onBack) {
        entries.forEachIndexed { index, (title, lines) ->
            if (index > 0) Spacer(Modifier.height(24.dp))
            SettingsGroup(title) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                    lines.forEachIndexed { i, line ->
                        if (i > 0) Spacer(Modifier.height(6.dp))
                        SgText("· $line", SgTextRole.Body, color = LocalSgColors.current.onSurfaceSecondary)
                    }
                }
            }
        }
    }
}

/** 隐私政策。 */
@Composable
fun PrivacyPolicyScreen(onBack: () -> Unit) {
    LegalScreen(
        title = "隐私政策",
        onBack = onBack,
        sections = listOf(
            "数据存放" to "所有记忆、图片、分组与提醒默认保存在本机应用私有目录，不会上传到任何服务器。",
            "AI 功能" to "只有在你主动对话时，才会把当前问题与检索到的记忆片段发送给你配置的服务商；密钥保存在本机。",
            "通知记忆" to "通知内容在设备内解析，不含联网行为，可随时在设置里关闭。",
            "备份" to "加密备份由你自行选择存放位置（文件或自己的 WebDAV），拾光不参与传输。",
            "权限" to "通知使用权、相册、相机等权限仅在对应功能使用时申请，可随时在系统设置里收回。"
        )
    )
}

/** 用户协议。 */
@Composable
fun UserAgreementScreen(onBack: () -> Unit) {
    LegalScreen(
        title = "用户协议",
        onBack = onBack,
        sections = listOf(
            "服务说明" to "拾光是一款本地优先的个人日记与记忆管理应用，提供记录、整理、提醒与可选的 AI 辅助能力。",
            "你的内容" to "你创建的所有内容归你所有。应用不主张任何权利，也不会未经许可读取或传播。",
            "使用规范" to "请勿用本应用存储违法内容，或将其用于侵犯他人隐私的用途。",
            "免责" to "数据安全依赖你的设备与备份习惯，建议定期导出加密备份。",
            "变更" to "功能或条款调整时会在更新日志中说明。"
        )
    )
}

@Composable
private fun LegalScreen(title: String, onBack: () -> Unit, sections: List<Pair<String, String>>) {
    SettingsScaffold(title, onBack) {
        sections.forEachIndexed { index, (heading, body) ->
            if (index > 0) Spacer(Modifier.height(24.dp))
            SettingsGroup(heading) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                    SgText(body, SgTextRole.Body, color = LocalSgColors.current.onSurfaceSecondary)
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        SgText(
            text = "最后更新：2026-11",
            role = SgTextRole.Label,
            color = LocalSgColors.current.onSurfaceTertiary,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center
        )
    }
}
