package com.mt.pronto

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import androidx.navigation.compose.rememberNavController
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.toArgb
import com.mt.pronto.ui.memory.SharedViewTransition
import com.mt.pronto.ui.memory.MemoryDetailActivity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import com.mt.pronto.fairmemory.ROUTE_CHAT
import com.mt.pronto.fairmemory.ROUTE_EDITOR
import com.mt.pronto.fairmemory.ROUTE_HOME
import com.mt.pronto.fairmemory.SceneRestore
import com.mt.pronto.fairmemory.SceneStateRegistry
import com.mt.pronto.data.db.MemoryEntity
import com.mt.pronto.service.ShareIngestService
import com.mt.pronto.shared.ShareIntake
import com.mt.pronto.shared.SharePayload
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.LocalSgDark
import com.mt.pronto.ui.LocalSgTapOrigin
import com.mt.pronto.ui.PrimaryButton
import com.mt.pronto.ui.SgAnimatedPage
import com.mt.pronto.ui.SgCard
import com.mt.pronto.ui.SgIcon
import com.mt.pronto.ui.enableHighRefreshRate
import com.mt.pronto.ui.rememberReducedMotion
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.mt.pronto.ui.SgShape
import com.mt.pronto.ui.SgSpacing
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.SgTextField
import com.mt.pronto.ui.SgTheme
import com.mt.pronto.ui.navigation.ProntoNavHost
import com.mt.pronto.ui.motion.BackdropSink
import com.mt.pronto.ui.motion.MotionSpec
import com.mt.pronto.ui.motion.rememberDragDismissModifier
import com.mt.pronto.ui.motion.rememberPredictiveBackState
import com.mt.pronto.ui.motion.rememberPredictiveBackTransform
import com.mt.pronto.ui.theme.ProntoTheme
import com.mt.pronto.ui.brandBarBrush
import com.mt.pronto.ui.rectAround
import com.mt.pronto.ui.sgRecordTapOrigin
import com.mt.pronto.ui.transitionEnter
import com.mt.pronto.ui.transitionExit
import com.mt.pronto.ui.memory.AboutScreen
import com.mt.pronto.ui.memory.AiSettingsScreen
import com.mt.pronto.ui.memory.ConversationHistoryScreen
import com.mt.pronto.ui.memory.GroupsScreen
import com.mt.pronto.ui.memory.HelpScreen
import com.mt.pronto.ui.memory.MemoryBottomBar
import com.mt.pronto.ui.memory.MemoryBackgrounds
import com.mt.pronto.ui.memory.MemoryChatScreen
import com.mt.pronto.ui.memory.MemoryDetailScreen
import com.mt.pronto.ui.memory.MemoryHomeScreen
import com.mt.pronto.ui.memory.MemoryPage
import com.mt.pronto.ui.memory.MemorySettingsScreen
import com.mt.pronto.ui.memory.AppIconScreen
import com.mt.pronto.ui.memory.ChangelogScreen
import com.mt.pronto.ui.memory.GroupOrderScreen
import com.mt.pronto.ui.memory.NotificationMemoryScreen
import com.mt.pronto.ui.memory.PrivacyPolicyScreen
import com.mt.pronto.ui.memory.QuickFeaturesScreen
import com.mt.pronto.ui.memory.TabOrderScreen
import com.mt.pronto.ui.memory.ThemeColorScreen
import com.mt.pronto.ui.memory.UpdateSettingsScreen
import com.mt.pronto.ui.memory.UserAgreementScreen
import com.mt.pronto.ui.memory.NewMemorySheet
import com.mt.pronto.ui.memory.PersonalizationScreen
import com.mt.pronto.ui.memory.PrivacyMemoryScreen
import com.mt.pronto.ui.memory.PrivacySettingsScreen
import com.mt.pronto.ui.memory.RemindersScreen
import com.mt.pronto.ui.memory.TimelineScreen
import com.mt.pronto.ui.memory.BackupToolScreen
import com.mt.pronto.ui.memory.TrashScreen
import com.mt.pronto.backup.BackupManager
import com.mt.pronto.mcp.McpServerService
import com.mt.pronto.viewmodel.ChatViewModel
import com.mt.pronto.viewmodel.ConversationHistoryViewModel
import com.mt.pronto.viewmodel.MemoryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.mt.pronto.ui.SgIcons
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen

class MainActivity : FragmentActivity() {

    companion object {
        const val ACTION_NEW_MEMORY = "com.diary.app.action.NEW_MEMORY"
        const val ACTION_TIMELINE = "com.diary.app.action.TIMELINE"
        const val ACTION_SEARCH = "com.diary.app.action.SEARCH"
        const val ACTION_PRIVACY = "com.diary.app.action.PRIVACY"
        const val ACTION_TRASH = "com.diary.app.action.TRASH"
    }

    /** 桌面小组件 / 长按图标快捷方式带来的待处理动作（解锁后消费）。 */
    private val pendingAction = mutableStateOf<String?>(null)

    /** 待处理的系统分享载荷。Activity 级字段，跨锁屏保留，解锁后统一消费。 */
    private val pendingSharePayload = mutableStateOf<SharePayload?>(null)

    /** 原始分享 Intent：交给前台服务时需要原样的 action / extras / clipData。 */
    private var pendingShareIntent: Intent? = null

    /** 通知 / 超级岛深链待打开的记忆 id（查看详情）。 */
    private val pendingMemoryId = mutableStateOf<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        // 冷启动闪屏：Theme.Diary.Splash 只是「起始主题」，必须在 super.onCreate 之前
        // 装好 SplashScreen 才能把窗口背景交还给 postSplashScreenTheme（Theme.Diary），
        // 否则启动图会一直垫在内容下面、看起来像整页发白。
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setupEdgeToEdge()
        // 请求设备最高刷新率（120Hz 机型跑满，60Hz 机型自动跳过），让转场动画更跟手
        enableHighRefreshRate()
        handleShareIntent(intent)
        parseInboundMemoryId(intent)
        captureShortcutAction(intent)
        BackupManager.autoBackupOnLaunch(this)
        // 应用图标：把已保存的风格同步回系统（覆盖安装 / 清数据后 alias 可能回到默认）
        runCatching { AppIconSwitcher.apply(this, SettingsPrefs.appIcon(this)) }
        // P2-7：消费 app-rs 经 Provider 投递的写命令，落进 Room（Room 仍是唯一写者）。
        // 失败/无队列都静默，不阻断冷启动；不依赖 rust 库是否加载。
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                (application as? DiaryApplication)?.container?.rustCommandClient?.pullAndApply()
            }.onSuccess { report ->
                if (report != null && report.fetched > 0) {
                    Log.i("MainActivity", "rust commands: $report")
                }
            }.onFailure { Log.w("MainActivity", "rust commands failed: $it") }
        }

        setContent {
            ProntoTheme {
                val context = LocalContext.current
                val tapOrigin = LocalSgTapOrigin.current
                val navController = rememberNavController()
                var unlocked by remember { mutableStateOf(!AppLock.isEnabled(context)) }
                var biometricAttempted by remember { mutableStateOf(false) }

                // 根容器记录全窗口最近一次按下的位置：所有弹层 / 菜单据此从点击处展开
                Box(
                    Modifier
                        .fillMaxSize()
                        .then(
                            if (tapOrigin != null) Modifier.sgRecordTapOrigin(tapOrigin) else Modifier
                        )
                ) {
                    if (!unlocked) {
                        if (AppLock.useBiometric(context) && !biometricAttempted && BiometricHelper.isAvailable(context)) {
                            LaunchedEffect(Unit) { biometricAttempted = true }
                            BiometricHelper.authenticate(
                                activity = this@MainActivity,
                                onSuccess = {
                                    AppLock.refreshActivity(context)
                                    unlocked = true
                                },
                                onFallbackToPin = { /* 显示 PIN 解锁界面 */ }
                            )
                        }
                        AppLockScreen(
                            onUnlock = { AppLock.refreshActivity(context); unlocked = true }
                        )
                    } else {
                        AppLock.refreshActivity(context)
                        // 导航骨架：单 home 目的地原样包裹现有 MainShell，
                        // 现有浮层状态机 / BackHandler / 深链逻辑保持零改动。
                        ProntoNavHost(navController = navController) {
                            MainShell()
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 从后台 / 锁屏回来时系统可能已把帧率降回 60：重新请求设备最高刷新率
        enableHighRefreshRate()
        // Activity 已可见，启动 dataSync 前台服务不会被 Android 12+ 的后台限制拦截
        McpServerService.ensureRunning(this)
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                (application as? DiaryApplication)?.container?.rustCommandClient?.pullAndApply()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
        parseInboundMemoryId(intent)
        captureShortcutAction(intent)
    }

    private fun captureShortcutAction(intent: Intent?) {
        val action = intent?.action ?: return
        if (action.startsWith("com.diary.app.action.")) {
            pendingAction.value = action
        }
    }

    /** 解析通知 / 超级岛深链携带的 memory_id（查看详情）。 */
    private fun parseInboundMemoryId(intent: Intent?) {
        val id = intent?.getLongExtra("memory_id", 0L) ?: 0L
        if (id > 0) pendingMemoryId.value = id
    }

    /** 解析系统分享（图片 / 多图 / 文本链接），保留到解锁后消费。 */
    private fun handleShareIntent(intent: Intent?) {
        val payload = ShareIntake.parse(intent)
        if (!payload.isEmpty) {
            pendingSharePayload.value = payload
            pendingShareIntent = intent
        }
    }

    @Composable
    private fun MainShell() {
        val context = LocalContext.current
        val colors = LocalSgColors.current
        val density = LocalDensity.current
        val localView = LocalView.current
        val tapOrigin = LocalSgTapOrigin.current
        // 3.13.1：底栏改为纯白拟物条后不再采样页面内容，图层录制已移除（省一次逐帧捕获）
        val chatViewModel: ChatViewModel = viewModel()
        val memoryViewModel: MemoryViewModel = viewModel()
        val historyViewModel: ConversationHistoryViewModel = viewModel()

        var selectedPage by remember { mutableStateOf(MemoryPage.MEMORY) }
        // 整页级转场（页签切换、容器变换、全屏浮层）在动画期间明确向系统要 120Hz：
        // LTPO 会把「纯 scale/alpha」当成低负载内容停在 60Hz 出帧，
        // 观感就是「动画慢了但不够顺」。
        val frameBoost = com.mt.pronto.ui.rememberFrameRateBoost()
        // 双击底栏当前页签回顶：记录上一次点同一页签的时间戳，
        // 300ms 内二次点击视为双击。用时间窗判断，不额外注册手势。
        var lastTabTapAt by remember { mutableLongStateOf(0L) }
        // 每自增一次，当前页列表滚回顶部（自增而非布尔，保证连续双击都能触发）。
        var scrollTopRequest by remember { mutableIntStateOf(0) }
        // 切页转场标志：切页开始的瞬间置 true，动画时长后复位。
        // 底栏玻璃据此在转场期间降低模糊 / 跳过 AGSL 折射，避免逐帧重算 renderEffect 掉帧。
        // 时长取淡入淡出的**较大值**（AnimatedContent 的 enter/exit 是并行跑的，
        // 不是相加），用 max 才不会让玻璃降级状态比动画多延续一倍时间。
        var pageSwitching by remember { mutableStateOf(false) }
        LaunchedEffect(selectedPage) {
            pageSwitching = true
            // 页签切换是 AnimatedContent 的声明式转场，无法在动画协程里包 try/finally，
            // 这里改成「按已知时长请求 → 到点释放」：请求高刷覆盖整个可见转场期。
            frameBoost.request()
            delay(maxOf(MotionSpec.FADE_IN_MS, MotionSpec.FADE_OUT_MS).toLong())
            pageSwitching = false
            frameBoost.release()
        }
        // 底栏可见页签：点击切页与左右滑动切页共用同一份顺序。
        // 监听偏好变化：在设置里改完页签，底栏与滑动顺序立即生效，无需重启。
        var bottomBarTabsRaw by remember {
            mutableStateOf(com.mt.pronto.AgentPrefs.bottomBarTabs(context))
        }
        DisposableEffect(context) {
            val prefs = context.applicationContext
                .getSharedPreferences("agentdai_settings", android.content.Context.MODE_PRIVATE)
            val listener =
                android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                    if (key == "bottom_bar_tabs") {
                        bottomBarTabsRaw = com.mt.pronto.AgentPrefs.bottomBarTabs(context)
                    }
                }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
        }
        val bottomBarPages = remember(bottomBarTabsRaw) {
            val names = bottomBarTabsRaw
                .split(',').map { it.trim() }.filter { it.isNotBlank() }.toSet()
            MemoryPage.entries.filter { it.name in names }.ifEmpty { MemoryPage.entries.toList() }
        }
        // 页签被取消后当前页面可能不在底栏里：自动落到第一个可见页
        LaunchedEffect(bottomBarPages) {
            if (selectedPage !in bottomBarPages) {
                selectedPage = bottomBarPages.first()
            }
        }
        val haptics = LocalHapticFeedback.current
        // 上次被公平运行内存机制查杀时停在哪个页面，冷启动直接接续
        var chatOpen by remember { mutableStateOf(SceneRestore.shouldOpenChat()) }
        var historyOpen by remember { mutableStateOf(false) }
        var newMemoryOpen by remember { mutableStateOf(SceneRestore.shouldOpenEditor()) }
        var editMemory by remember { mutableStateOf<MemoryEntity?>(null) }
        // 系统分享进来的链接 / 图片：预填到「新建记忆」表单，不再进入 AI 助手
        var sharedDraftContent by remember { mutableStateOf("") }
        var sharedDraftImages by remember { mutableStateOf(emptyList<String>()) }
        // 被点击卡片的位置：传给编辑弹层 / 详情页做容器变换
        var cardOriginBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
        // 记忆详情页（阅读态）：从卡片展开；「编辑」再叠出 NewMemorySheet
        var detailMemory by remember { mutableStateOf<MemoryEntity?>(null) }
        var detailOriginBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
        // 独立的隐私记忆空间：PIN / 生物识别通过后进入，返回即退出
        var privacySpaceOpen by remember { mutableStateOf(false) }
        var privacyDecoy by remember { mutableStateOf(false) }
        var timelineOpen by remember { mutableStateOf(false) }
        var trashOpen by remember { mutableStateOf(false) }
        var backupOpen by remember { mutableStateOf(false) }

        // 现场数据：当前路由只在广播线程按需读取，不参与组合、不占 120Hz 帧预算
        val routeState = rememberUpdatedState(
            when {
                newMemoryOpen -> ROUTE_EDITOR
                chatOpen -> ROUTE_CHAT
                else -> ROUTE_HOME
            }
        )
        DisposableEffect(Unit) {
            SceneStateRegistry.setRouteProvider { routeState.value }
            onDispose { SceneStateRegistry.clearRouteProvider() }
        }

        // 没有显式传入点击元素 bounds 时，用最近一次真实按下的位置兜底，
        // 保证任何弹层都从手指落点展开，而不是从屏幕角落冒出来。
        fun recentTapRect(): androidx.compose.ui.geometry.Rect? =
            tapOrigin?.recent()?.rectAround(56.dp, density)

        /**
         * 用 ITGSA 一镜到底打开记忆详情页。
         *
         * 浮层（时间线 / 隐私空间 / 主页卡片）点开详情时优先走这条路：
         * 系统把卡片从点击处展开成全屏 MemoryDetailActivity，返回时精准收回原位。
         * 不支持 / 构造失败 / 启动异常 → 返回 false，调用方回退应用内浮层。
         *
         * @param boundsInWindow 被点击卡片的窗口坐标（null 则用最近按压位置兜底）
         */
        fun launchDetailWithItgsa(
            memory: com.mt.pronto.data.db.MemoryEntity,
            boundsInWindow: androidx.compose.ui.geometry.Rect?
        ): Boolean {
            if (!SharedViewTransition.isSupported()) return false
            val rect = boundsInWindow ?: recentTapRect() ?: return false
            return runCatching {
                SharedViewTransition.cancelCurrent()
                val radiusPx = with(density) { 25.dp.toPx() }
                val androidBounds = android.graphics.Rect(
                    rect.left.toInt(), rect.top.toInt(),
                    rect.right.toInt(), rect.bottom.toInt()
                )
                val sdkBounds = SharedViewTransition.toRequiredCoordinate(localView, androidBounds)
                val listBg = colors.bg.toArgb()
                val intent = MemoryDetailActivity.intent(
                    context = context,
                    memory = memory,
                    boundsInRequiredCoordinate = sdkBounds,
                    radiusPx = radiusPx,
                    listColor = listBg
                )
                val options = SharedViewTransition.buildOpenOptions(
                    localView, androidBounds, radiusPx, listBg
                ) ?: return false
                context.startActivity(intent, options)
                true
            }.getOrDefault(false)
        }

        // 编辑弹层的过渡进度（0 = 收起点，1 = 完全展开）：进入与退出共用，
        // 同时驱动主页背景的「缩小 + 上移 + 变暗」，形成 HyperOS 式卡片堆栈转场。
        val sheetScope = androidx.compose.runtime.rememberCoroutineScope()
        // 首帧信号：弹簧要等覆盖层真的画出第一帧再起跑。首帧要编 AGSL 玻璃
        // 着色器、分配整屏 backdrop 的 RenderNode，主线程能占掉 200~400ms；
        // 弹簧若从点击就按墙钟计时，等首帧画出来时进度已经跑到末尾，
        // 观感就是「点下去不动，然后啪一下整屏跳到位」。
        val sheetProgress = remember { androidx.compose.animation.core.Animatable(0f) }
        var sheetClosing by remember { mutableStateOf(false) }
        var sheetCloseJob by remember { mutableStateOf<Job?>(null) }
        val detailProgress = remember { androidx.compose.animation.core.Animatable(0f) }
        var detailClosing by remember { mutableStateOf(false) }
        var detailCloseJob by remember { mutableStateOf<Job?>(null) }
        // 每次「打开」都自增：即使重复点同一条记忆（id 不变）或重复点「+」，
        // effect 的 key 也会改变，保证进场动画重跑并取消可能仍在跑的关闭动画。
        // 旧实现用 detailMemory?.id / newMemoryOpen(Boolean) 作 key：关闭窗口内
        // 再点同一条时 key 不变，进场 effect 不重跑，旧关闭协程收尾又把状态清空，
        // 用户看到的就是「点了一次没反应，要点第二次」。
        var detailOpenTick by remember { mutableIntStateOf(0) }
        var sheetOpenTick by remember { mutableIntStateOf(0) }

        /**
         * 保存后快速点开刚存的记忆：若新建弹层的退场动画还在跑，立即取消并清状态。
         * 退场中的全屏表单 Z 序高于详情页浮层，不清掉会盖住刚打开的详情，
         * 表现就是「保存后快速点刚存的记忆打不开」。
         */
        fun dismissSheetBeforeDetail() {
            if (!newMemoryOpen && !sheetClosing) return
            sheetCloseJob?.cancel()
            sheetCloseJob = null
            sheetClosing = false
            newMemoryOpen = false
            editMemory = null
            cardOriginBounds = null
            sharedDraftContent = ""
            sharedDraftImages = emptyList()
            sheetScope.launch { sheetProgress.snapTo(0f) }
        }

        /** 应用内浮层打开详情的统一入口：先让退场中的表单让位，再取消详情自身的旧关闭。 */
        fun openDetailInApp(
            memory: com.mt.pronto.data.db.MemoryEntity,
            bounds: androidx.compose.ui.geometry.Rect?
        ) {
            dismissSheetBeforeDetail()
            // 同一条记忆已经在详情页（或正在展开）：直接返回，不要重开。
            // 重开意味着 detailOpenTick 自增 → 进场 effect 把 progress snapTo(0)
            // 重新起跑，用户看到的就是「闪一下又缩回去 / 点了没打开」——
            // 而列表在浮层展开过程中仍然能被点穿（见下面的触摸屏障），
            // 一次多余的点击就足以把动画从头再来一遍。这是「有概率第一次打不开」
            // 最直接的可复现路径：第一下点开、觉得没反应再点一下，第二下把动画重启了。
            val current = detailMemory
            if (current != null && current.id == memory.id && !detailClosing) return
            detailCloseJob?.cancel()
            detailCloseJob = null
            detailClosing = false
            detailMemory = memory
            detailOpenTick++
            detailOriginBounds = bounds ?: recentTapRect()
        }

        val reducedMotion = rememberReducedMotion()

        /**
         * 浮层（详情 / 新建表单）转场的「玻璃降级」开关。
         *
         * 转场的 300~450ms 里整页都在被缩放，而首页顶栏的 48dp 全宽实时模糊、
         * 底栏的 AGSL 折射、卡片阴影都还在按原强度逐帧重算——这三笔叠加起来，
         * 就是「动画变卡」的主体。转场期间把它们统一降到「只模糊、不折射、小半径」，
         * 转场结束自动恢复。
         *
         * 用 lambda 在绘制阶段读取，动画全程不触发重组。
         */
        val overlayTransitioning: () -> Boolean = remember {
            {
                val p = maxOf(sheetProgress.value, detailProgress.value)
                p > 0.001f && p < 0.995f
            }
        }

        /** 退出隐私空间：必须同步收起从隐私页打开的详情，避免详情页在隐私页背后残留。 */
        fun closePrivacySpace() {
            privacySpaceOpen = false
            privacyDecoy = false
            if (detailMemory != null) {
                detailCloseJob?.cancel()
                detailCloseJob = null
                detailClosing = false
                detailMemory = null
                detailOriginBounds = null
                sheetScope.launch { detailProgress.snapTo(0f) }
            }
        }

        LaunchedEffect(sheetOpenTick) {
            if (newMemoryOpen) {
                // 若上一次关闭动画还在跑，先取消它再开。
                // 旧实现用 !sheetClosing 直接跳过：关闭动画那 300ms 内的点击被吞掉，
                // 随后旧 coroutine 又把 newMemoryOpen 清成 false —— 用户看到的就是
                // 「点了一次没反应，要点第二次」。这里主动取消并复位，保证每一次点击都生效。
                if (sheetClosing) {
                    sheetCloseJob?.cancel()
                    sheetClosing = false
                }
                sheetProgress.snapTo(0f)
                if (reducedMotion) {
                    // 减少动态效果：直接就位，不播动画
                    sheetProgress.snapTo(1f)
                } else {
                    // 预热必须挪出关键路径。
                    // 旧实现在这里 await 解码 + 两帧空转，才 animateTo —— 点击到第一帧
                    // 之间有一段空白，等动画真正起步时弹簧已经跑掉了开头一小段，
                    // 观感就是「点下去没反应，然后突然弹出来」= 不跟手。
                    // 现在预热与动画并行：它只是「动画期间别再解码」的后台优化，
                    // 慢一点没关系，绝不能挡住起步。
                    launch {
                        com.mt.pronto.ui.prewarmEditorImages(editMemory?.images.orEmpty())
                        MemoryBackgrounds.prewarmScene(context, MemoryBackgrounds.current(context))
                    }
                    // 让表单先落地一帧，再起跑：两阶段内容把首帧压成了只有
                    // 容器表面色（廉价），但「真表单」是在下一帧组合+布局的——
                    // 一次全页成本。若弹簧与它同帧起跑，掉帧恰好落在速度最快的
                    // 头部，观感就是「一卡一卡地弹出来」。固定等一帧（≈8~16ms，
                    // 远低于可感知阈值）换掉整段动画的首拍掉帧。
                    // 与旧 FirstFrameSignal 的区别：那个 await 的是「画出信号」
                    // （超时 600ms、还多串两帧），延迟上界不可控；这里只有
                    // 一个固定帧，上界确定。
                    withFrameNanos { }
                    frameBoost.whileAnimating { sheetProgress.animateTo(
                        1f,
                        transitionEnter(),
                        initialVelocity = com.mt.pronto.ui.motion.MotionSpec.ENTER_INITIAL_VELOCITY
                    ) }
                }
            }
        }

        /** 关闭编辑弹层：先反向播收回动画，再真正移除。 */
        fun closeMemorySheet() {
            if (sheetClosing) return
            sheetClosing = true
            // 记录本次关闭对应的「打开代数」：退场动画期间用户可能又点了「+」或
            // 从详情进入编辑（tick 自增）。收尾时必须校验代数没变过才能清状态，
            // 否则会把刚写入的新编辑态清掉，进场 effect 读到 false 什么都不做 ——
            // 表现就是「刚关掉再点，要点第二次」。
            val openTickAtClose = sheetOpenTick
            sheetCloseJob = sheetScope.launch {
                if (!reducedMotion) {
                    // HyperOS 退场：更快的临界阻尼收敛，回程更干脆
                    frameBoost.whileAnimating {
                        sheetProgress.animateTo(
                            targetValue = 0f,
                            animationSpec = transitionExit()
                        )
                    }
                }
                if (sheetOpenTick == openTickAtClose) {
                    newMemoryOpen = false
                    editMemory = null
                    cardOriginBounds = null
                    sharedDraftContent = ""
                    sharedDraftImages = emptyList()
                    sheetClosing = false
                    sheetCloseJob = null
                }
            }
        }
        // 详情页进场：预热首图与背景，等两帧完成冷组合，再从卡片容器变换展开
        LaunchedEffect(detailOpenTick) {
            if (detailMemory != null) {
                // 同上：关闭动画未结束时又点开另一条记忆，必须取消旧关闭并立即展开新页，
                // 否则旧 coroutine 收尾时会把新打开的详情清空。这正是「有些记忆要点两次」。
                // 无条件清理（不再只看 detailClosing）：快速退出再打开时，入口可能已把
                // detailClosing 复位，但 Animatable 上的 animateTo(0f) / 拖拽 settleTo(0f)
                // 可能仍在跑。这里统一 cancel + stop + snap 归零，确保进场弹簧从 0 单独起跑，
                // 不与残留退场竞争——竞争会让详情停在缩起状态，表现就是「打不开」。
                detailCloseJob?.cancel()
                detailCloseJob = null
                detailClosing = false
                detailProgress.stop()
                detailProgress.snapTo(0f)
                if (reducedMotion) {
                    detailProgress.snapTo(1f)
                } else {
                    // 同新建弹层：预热放后台并行；真页先组合一帧，弹簧再起跑。
                    // 详情页首图 960px 解码在低端机上是几十到上百毫秒，
                    // 挡住起步就是这一页「点两次才开」感觉的一半来源 —— 所以
                    // 解码永远在 launch 里并行，不进关键路径。
                    launch {
                        com.mt.pronto.ui.prewarmDetailImages(detailMemory?.images.orEmpty())
                        MemoryBackgrounds.prewarmScene(context, MemoryBackgrounds.current(context))
                    }
                    // richContent 要到下一帧才翻真页（见覆盖层内 LaunchedEffect），
                    // 组合+布局是全页成本；与弹簧同帧就是头部掉帧。
                    withFrameNanos { }
                    frameBoost.whileAnimating { detailProgress.animateTo(
                        1f,
                        transitionEnter(),
                        initialVelocity = com.mt.pronto.ui.motion.MotionSpec.ENTER_INITIAL_VELOCITY
                    ) }
                }
            }
        }

        /** 关闭详情页：先播收回动画，再移除；背景缩放在 max(详情, 表单) 归零后自然复原。 */
        fun closeDetail() {
            if (detailClosing || detailMemory == null) return
            detailClosing = true
            // 同 closeMemorySheet：关窗动画的收尾与新一次点击在主线程上是抢跑关系。
            // 动画期间用户重点了同一条记忆（id 不变、tick 自增），收尾若无条件
            // detailMemory = null，会把刚写入的新记忆清掉，进场 effect 读到 null
            // 直接空转 —— 这正是「有些记忆要点两次」的最后一个窗口。
            val openTickAtClose = detailOpenTick
            detailCloseJob = sheetScope.launch {
                // 下拉抽屉已把进度拉到 0 时不必再播一次退场动画：
                // 多余的 animateTo(0f) 会与「退出后立刻重点」的进场弹簧竞争同一个 Animatable。
                if (!reducedMotion && detailProgress.value > 0.01f) {
                    frameBoost.whileAnimating { detailProgress.animateTo(0f, transitionExit()) }
                }
                // 只有代数没变才收尾：期间若被新打开抢占（tick 自增），
                // 清状态与标志复位都必须让给新入口去做，否则会把刚打开的详情清掉、
                // 或在进场动画中途把 detailClosing/detailCloseJob 改坏。
                if (detailOpenTick == openTickAtClose) {
                    detailMemory = null
                    detailOriginBounds = null
                    detailClosing = false
                    detailCloseJob = null
                }
            }
        }

        var settingsOpen by remember { mutableStateOf(false) }
        var aiSettingsOpen by remember { mutableStateOf(false) }
        var privacyOpen by remember { mutableStateOf(false) }
        var personalizationOpen by remember { mutableStateOf(false) }
        var helpOpen by remember { mutableStateOf(false) }
        var aboutOpen by remember { mutableStateOf(false) }
        // 3.16 新增的二级设置页（对齐「大狗记」的设置层级）
        var themeColorOpen by remember { mutableStateOf(false) }
        var appIconOpen by remember { mutableStateOf(false) }
        var notificationMemoryOpen by remember { mutableStateOf(false) }
        var groupOrderOpen by remember { mutableStateOf(false) }
        var tabOrderOpen by remember { mutableStateOf(false) }
        var quickFeaturesOpen by remember { mutableStateOf(false) }
        var updateSettingsOpen by remember { mutableStateOf(false) }
        var changelogOpen by remember { mutableStateOf(false) }
        var privacyPolicyOpen by remember { mutableStateOf(false) }
        var userAgreementOpen by remember { mutableStateOf(false) }
        var sheetActive by remember { mutableStateOf(false) }

        // 桌面小组件 / 长按图标快捷方式：消费 Activity 级 action
        var searchRequest by remember { mutableIntStateOf(0) }
        var privacyRequest by remember { mutableIntStateOf(0) }

        fun closePagesForShortcut(keepNewMemory: Boolean) {
            settingsOpen = false
            aiSettingsOpen = false
            privacyOpen = false
            personalizationOpen = false
            helpOpen = false
            aboutOpen = false
            themeColorOpen = false
            appIconOpen = false
            notificationMemoryOpen = false
            groupOrderOpen = false
            tabOrderOpen = false
            quickFeaturesOpen = false
            updateSettingsOpen = false
            changelogOpen = false
            privacyPolicyOpen = false
            userAgreementOpen = false
            chatOpen = false
            historyOpen = false
            backupOpen = false
            if (!keepNewMemory && newMemoryOpen) closeMemorySheet()
            if (detailMemory != null) closeDetail()
        }

        val shortcutAction = pendingAction.value
        LaunchedEffect(shortcutAction) {
            if (shortcutAction == null) return@LaunchedEffect
            closePagesForShortcut(keepNewMemory = shortcutAction == ACTION_NEW_MEMORY)
            when (shortcutAction) {
                ACTION_NEW_MEMORY -> {
                    selectedPage = MemoryPage.MEMORY
                    timelineOpen = false
                    trashOpen = false
                    privacySpaceOpen = false
                    editMemory = null
                    cardOriginBounds = recentTapRect()
                    newMemoryOpen = true
                    sheetOpenTick++
                }
                ACTION_TIMELINE -> {
                    selectedPage = MemoryPage.MEMORY
                    trashOpen = false
                    privacySpaceOpen = false
                    timelineOpen = true
                }
                ACTION_TRASH -> {
                    selectedPage = MemoryPage.MEMORY
                    timelineOpen = false
                    privacySpaceOpen = false
                    trashOpen = true
                }
                ACTION_SEARCH -> {
                    selectedPage = MemoryPage.MEMORY
                    timelineOpen = false
                    trashOpen = false
                    privacySpaceOpen = false
                    searchRequest++
                }
                ACTION_PRIVACY -> {
                    selectedPage = MemoryPage.MEMORY
                    timelineOpen = false
                    trashOpen = false
                    privacySpaceOpen = false
                    memoryViewModel.setShowArchived(false)
                    if (AgentPrefs.privacyMemoryOn(context) &&
                        AgentPrefs.hasPrivacyPin(context)
                    ) {
                        privacyRequest++
                    } else {
                        privacyOpen = true
                    }
                }
            }
            pendingAction.value = null
            this@MainActivity.intent?.action = null
        }

        // 通知 / 超级岛「查看详情」深链：打开对应记忆详情页
        val pendingMemoryId = this@MainActivity.pendingMemoryId
        LaunchedEffect(pendingMemoryId.value) {
            val id = pendingMemoryId.value
            if (id != null && id > 0) {
                val m = memoryViewModel.getMemory(id)
                if (m != null) {
                    // 与应用内打开入口同样要取消残留退场：否则上一次关闭协程收尾会
                    // 把刚从通知深链打开的详情清掉，表现为「深链点开没反应」。
                    dismissSheetBeforeDetail()
                    detailCloseJob?.cancel()
                    detailCloseJob = null
                    detailClosing = false
                    detailMemory = m
                    detailOpenTick++
                    // 深链没有真实点击点：清空锚点，详情页改为居中轻微放大
                    detailOriginBounds = null
                }
                pendingMemoryId.value = null
            }
        }

        // 系统分享 → 拾光：直接把链接 / 图片预填进「新建记忆」，不经过 AI 助手
        val sharePayload = pendingSharePayload.value
        LaunchedEffect(sharePayload) {
            val payload = sharePayload ?: return@LaunchedEffect
            // 图片先复制到应用私有目录；链接 / 文本直接作为正文
            val images = if (payload.imageUris.isNotEmpty()) {
                withContext(Dispatchers.IO) {
                    payload.imageUris.mapNotNull { raw ->
                        runCatching { memoryViewModel.importImage(Uri.parse(raw)) }.getOrNull()
                    }
                }
            } else {
                emptyList()
            }
            sharedDraftContent = payload.text
            sharedDraftImages = images
            editMemory = null
            // 分享没有真实点击点：让表单居中展开
            cardOriginBounds = null
            newMemoryOpen = true
            sheetOpenTick++
            pendingSharePayload.value = null
        }

        // 返回栈：设置子页 → 设置 → 新建记忆 → 对话 → 主页其它页 → 退出
        val hideBg = AgentPrefs.hideBackground(context)
        val backHandled = historyOpen || aboutOpen || helpOpen ||
            themeColorOpen || appIconOpen || notificationMemoryOpen || groupOrderOpen ||
            tabOrderOpen || quickFeaturesOpen || updateSettingsOpen || changelogOpen ||
            privacyPolicyOpen || userAgreementOpen ||
            personalizationOpen || privacyOpen || aiSettingsOpen || settingsOpen || newMemoryOpen ||
            detailMemory != null || privacySpaceOpen || timelineOpen || trashOpen || backupOpen ||
            chatOpen || selectedPage != MemoryPage.MEMORY || hideBg

        // 预测性返回只在「App 内确实有上一级可退」时接管：
        // 主页根节点的返回是退出 App，交给系统默认处理，不做跟手缩放。
        val motionSnapshot by com.mt.pronto.core.motion.MotionPrefs.state.collectAsState()
        val predictiveBackState = rememberPredictiveBackState()
        val predictiveBackActive = motionSnapshot.predictiveBack &&
            !motionSnapshot.reducedMotion &&
            Build.VERSION.SDK_INT >= 34 &&
            backHandled

        // 返回栈统一出口：系统返回键与预测性返回手势共用同一份逻辑，
        // 避免两套 when 分支各自演化后行为不一致。
        fun handleBack() {
            when {
                // 历史对话浮在对话页之上，先关它，再退对话
                historyOpen -> historyOpen = false
                aboutOpen -> aboutOpen = false
                helpOpen -> helpOpen = false
                themeColorOpen -> themeColorOpen = false
                appIconOpen -> appIconOpen = false
                notificationMemoryOpen -> notificationMemoryOpen = false
                groupOrderOpen -> groupOrderOpen = false
                tabOrderOpen -> tabOrderOpen = false
                quickFeaturesOpen -> quickFeaturesOpen = false
                updateSettingsOpen -> updateSettingsOpen = false
                changelogOpen -> changelogOpen = false
                privacyPolicyOpen -> privacyPolicyOpen = false
                userAgreementOpen -> userAgreementOpen = false
                personalizationOpen -> personalizationOpen = false
                privacyOpen -> privacyOpen = false
                aiSettingsOpen -> aiSettingsOpen = false
                // 备份页是设置页的子页：先关备份，再退设置
                backupOpen -> backupOpen = false
                settingsOpen -> settingsOpen = false
                // 编辑弹层：播收回动画（背景同步还原），结束后再关闭
                newMemoryOpen -> closeMemorySheet()
                // 详情页：从卡片展开，返回时原路收回
                detailMemory != null -> closeDetail()
                // 隐私空间 / 时间轴 / 回收站：返回主页，不做二次确认
                privacySpaceOpen -> closePrivacySpace()
                timelineOpen -> timelineOpen = false
                trashOpen -> trashOpen = false
                chatOpen -> chatOpen = false
                selectedPage != MemoryPage.MEMORY -> selectedPage = MemoryPage.MEMORY
                // 辅助功能「隐藏应用后台」：主页按返回时退到后台，不留在最近任务
                else -> if (hideBg) {
                    (context as? android.app.Activity)?.moveTaskToBack(true)
                }
            }
        }

        // 预测性返回（对齐大狗记「支持预测性返回跟手动效」）：
        // 开关打开且系统为 Android 14+ 时才接管，其余情况完全不注册 handler，
        // 退回系统默认返回，不会出现「滑了没反应但页面被缩了一下」的错乱。
        // 与下面的 BackHandler 二选一：两者同时注册会互相抢优先级，
        // 导致返回栈被多消费一次，所以这里用 !predictiveBackActive 显式让位。
        com.mt.pronto.ui.motion.PredictiveBackEffect(
            state = predictiveBackState,
            enabled = predictiveBackActive
        ) { handleBack() }

        BackHandler(enabled = backHandled && !predictiveBackActive) { handleBack() }

        // 根容器挂预测性返回的跟手变换：手势期间整个主页按比例缩小、右移、
        // 收圆角并压暗，松手取消则弹簧回位。enabled=false 时该 Modifier 不做任何事。
        // 圆角用 rememberPredictiveBackTransform 的预建阶梯——跟手是每帧都变的场景，
        // 每帧新建 RoundedCornerShape 会在最需要跟手的时刻引入分配与 outline 重建。
        val predictiveBackModifier = rememberPredictiveBackTransform(
            state = predictiveBackState,
            enabled = predictiveBackActive
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(colors.bg)
                .then(predictiveBackModifier)
        ) {
            // 主页背景层：弹层展开时整体后退（缩小 + 上移 + 收圆角），收回时同步还原。
            // 交给 motion 包的 BackdropSink 统一处理，缩放/位移/圆角强度全部取自 MotionSpec，
            // 不再散落魔法数字。压暗仍由外层遮罩负责（dim = 0f），避免两层半透明叠加发灰。
            BackdropSink(
                progress = { maxOf(sheetProgress.value, detailProgress.value) },
                dim = 0f
            ) {
                // 页签切换：淡入淡出 + 轻微缩放（对齐大狗记「全新动画架构」——页签是
                // 平级切换，横向滑动会让人误以为有层级关系；层级跳转才用推入/一镜到底）。
                // 减少动态效果时用 snap，切页瞬间完成。
                val tabMotion by com.mt.pronto.core.motion.MotionPrefs.state.collectAsState()
                // 透明度用 tween（透明度没有惯性，套弹簧会在收尾处抖成「闪」），
                // 缩放用 iOS 弹簧（damping 0.8 / stiffness 200）——两者分开标定。
                val tabFadeSpec = if (tabMotion.reducedMotion) {
                    androidx.compose.animation.core.snap<Float>()
                } else {
                    androidx.compose.animation.core.tween<Float>(
                        MotionSpec.FADE_IN_MS,
                        easing = MotionSpec.EaseOutStrong
                    )
                }
                val tabScaleSpec = if (tabMotion.reducedMotion) {
                    androidx.compose.animation.core.snap<Float>()
                } else {
                    MotionSpec.cardExpandSpring<Float>()
                }
                val tabExitSpec = if (tabMotion.reducedMotion) {
                    androidx.compose.animation.core.snap<Float>()
                } else {
                    androidx.compose.animation.core.tween<Float>(
                        MotionSpec.FADE_OUT_MS,
                        easing = MotionSpec.EaseAccelerate
                    )
                }
                // 页面内容层：录制成 Backdrop 供底栏玻璃采样真实背景（模糊/饱和/折射）。
                // 横向切页只在除主页以外的页签启用，避免该探测器参与主页卡片与列表手势。
                val pageBackdrop = rememberLayerBackdrop()
                Box(
                    Modifier
                        .fillMaxSize()
                        .layerBackdrop(pageBackdrop)
                        .then(
                            if (selectedPage != MemoryPage.MEMORY) {
                                Modifier.pointerInput(bottomBarPages, selectedPage) {
                                    val threshold = 64.dp.toPx()
                                    awaitPointerEventScope {
                                        while (true) {
                                            val down = awaitPointerEvent(PointerEventPass.Main)
                                            val first = down.changes.firstOrNull { it.pressed } ?: continue
                                            val pointerId = first.id
                                            var totalDrag = 0f
                                            var consumed = false
                                            while (true) {
                                                val event = awaitPointerEvent(PointerEventPass.Main)
                                                val change = event.changes.firstOrNull { it.id == pointerId }
                                                    ?: break
                                                if (!change.pressed) break
                                                totalDrag += change.position.x - change.previousPosition.x
                                                if (!consumed && kotlin.math.abs(totalDrag) >= threshold) {
                                                    consumed = true
                                                }
                                                if (consumed) change.consume()
                                            }
                                            if (consumed) {
                                                val idx = bottomBarPages.indexOf(selectedPage)
                                                if (idx >= 0) {
                                                    val delta = if (totalDrag < 0f) 1 else -1
                                                    val next = (idx + delta).coerceIn(0, bottomBarPages.lastIndex)
                                                    if (next != idx) {
                                                        selectedPage = bottomBarPages[next]
                                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            } else Modifier
                        )
                ) {
                AnimatedContent(
                    targetState = selectedPage,
                    transitionSpec = {
                        // 页签之间是平级关系：只做淡入淡出 + 极小缩放（1.0 → 0.985），
                        // 不做横向位移——位移方向会被理解为「层级前进/后退」，
                        // 而平级切换用位移会在连续左右滑时产生方向混乱。
                        (fadeIn(animationSpec = tabFadeSpec) +
                            scaleIn(
                                animationSpec = tabScaleSpec,
                                initialScale = 0.985f
                            )) togetherWith fadeOut(animationSpec = tabExitSpec)
                    },
                    label = "page-switch"
                ) { page ->
                    when (page) {
                        MemoryPage.MEMORY -> CompositionLocalProvider(
                            // 浮层转场期间首页整体降级玻璃：顶栏模糊降到 10dp、
                            // 跳过折射与色彩矩阵（详见 overlayTransitioning 的注释）。
                            com.mt.pronto.ui.LocalSgTransitioning provides overlayTransitioning
                        ) {
                        MemoryHomeScreen(
                            viewModel = memoryViewModel,
                            onOpenSettings = { settingsOpen = true },
                            onEditMemory = { memory, bounds ->
                                // 先让退场中的新建表单让位，避免它盖住刚打开的详情
                                dismissSheetBeforeDetail()
                                // 走到这里说明「用户选应用内动画」或「一镜到底已判定不可用/失败」，
                                // 必须直接进应用内浮层：再起一次一镜到底 Activity 会因首帧 flaky
                                // 造成「第一次打不开、第二次才能打开」。
                                openDetailInApp(memory, bounds)
                            },
                            onOpenPrivacySpace = { decoy ->
                                privacyDecoy = decoy
                                privacySpaceOpen = true
                            },
                            onOpenTimeline = { timelineOpen = true },
                            onOpenTrash = { trashOpen = true },
                            searchRequest = searchRequest,
                            privacyRequest = privacyRequest,
                            scrollTopRequest = scrollTopRequest,
                            onSheetActive = { sheetActive = it }
                        )
                        }
                        MemoryPage.GROUPS -> GroupsScreen(
                            viewModel = memoryViewModel,
                            onOpenSettings = { settingsOpen = true },
                            onOpenGroup = { groupId ->
                                memoryViewModel.setGroupFilter(groupId)
                                selectedPage = MemoryPage.MEMORY
                            },
                            scrollTopRequest = scrollTopRequest,
                            onSheetActive = { sheetActive = it }
                        )
                        MemoryPage.REMINDERS -> RemindersScreen(
                            viewModel = memoryViewModel,
                            onOpenSettings = { settingsOpen = true },
                            onOpenMemory = { memory ->
                                dismissSheetBeforeDetail()
                                if (com.mt.pronto.core.motion.MotionPrefs.prefersInAppDetailTransition() ||
                                    !launchDetailWithItgsa(memory, null)
                                ) {
                                    openDetailInApp(memory, null)
                                }
                            },
                            scrollTopRequest = scrollTopRequest
                        )
                    }
                }
                }

                // 弹层 / 隐私空间打开时隐藏悬浮底栏：底栏绘制在页面内容之上
                if (!sheetActive && !privacySpaceOpen) {
                    // 切页期间底栏「缩放 + 淡出」（对齐大狗记「底栏滑动时支持模糊缩放」）：
                    // 只动 graphicsLayer，不重排；pageSwitching 是离散布尔，动画落在绘制层，
                    // 不会逐帧重组底栏（底栏含玻璃采样，逐帧重组必掉帧）。
                    val barShift by animateFloatAsState(
                        targetValue = if (pageSwitching) 1f else 0f,
                        animationSpec = MotionSpec.bottomBarSpring(),
                        label = "bottom-bar-shift"
                    )
                    // 切页期间给底栏玻璃传 transitioning：降模糊 + 跳过 AGSL 折射保 120Hz。
                    // pageSwitching 是离散 true/false，只触发两次重组，不会逐帧重组底栏。
                    CompositionLocalProvider(
                        com.mt.pronto.ui.LocalSgTransitioning provides {
                            // 切页 或 浮层转场，两者都算「玻璃该降级」的时刻
                            pageSwitching || overlayTransitioning()
                        }
                    ) {
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .graphicsLayer {
                                val s = 1f -
                                    (1f - MotionSpec.BOTTOM_BAR_MIN_SCALE) * barShift
                                scaleX = s
                                scaleY = s
                                alpha = 1f - (1f - MotionSpec.BOTTOM_BAR_MIN_ALPHA) * barShift
                            }
                    ) {
                        MemoryBottomBar(
                            selected = selectedPage,
                            onPage = { page ->
                                // 双击当前页签 = 回顶（对齐大狗记「底栏双击回顶」）。
                                // 用时间窗判断而不是重写手势：sgInteractive 已消费点击，
                                // 再叠一层 detectTapGestures 会互相抢事件。
                                val now = android.os.SystemClock.uptimeMillis()
                                if (page == selectedPage && now - lastTabTapAt < 300L) {
                                    scrollTopRequest++
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                lastTabTapAt = now
                                selectedPage = page
                            },
                            onChat = { chatOpen = true },
                            pages = bottomBarPages,
                            backdrop = pageBackdrop,
                            onAdd = { bounds ->
                                editMemory = null
                                // 手动新建：清掉分享预填，避免残留上一轮分享内容
                                sharedDraftContent = ""
                                sharedDraftImages = emptyList()
                                // 「+」按钮的窗口位置；极端情况下未测量到则退回最后一次点击点
                                cardOriginBounds = bounds ?: recentTapRect()
                                newMemoryOpen = true
                                sheetOpenTick++
                            }
                        )
                    }
                    }
                }
            }

            // 弹层遮罩：随进度淡入淡出，强化「背景后退」的层次。
            // 注意：进度在 drawBehind 的绘制阶段读取，动画每帧只重绘、不触发 MainShell 重组。
            if (newMemoryOpen || detailMemory != null) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .drawBehind {
                            // 详情页 / 编辑表单共用遮罩；用 drawRect 的 alpha 参数，避免每帧 copy()
                            drawRect(
                                color = Color.Black,
                                alpha = 0.30f * maxOf(
                                    sheetProgress.value,
                                    detailProgress.value
                                )
                            )
                        }
                )
            }
        }

        SgAnimatedPage(visible = chatOpen) {
            MemoryChatScreen(
                viewModel = chatViewModel,
                memoryViewModel = memoryViewModel,
                onBack = { chatOpen = false },
                // 「+」按钮回传自身位置：新记忆弹层从按钮处展开
                onNewMemory = { bounds ->
                    chatOpen = false
                    editMemory = null
                    sharedDraftContent = ""
                    sharedDraftImages = emptyList()
                    cardOriginBounds = bounds ?: recentTapRect()
                    newMemoryOpen = true
                    sheetOpenTick++
                },
                onOpenHistory = {
                    // 打开前刷新，保证刚保存的会话立刻可见
                    historyViewModel.refresh()
                    historyOpen = true
                }
            )
        }

        SgAnimatedPage(visible = historyOpen) {
            ConversationHistoryScreen(
                viewModel = historyViewModel,
                onBack = { historyOpen = false },
                onContinue = { session, messages ->
                    chatViewModel.openSession(session.id, session.title, messages)
                    historyOpen = false
                    chatOpen = true
                }
            )
        }

        // 独立隐私记忆空间：只展示 privacy 记忆，返回即退出；详情页仍叠在它之上
        SgAnimatedPage(visible = privacySpaceOpen) {
            PrivacyMemoryScreen(
                viewModel = memoryViewModel,
                decoy = privacyDecoy,
                onBack = { closePrivacySpace() },
                onOpenMemory = { memory, bounds ->
                    dismissSheetBeforeDetail()
                    if (com.mt.pronto.core.motion.MotionPrefs.prefersInAppDetailTransition() ||
                        !launchDetailWithItgsa(memory, bounds)
                    ) {
                        openDetailInApp(memory, bounds)
                    }
                }
            )
        }

        // 时间轴 / 回收站：叠在主页之上，详情页再叠在它们之上
        SgAnimatedPage(visible = timelineOpen) {
            TimelineScreen(
                viewModel = memoryViewModel,
                onBack = { timelineOpen = false },
                onOpenMemory = { memory, bounds ->
                    dismissSheetBeforeDetail()
                    if (com.mt.pronto.core.motion.MotionPrefs.prefersInAppDetailTransition() ||
                        !launchDetailWithItgsa(memory, bounds)
                    ) {
                        openDetailInApp(memory, bounds)
                    }
                }
            )
        }

        SgAnimatedPage(visible = trashOpen) {
            TrashScreen(
                viewModel = memoryViewModel,
                onBack = { trashOpen = false }
            )
        }

        // 跟手下拉关闭：详情页与编辑弹层各挂一份。
        // 只在「进场已落定」且「手指从顶部区域起手」时接管——顶部是固定头部，
        // 没有可滚动内容，不会与内部的 verticalScroll 抢手势。
        val detailDragModifier = rememberDragDismissModifier(
            progress = detailProgress,
            onDismiss = { closeDetail() },
            enabled = detailMemory != null && !detailClosing && !reducedMotion,
            onDragStartAllowed = { detailProgress.value > 0.02f }
        )
        val sheetDragModifier = rememberDragDismissModifier(
            progress = sheetProgress,
            onDismiss = { closeMemorySheet() },
            enabled = newMemoryOpen && !sheetClosing && !reducedMotion,
            onDragStartAllowed = { sheetProgress.value > 0.02f }
        )

        // 浮层转场期间的一块「不显示的触摸屏障」：
        // 详情页 / 表单是从卡片长大到整屏的，转场中屏幕四周仍是首页。
        // 没有这一层时，落在浮层空白处的点击会穿透到下面的卡片（卡片上的
        // combinedClickable 是真实命中节点）；即使上面做了同 id 幂等判断，
        // 点到「另一张」卡片也会把详情整个换掉、动画从头再来一遍——
        // 用户看到的就是「第一次点不开 / 闪一下」。
        //
        // 位置很关键：必须放在页面内容之上、浮层之下。
        // 放进浮层内部会把事件消费在「拖动关闭手势」的祖先之前，
        // 下拉关闭会立刻失效（同一份 changes 被 consume 后 detect* 手势全部取消）。
        val overlayOpen = detailMemory != null || newMemoryOpen
        if (overlayOpen) {
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent(PointerEventPass.Main)
                                    .changes
                                    .forEach { it.consume() }
                            }
                        }
                    }
            )
        }

        // 记忆详情页（阅读态）：从卡片展开；「编辑」再叠出 NewMemorySheet
        val detail = detailMemory
        if (detail != null) {
            Box(Modifier.fillMaxSize().then(detailDragModifier)) {
                CompositionLocalProvider(
                    com.mt.pronto.ui.LocalSgTransitioning provides {
                        detailProgress.value < 0.995f
                    }
                ) {
                MemoryDetailScreen(
                    memoryId = detail.id,
                    initialMemory = detail,
                    viewModel = memoryViewModel,
                    originBounds = detailOriginBounds,
                    transitionProgress = { detailProgress.value },
                    onBack = { closeDetail() },
                    onEdit = { target ->
                        editMemory = target
                        // 表单从详情页上方居中展开，不再复用卡片的锚点
                        cardOriginBounds = null
                        newMemoryOpen = true
                        sheetOpenTick++
                    },
                    onGone = { closeDetail() }
                )
                }
            }
        }

        if (newMemoryOpen) {
            Box(Modifier.fillMaxSize().then(sheetDragModifier)) {
                CompositionLocalProvider(
                    com.mt.pronto.ui.LocalSgTransitioning provides {
                        sheetProgress.value < 0.995f
                    }
                ) {
                NewMemorySheet(
                    viewModel = memoryViewModel,
                    editing = editMemory,
                    prefillContent = sharedDraftContent,
                    prefillImages = sharedDraftImages,
                    originBounds = cardOriginBounds,
                    // 传读取函数而不是当前值：进度只在弹层的 graphicsLayer 里读取，
                    // 动画期间不再逐帧重组本页与表单
                    transitionProgress = { sheetProgress.value },
                    onClose = { closeMemorySheet() }
                )
                }
            }
        }

        SgAnimatedPage(visible = settingsOpen) {
            MemorySettingsScreen(
                onBack = { settingsOpen = false },
                onOpenAiSettings = { aiSettingsOpen = true },
                onOpenPrivacy = { privacyOpen = true },
                onOpenBackup = {
                    backupOpen = true
                },
                onOpenPersonalization = { personalizationOpen = true },
                onOpenHelp = { helpOpen = true },
                onOpenAbout = { aboutOpen = true },
                onOpenThemeColor = { themeColorOpen = true },
                onOpenAppIcon = { appIconOpen = true },
                onOpenNotificationMemory = { notificationMemoryOpen = true },
                onOpenGroupOrder = { groupOrderOpen = true },
                onOpenTabOrder = { tabOrderOpen = true },
                onOpenQuickFeatures = { quickFeaturesOpen = true },
                onOpenUpdateSettings = { updateSettingsOpen = true },
                onOpenChangelog = { changelogOpen = true },
                onOpenPrivacyPolicy = { privacyPolicyOpen = true },
                onOpenUserAgreement = { userAgreementOpen = true }
            )
        }

        SgAnimatedPage(visible = themeColorOpen) {
            ThemeColorScreen(onBack = { themeColorOpen = false })
        }

        SgAnimatedPage(visible = notificationMemoryOpen) {
            NotificationMemoryScreen(onBack = { notificationMemoryOpen = false })
        }

        SgAnimatedPage(visible = groupOrderOpen) {
            GroupOrderScreen(viewModel = memoryViewModel, onBack = { groupOrderOpen = false })
        }

        SgAnimatedPage(visible = tabOrderOpen) {
            TabOrderScreen(onBack = { tabOrderOpen = false })
        }

        SgAnimatedPage(visible = quickFeaturesOpen) {
            QuickFeaturesScreen(onBack = { quickFeaturesOpen = false })
        }

        SgAnimatedPage(visible = updateSettingsOpen) {
            UpdateSettingsScreen(onBack = { updateSettingsOpen = false })
        }

        SgAnimatedPage(visible = changelogOpen) {
            ChangelogScreen(onBack = { changelogOpen = false })
        }

        SgAnimatedPage(visible = privacyPolicyOpen) {
            PrivacyPolicyScreen(onBack = { privacyPolicyOpen = false })
        }

        SgAnimatedPage(visible = userAgreementOpen) {
            UserAgreementScreen(onBack = { userAgreementOpen = false })
        }

        SgAnimatedPage(visible = aiSettingsOpen) {
            AiSettingsScreen(onBack = { aiSettingsOpen = false })
        }

        SgAnimatedPage(visible = privacyOpen) {
            PrivacySettingsScreen(onBack = { privacyOpen = false })
        }

        SgAnimatedPage(visible = personalizationOpen) {
            PersonalizationScreen(
                onBack = { personalizationOpen = false },
                onOpenAppIcon = { appIconOpen = true },
                onOpenThemeColor = { themeColorOpen = true }
            )
        }

        SgAnimatedPage(visible = helpOpen) {
            HelpScreen(onBack = { helpOpen = false })
        }

        SgAnimatedPage(visible = aboutOpen) {
            AboutScreen(onBack = { aboutOpen = false })
        }

        SgAnimatedPage(visible = backupOpen) {
            BackupToolScreen(
                viewModel = memoryViewModel,
                onBack = { backupOpen = false }
            )
        }

        SgAnimatedPage(visible = appIconOpen) {
            AppIconScreen(onBack = { appIconOpen = false })
        }
    }

    private fun setupEdgeToEdge() {
        val window = window
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = AndroidColor.TRANSPARENT
        window.navigationBarColor = AndroidColor.TRANSPARENT
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = true
        controller.isAppearanceLightNavigationBars = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val params = window.attributes
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = params
        }
    }

}

/** 应用锁屏：纸底 + 品牌卡片；PIN 错误走输入框错误态，支持键盘 Done 提交。 */
@Composable
private fun AppLockScreen(onUnlock: () -> Unit) {
    val context = LocalContext.current
    val colors = LocalSgColors.current
    var pinInput by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }

    val submit: () -> Unit = {
        if (AppLock.verify(context, pinInput)) {
            onUnlock()
        } else {
            errorText = "PIN 不正确，请重试"
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .windowInsetsPadding(WindowInsets.statusBars)
            .navigationBarsPadding()
            .imePadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 400.dp)
                .verticalScroll(rememberScrollState())
                .padding(SgSpacing.xxl),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            SgCard(semanticRole = null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(SgSpacing.dialogPadding),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(60.dp)
                            .clip(SgShape.large)
                            .background(brandBarBrush(LocalSgColors.current)),
                        contentAlignment = Alignment.Center
                    ) {
                        SgIcon(
                            imageVector = SgIcons.Lock,
                            contentDescription = null,
                            tint = Color.White,
                            size = 26.dp
                        )
                    }
                    Spacer(Modifier.height(SgSpacing.lg))
                    SgText(
                        text = "拾光 已锁定",
                        role = SgTextRole.TitleXLarge,
                        color = colors.onSurface
                    )
                    Spacer(Modifier.height(SgSpacing.sm))
                    SgText(
                        text = "请输入 PIN 解锁",
                        role = SgTextRole.BodySmall,
                        color = colors.onSurfaceSecondary
                    )
                    Spacer(Modifier.height(SgSpacing.xxl))
                    SgTextField(
                        value = pinInput,
                        onValueChange = {
                            pinInput = it.filter { c -> c.isDigit() }.take(8)
                            errorText = null
                        },
                        placeholder = "PIN",
                        singleLine = true,
                        keyboardType = KeyboardType.NumberPassword,
                        isError = errorText != null,
                        errorText = errorText,
                        onDone = submit
                    )
                    Spacer(Modifier.height(SgSpacing.xl))
                    PrimaryButton(
                        text = "解锁",
                        onClick = submit,
                        enabled = pinInput.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}
