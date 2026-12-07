package com.mt.pronto.ui.memory

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import com.mt.pronto.fairmemory.SceneRestore
import com.mt.pronto.fairmemory.SceneStateRegistry
import com.mt.pronto.data.db.MemoryEntity
import com.mt.pronto.data.db.MemoryCategory
import com.mt.pronto.data.db.MemorySections
import com.mt.pronto.AgentPrefs
import com.mt.pronto.birthday.BirthdayUtils
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.SgIcon
import com.mt.pronto.ui.SgImageViewer
import com.mt.pronto.ui.SgMotion
import com.mt.pronto.ui.SgShape
import com.mt.pronto.ui.SuperellipseShape
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.rememberThumbnail
import com.mt.pronto.ui.sgContainerTransform
import com.mt.pronto.ui.sgContainerContent
import com.mt.pronto.ui.sgCursorBrush
import com.mt.pronto.ui.sgInteractive
import com.mt.pronto.ui.sgPageContainer
import com.mt.pronto.viewmodel.MemoryViewModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.mt.pronto.ui.SgIcons

/**
 * 新建 / 编辑记忆（全屏弹层）：
 * 内容（含粘贴剪贴板）/ 分类（彩色圆点选择器）/ 图片 / 实时动态 / 提醒时间。
 */
@Composable
fun NewMemorySheet(
    viewModel: MemoryViewModel,
    editing: MemoryEntity?,
    onClose: () -> Unit,
    /**
     * 被点击卡片 / 按钮在窗口中的位置（px）。非空时弹层执行「容器变换」：
     * 以该矩形中心为锚点缩放展开到全屏，关闭时原路收回，视觉上与点击的是同一个东西。
     * 为空（深链 / 通知进入，没有真实点击点）时退化为居中轻微放大。
     */
    originBounds: androidx.compose.ui.geometry.Rect? = null,
    /**
     * 过渡进度 0..1：由外层驱动，进入与退出共用同一个值。
     * 只在 graphicsLayer 等绘制阶段回调里调用，禁止在组合阶段调用——
     * 否则动画每帧都会触发整页重组，首次打开的冷组合开销会被成倍放大。
     */
    transitionProgress: () -> Float = { 1f },
    /**
     * 第一帧真正画完时回调一次。弹簧要等这一帧才开始计时：
     * 玻璃着色器首编 + 整屏 backdrop RenderNode 都压在这一帧上，
     * 单帧可能几百毫秒，弹簧若从点击就起算，画出来时已经跑到末尾。
     */
    /** false 时禁用进入动画（由 Activity 一镜到底转场接管） */
    enterAnimation: Boolean = true,
    /** 系统分享预填：正文（链接 / 文本）；仅新建时生效 */
    prefillContent: String = "",
    /** 系统分享预填：已复制到本地的图片路径；仅新建时生效 */
    prefillImages: List<String> = emptyList()
) {
    val colors = LocalSgColors.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    // 被公平运行内存机制查杀后，未提交的新建草稿在下次打开表单时自动带出
    val restoredDraft = remember { if (editing == null) SceneRestore.takeEditor() else emptyMap() }
    var content by remember {
        mutableStateOf(
            editing?.content
                ?: prefillContent.ifBlank { restoredDraft["content"].orEmpty() }
        )
    }
    var title by remember { mutableStateOf(editing?.title ?: restoredDraft["title"].orEmpty()) }
    val tags = remember { editing?.tags.orEmpty() }
    var categoryId by remember { mutableStateOf(editing?.category ?: MemorySections.defaultCategory.id) }
    // 去重：AI / 分享批量导入可能写入重复路径，不去重时点删除只会移除一条，
    // 界面上看起来「怎么点都删不掉」。
    var images by remember {
        mutableStateOf(
            editing?.images.orEmpty().distinct().ifEmpty {
                prefillImages.filter { it.isNotBlank() }.distinct().ifEmpty {
                    restoredDraft["images"].orEmpty().split("\n").filter { it.isNotBlank() }
                }
            }
        )
    }
    var realtime by remember { mutableStateOf(editing?.realtime ?: AgentPrefs.defaultRealtime(context)) }
    var privacy by remember { mutableStateOf(editing?.privacy ?: false) }
    var reminderAt by remember { mutableStateOf(editing?.reminderAt ?: 0L) }
    var reminderLeadMin by remember { mutableStateOf(editing?.reminderLeadMin ?: 0) }
    var reminderRepeat by remember { mutableStateOf(editing?.reminderRepeat ?: 0) }
    var reminderSheetOpen by remember { mutableStateOf(false) }
    var viewerPath by remember { mutableStateOf<String?>(null) }
    var groupId by remember { mutableStateOf(editing?.groupId ?: 0L) }
    var birthday by remember { mutableStateOf(editing?.birthday ?: restoredDraft["birthday"].orEmpty()) }
    var birthdaySheetOpen by remember { mutableStateOf(false) }
    // 「更多选项」已独立成二级页：主表单只留「写 + 图 + 保存」。
    var optionsOpen by remember { mutableStateOf(false) }
    val groups by viewModel.groups.collectAsStateWithLifecycle()

    // 只备份「新建」草稿：编辑态若恢复成新建，会造成重复记忆
    if (editing == null) {
        val draftState = rememberUpdatedState(
            mapOf(
                "content" to content,
                "title" to title,
                "birthday" to birthday,
                "images" to images.joinToString("\n"),
            )
        )
        DisposableEffect(Unit) {
            val unregister = SceneStateRegistry.register("editor") { draftState.value }
            onDispose { unregister() }
        }
    }

    // 隐私记忆是否启用：弹层生命周期内不会变，缓存一次，避免重组时反复读 SharedPreferences
    val privacyFeatureOn = remember { AgentPrefs.privacyMemoryOn(context) }

    // 选了生日分类且填了生日时，允许只凭生日保存（标题/内容可空）
    val canSave = content.isNotBlank() || images.isNotEmpty() || birthday.isNotBlank()

    val scope = androidx.compose.runtime.rememberCoroutineScope()

    // 关闭请求只发一次；真正的关闭时机由外层决定（外层会先播收回动画）
    var closeRequested by remember { mutableStateOf(false) }
    fun requestClose() {
        if (closeRequested) return
        closeRequested = true
        onClose()
    }

    val pickImage = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = 6)
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val paths = uris.mapNotNull { viewModel.importImage(it) }
                images = (images + paths).distinct().take(6)
            }
        }
    }

    val notifPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* 未授权不阻断入库：提醒仍会保存，只是系统不展示通知 */ }

    /** 设置提醒后按需申请通知权限（Android 13+）。 */
    fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!granted) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun submit() {
        if (!canSave) return
        // 只填了生日没写内容时，用生日文案兜底，避免列表卡片 / 详情页 / 搜索结果显示空白
        val body = if (content.isBlank() && birthday.isNotBlank()) {
            BirthdayUtils.display(birthday)
        } else {
            content
        }
        val target = editing
        if (target == null) {
            viewModel.addMemory(
                content = body,
                title = title,
                categoryId = categoryId,
                images = images,
                realtime = realtime,
                reminderAt = reminderAt,
                groupId = groupId,
                reminderLeadMin = reminderLeadMin,
                reminderRepeat = reminderRepeat,
                privacy = privacy,
                tags = tags,
                birthday = birthday
            ) { requestClose() }
        } else {
            viewModel.updateMemory(
                id = target.id,
                content = body,
                title = title,
                categoryId = categoryId,
                images = images,
                realtime = realtime,
                reminderAt = reminderAt,
                groupId = groupId,
                reminderLeadMin = reminderLeadMin,
                reminderRepeat = reminderRepeat,
                privacy = privacy,
                tags = tags,
                birthday = birthday
            ) { requestClose() }
        }
    }

    // 直接在 Activity 窗口内绘制全屏编辑层（不用 Dialog），
    // 彻底避开 Compose Dialog 窗口 WRAP_CONTENT 裁掉内容的问题。
    // 展开 / 收起（分类、分组面板）统一尺寸过渡
    //
    // 弹层根节点在窗口中的位置：把「点击点」换算到本图层局部坐标。
    // 这里不能假设根节点就在 (0,0)——分屏、桌面窗口、刘海屏下会有偏移。
    var rootBoundsInWindow by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    // 两阶段内容（与详情页同因）：先把首帧压到只有容器表面颜色，
    // 整页表单下一帧再组合。否则首帧要一次组合上百个节点 + AGSL 玻璃，
    // 几百毫秒内画面毫无变化，用户以为没点上而去点第二次。
    var richContent by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        // 与详情页一致：只等一帧就翻真表单——重组合落在弹簧起步之前，
        // 那时 progress 还在 0 附近、显影 alpha 也还是 0，卡顿被白卡遮住看不见；
        // 旧的「等 progress >= 0.5」把重组合压在动画中段（显影已 80%），
        // 就是那一下「卡住 + 内容突然出现」，而且它的帧数兜底用的是非快照的
        // `frames`，进度不推进时永远停在占位。
        withFrameNanos { }
        richContent = true
    }
    // 与详情页一致：新建记忆是一张纯白纸面，不再挂记忆背景链路。
    // （backgroundId / sceneBitmap / solidColor / userImagePath 全部移除）
    Box(Modifier.fillMaxSize()) {
    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { rootBoundsInWindow = it.boundsInWindow() }
            // HyperOS 容器变换：显式设置 transformOrigin，从被点击的卡片 / 按钮处展开。
            // （旧实现用 translation 模拟左上角锚点，但图层默认锚点是中心，
            //   实际锚点被推到「屏幕中心 + 点击点」，于是看起来总从右下角弹出。）
            .sgContainerTransform(
                progress = transitionProgress,
                origin = { originBounds },
                rootInWindow = { rootBoundsInWindow },
                cornerRadius = SgMotion.containerCornerRadius
            )
            // 容器表面用「颜色 alpha」淡入，而不是整层 alpha：
            // 避免全屏图层进入离屏合成（120Hz 下这一层很贵）。
            .drawBehind {
                // 容器表面直接铺纯白，不读 prefs、不解码图片
                val p = transitionProgress()
                drawRect(
                    color = colors.detailSurface,
                    alpha = (p / 0.12f).coerceIn(0f, 1f)
                )
            },
        contentAlignment = Alignment.TopCenter
    ) {
        // 背景层铺满整屏（含状态栏区域）才叫沉浸；安全区只让内容层往里缩，
        // 所以 windowInsetsPadding 挂在下面的内容 Column 上，不再挂在这个 Box 上。
            // 便宜首帧：立即可见的卡片表面色，随容器长大（详见详情页同段注释）。
            // 首帧：立即可见的白卡（详见详情页同段注释）
            if (!richContent) Box(Modifier.fillMaxSize().background(colors.detailSurface))
            if (richContent) Column(
                Modifier
                    // 必须挂在最外层：这一层的尺寸要等于外层容器（整屏），
                    // 反向缩放的锚点才能和外层容器严格对上；挪到 windowInsetsPadding
                    // 之后就会变成「按安全区尺寸算锚点」，展开时会偏。
                    // 显影 alpha 也在这一层：6% 起步、61% 满，与几何长大重叠推进。
                    .sgContainerContent(
                        progress = transitionProgress,
                        origin = { originBounds },
                        rootInWindow = { rootBoundsInWindow }
                    )
                    .sgPageContainer()
                    // 内容退到安全区里：状态栏 / 手势条留白只影响文字与控件，背景照旧铺满
                    .windowInsetsPadding(WindowInsets.safeDrawing)
            ) {
            // 头部：关闭 / 标题 / 保存（状态由颜色 + 文字共同表达）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SheetCircleButton(
                    icon = SgIcons.Close,
                    contentDescription = "关闭",
                    onClick = { requestClose() }
                )
                SgText(
                    text = if (editing == null) "新建记忆" else "编辑记忆",
                    role = SgTextRole.TitleMedium,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center
                )
                // 保存：44dp 圆形对勾按钮，与关闭钮对称（灰=不可点，墨=可点）
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .background(colors.surfaceVariant, SgShape.full)
                        .graphicsLayer { alpha = if (canSave) 1f else 0.5f }
                        .sgInteractive(
                            enabled = canSave,
                            shape = SgShape.full,
                            semanticRole = null,
                            onClick = { submit() }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    SgIcon(
                        SgIcons.Check,
                        if (editing == null) "保存" else "更新",
                        tint = if (canSave) colors.onSurface else colors.onSurfaceTertiary,
                        size = 22.dp
                    )
                }
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    // 顶部留 4dp，避免首个「标题」小节贴住标题栏
                    .padding(start = 20.dp, end = 20.dp, top = 4.dp)
            ) {
                // ── 内容（大输入区；底部发丝线 + 粘贴剪贴板文字行）──
                // 不再加「内容」小节标题：占位文字已经说明要写什么，
                // 少一行标题让首屏更接近「一张纸 + 一个输入区」。
                SheetSurface {
                    androidx.compose.foundation.text.BasicTextField(
                        value = content,
                        onValueChange = { content = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            // 截图风格的大输入区：初始 260dp（约 10 行）
                            .heightIn(min = 260.dp, max = 480.dp),
                        textStyle = androidx.compose.ui.text.TextStyle(
                            color = colors.onSurface,
                            fontSize = SgTextRole.BodyLarge.fontSize,
                            lineHeight = SgTextRole.BodyLarge.lineHeight
                        ),
                        cursorBrush = sgCursorBrush(),
                        decorationBox = { inner ->
                            Box {
                                if (content.isEmpty()) {
                                    SgText(
                                        "输入或粘贴记忆内容…",
                                        role = SgTextRole.BodyLarge,
                                        color = colors.onSurfaceTertiary
                                    )
                                }
                                inner()
                            }
                        }
                    )
                    Spacer(Modifier.height(12.dp))
                    // 发丝线 + 链接色文字动作（无灰胶囊）
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(colors.hairline)
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SgText(
                            text = "粘贴剪贴板",
                            role = SgTextRole.BodyLarge,
                            color = colors.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .sgInteractive(
                                    shape = SgShape.medium,
                                    semanticRole = null,
                                    onClick = {
                                        clipboard.getText()?.let {
                                            if (it.isNotBlank()) content = it.toString()
                                        }
                                    }
                                )
                                .padding(vertical = 12.dp)
                        )
                        Spacer(Modifier.weight(1f))
                        if (content.isNotEmpty()) {
                            SgText(
                                text = "清空",
                                role = SgTextRole.Body,
                                color = colors.onSurfaceSecondary,
                                modifier = Modifier
                                    .sgInteractive(
                                        shape = SgShape.medium,
                                        semanticRole = null,
                                        onClick = { content = "" }
                                    )
                                    .padding(vertical = 12.dp, horizontal = 8.dp)
                            )
                        }
                        SgText(
                            text = "${content.length} 字",
                            role = SgTextRole.Label,
                            color = colors.onSurfaceTertiary
                        )
                    }
                }

                // ── 图片（HyperOS 风格：圆角缩略图 + 点击预览 + 添加磁贴）──
                Spacer(Modifier.height(20.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 4.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SgText("图片", role = SgTextRole.Label, color = colors.onSurfaceTertiary)
                    SgText(
                        "${images.size}/6",
                        role = SgTextRole.Label,
                        color = colors.onSurfaceTertiary
                    )
                }
                SheetSurface(contentPadding = 0.dp) {
                    if (images.isEmpty()) {
                        // 空态：整行添加入口（图标 + 说明 + 箭头）
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 64.dp)
                                .sgInteractive(
                                    shape = SuperellipseShape(28.dp),
                                    onClick = {
                                        pickImage.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    }
                                )
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .background(colors.surfaceVariant, SuperellipseShape(12.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                SgIcon(SgIcons.Add, null, tint = colors.onSurface, size = 20.dp)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                SgText(
                                    "添加图片",
                                    role = SgTextRole.BodyLarge,
                                    color = colors.onSurface
                                )
                                SgText(
                                    "最多 6 张，添加后可点击预览",
                                    role = SgTextRole.Label,
                                    color = colors.onSurfaceTertiary
                                )
                            }
                            SgIcon(
                                SgIcons.ChevronRight,
                                null,
                                tint = colors.onSurfaceTertiary,
                                size = 18.dp
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 14.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            images.forEach { path ->
                                val bitmap = rememberThumbnail(path, maxSize = 480)
                                val thumbShape = SuperellipseShape(20.dp)
                                Box(
                                    Modifier
                                        .size(92.dp)
                                        .background(colors.surfaceVariant, thumbShape)
                                        .sgInteractive(
                                            shape = thumbShape,
                                            semanticRole = null,
                                            onClick = { viewerPath = path }
                                        )
                                ) {
                                    if (bitmap != null) {
                                        Image(
                                            bitmap = bitmap.asImageBitmap(),
                                            contentDescription = "预览图片",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                    // HyperOS 风格删除角标：半透明黑圆 + 白色垃圾桶
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(4.dp)
                                            .size(32.dp)
                                            .sgInteractive(
                                                shape = SgShape.full,
                                                onClick = {
                                                    // 移除所有同路径条目：重复导入的图片一次删干净
                                                    images = images.filterNot { it == path }
                                                }
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Box(
                                            Modifier
                                                .size(22.dp)
                                                .clip(SgShape.full)
                                                .background(Color.Black.copy(alpha = 0.46f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            SgIcon(
                                                SgIcons.DeleteOutline,
                                                "移除",
                                                tint = Color.White,
                                                size = 12.dp
                                            )
                                        }
                                    }
                                }
                            }
                            if (images.size < 6) {
                                // 添加磁贴：浅灰圆角块 + 强调色加号，与缩略图同尺寸
                                val addShape = SuperellipseShape(20.dp)
                                Box(
                                    Modifier
                                        .size(92.dp)
                                        .background(colors.surfaceVariant, addShape)
                                        .sgInteractive(shape = addShape, onClick = {
                                            pickImage.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                            )
                                        }),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Box(
                                            Modifier
                                                .size(30.dp)
                                                .background(colors.surfaceVariant, SgShape.full),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            SgIcon(
                                                SgIcons.Add,
                                                null,
                                                tint = colors.onSurfaceSecondary,
                                                size = 18.dp
                                            )
                                        }
                                        Spacer(Modifier.height(5.dp))
                                        SgText(
                                            "添加",
                                            role = SgTextRole.Label,
                                            color = colors.onSurfaceSecondary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                // ── 更多选项（独立二级页）──
                Spacer(Modifier.height(16.dp))
                SheetSurface(contentPadding = 0.dp) {
                    SheetRow(
                        title = "更多选项",
                        subtitle = moreSummary(
                            categoryId = categoryId,
                            groupName = groups.firstOrNull { it.id == groupId }?.name,
                            realtime = realtime,
                            privacy = privacy,
                            hasReminder = reminderAt > 0L,
                            birthday = birthday
                        ),
                        trailing = {
                            SgIcon(
                                SgIcons.ChevronRight,
                                null,
                                tint = colors.onSurfaceSecondary,
                                size = 18.dp
                            )
                        },
                        onClick = { optionsOpen = true }
                    )
                }

                Spacer(Modifier.height(24.dp))
            }
        }
        // 图片预览：全屏查看，可直接删除当前图
        viewerPath?.let { path ->
            SgImageViewer(
                path = path,
                onDismiss = { viewerPath = null },
                onDelete = {
                    images = images.filterNot { it == path }
                    viewerPath = null
                }
            )
        }
    }
    // ── 全屏浮层：二级页 / 弹层铺满整屏，覆盖在表单之上 ──
    if (reminderSheetOpen) {
        ReminderSettingsSheet(
            initialAt = reminderAt,
            initialLeadMin = reminderLeadMin,
            initialRepeat = reminderRepeat,
            onClose = { reminderSheetOpen = false },
            onApply = { at, lead, repeat ->
                reminderAt = at
                reminderLeadMin = lead
                reminderRepeat = repeat
                ensureNotificationPermission()
            }
        )
    }
    if (birthdaySheetOpen) {
        BirthdayPickerSheet(
            initialEncoded = birthday,
            onClose = { birthdaySheetOpen = false },
            onApply = { encoded -> birthday = encoded },
            onClear = { birthday = "" }
        )
    }
    // 更多选项：独立二级页，白底极简，铺满整屏
    if (optionsOpen) {
        MemoryOptionsScreen(
            title = title,
            onTitleChange = { title = it },
            categoryId = categoryId,
            onCategoryChange = { categoryId = it },
            groups = groups,
            groupId = groupId,
            onGroupChange = { groupId = it },
            realtime = realtime,
            onRealtimeChange = { realtime = it },
            privacyFeatureOn = privacyFeatureOn,
            privacy = privacy,
            onPrivacyChange = { privacy = it },
            reminderAt = reminderAt,
            reminderLeadMin = reminderLeadMin,
            reminderRepeat = reminderRepeat,
            onReminderChange = { at, lead, repeat ->
                reminderAt = at
                reminderLeadMin = lead
                reminderRepeat = repeat
                if (at > 0L) ensureNotificationPermission()
            },
            birthday = birthday,
            onBirthdayChange = { birthday = it },
            onBack = { optionsOpen = false }
        )
    }
}
}


/**
 * 弹层内的统一白卡：纯白表面、无描边无投影，靠与灰底的色差拉开层次。
 * contentPadding 为 0 时由内部行（SheetRow 自带内边距）承担间距。
 */
@Composable
private fun SheetSurface(
    modifier: Modifier = Modifier,
    contentPadding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalSgColors.current
    // 18dp 圆角：内容卡是页面上最大的一块面，圆角再大就会吃掉正文的呼吸空间
    val shape = SuperellipseShape(18.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.surfaceVariant, shape)
            .padding(contentPadding),
        content = content
    )
}


/** 输入区底部的小胶囊动作（粘贴 / 清空）。 */
@Composable
private fun CompactAction(
    icon: ImageVector,
    label: String,
    tint: Color? = null,
    onClick: () -> Unit
) {
    val colors = LocalSgColors.current
    val fg = tint ?: colors.onSurfaceSecondary
    Row(
        modifier = Modifier
            .heightIn(min = 40.dp)
            .background(colors.surfaceVariant, SgShape.pill)
            .sgInteractive(shape = SgShape.pill, semanticRole = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SgIcon(icon, null, tint = fg, size = 15.dp)
        Spacer(Modifier.width(5.dp))
        SgText(label, role = SgTextRole.Label, color = fg)
    }
}

private fun formatReminder(at: Long): String =
    SimpleDateFormat("M月d日 HH:mm", Locale.getDefault()).format(Date(at))

/** 提醒行副标题：提前量 + 重复规则的紧凑描述。 */
private fun reminderSummary(at: Long, leadMin: Int, repeat: Int): String {
    if (at <= 0L) return "到点通过系统通知提醒你"
    val parts = mutableListOf<String>()
    if (leadMin > 0) parts += when (leadMin) {
        5 -> "提前5分钟"; 15 -> "提前15分钟"; 30 -> "提前30分钟"
        60 -> "提前1小时"; 1440 -> "提前1天"
        else -> "提前${leadMin}分钟"
    }
    parts += when (repeat) {
        0 -> "不重复"
        1 -> "每天"; 2 -> "每周"; 3 -> "每月"; 4 -> "每年"
        else -> if (repeat >= 10) "每${repeat - 10}天" else "不重复"
    }
    return parts.joinToString(" · ")
}

/**
 * 「更多选项」这一行的副标题：只用一句话交代已经设过什么。
 *
 * 折叠起来之后，用户需要在不展开的情况下确认「我这条到底带不带提醒 / 分类对不对」，
 * 所以这里只列出「非默认」的项；全默认时给一句引导文案。
 */
private fun moreSummary(
    categoryId: String,
    groupName: String?,
    realtime: Boolean,
    privacy: Boolean,
    hasReminder: Boolean,
    birthday: String
): String {
    val parts = mutableListOf<String>()
    if (categoryId != MemorySections.defaultCategory.id) {
        parts += MemorySections.labelOf(categoryId)
    }
    if (birthday.isNotBlank()) parts += BirthdayUtils.display(birthday)
    if (!groupName.isNullOrBlank()) parts += groupName
    if (realtime) parts += "实时动态"
    if (privacy) parts += "隐私"
    if (hasReminder) parts += "已设提醒"
    return if (parts.isEmpty()) "分类、分组、提醒、隐私等" else parts.joinToString(" · ")
}
