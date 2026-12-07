package com.mt.pronto.ui

import androidx.activity.compose.BackHandler
import me.saket.telephoto.zoomable.coil.ZoomableAsyncImage
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mt.pronto.ui.memory.SgBottomSheet
import com.mt.pronto.ui.memory.SheetHeader

/* ================================================================== */
/* 表面容器                                                            */
/* ================================================================== */

/**
 * 统一卡片（MIUI）：纯色表面 + 柔和投影 + 超椭圆圆角；深色下改用发丝线勾勒边界。
 * 层次只由投影与间距表达，卡片本身不带渐变。
 * 可点击时具备 hover / focus / press 全状态与 Button 语义角色。
 */
@Composable
fun SgCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(SgSpacing.cardPadding),
    shape: Shape = SgShape.large,
    semanticRole: Role? = Role.Button,
    content: @Composable () -> Unit
) {
    val colors = LocalSgColors.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .glassConvex(shape = shape)
            .then(
                if (onClick != null) {
                    Modifier.sgInteractive(
                        shape = shape,
                        semanticRole = semanticRole,
                        onClick = onClick
                    )
                } else {
                    Modifier
                }
            )
            .padding(contentPadding)
    ) {
        content()
    }
}

/* ================================================================== */
/* 按钮                                                                */
/* ================================================================== */

/**
 * 主按钮：48dp 高、全圆角、实色中性填充（纯白界面里用深色块承担「主要动作」）。
 * 支持 加载中（旋转弧）/ 禁用（40% 且不可点）/ hover / 键盘焦点环。
 * 内部实现为 Material3 [Button]（filled），颜色 token 仍取自 LocalSgColors。
 */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    icon: ImageVector? = null
) {
    val colors = LocalSgColors.current
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        enabled = enabled && !loading,
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.action,
            contentColor = colors.onAction,
            disabledContainerColor = colors.surfaceVariant,
            disabledContentColor = colors.onSurfaceTertiary,
        ),
        contentPadding = PaddingValues(horizontal = SgSpacing.xxl),
    ) {
        if (loading) {
            SgSpinner(size = 16.dp, color = colors.onAction)
        } else {
            if (icon != null) {
                SgIcon(icon, null, tint = colors.onAction, size = 20.dp)
                Spacer(Modifier.width(SgSpacing.sm))
            }
            SgText(
                text = text,
                role = SgTextRole.BodyLarge,
                color = colors.onAction,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

/** 次按钮：透明底 + 发丝线描边（Material3 [OutlinedButton]）。 */
@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false
) {
    val colors = LocalSgColors.current
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        enabled = enabled && !loading,
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = colors.onSurface,
            disabledContentColor = colors.onSurfaceTertiary,
        ),
        border = BorderStroke(1.dp, colors.hairline),
        contentPadding = PaddingValues(horizontal = SgSpacing.xxl),
    ) {
        if (loading) {
            SgSpinner(size = 16.dp, color = colors.onSurfaceSecondary)
        } else {
            SgText(
                text = text,
                role = SgTextRole.BodyLarge,
                color = colors.onSurface,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

/**
 * 危险按钮：实色危险填充，用于破坏性操作确认。
 * 内部实现为 Material3 [TextButton] + error（danger）色容器，保持原实色填充观感。
 */
@Composable
fun DangerButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val colors = LocalSgColors.current
    TextButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(
            containerColor = colors.danger,
            contentColor = Color.White,
            disabledContainerColor = colors.danger.copy(alpha = 0.5f),
            disabledContentColor = Color.White.copy(alpha = 0.7f),
        ),
        contentPadding = PaddingValues(horizontal = SgSpacing.xxl),
    ) {
        SgText(
            text = text,
            role = SgTextRole.BodyLarge,
            color = Color.White,
            fontWeight = FontWeight.SemiBold
        )
    }
}

/**
 * 强调圆形图标按钮（发送键等）：禁用时 40% 且不可点。
 * elevated = true 时为悬浮态：带投影、脱离底栏浮于纸面之上。
 */
@Composable
fun AccentIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    elevated: Boolean = false,
    size: Dp = 46.dp
) {
    val colors = LocalSgColors.current
    Box(
        modifier = modifier
            .size(size)
            .sgInteractive(
                enabled = enabled,
                shape = SgShape.full,
                pressedScale = 0.9f,
                onClick = onClick
            )
            .clip(SgShape.full)
            .background(colors.onSurface)
            .alpha(if (enabled) 1f else SgState.disabledAlpha),
        contentAlignment = Alignment.Center
    ) {
        SgIcon(icon, contentDescription, tint = colors.surface, size = size * 0.46f)
    }
}

/** 表面图标按钮：可指定前景与背景色（顶栏动作 / 删除等），触控区补足 44dp。 */
@Composable
fun SgIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color,
    background: Color,
    size: Dp = 40.dp,
    iconSize: Dp = 20.dp,
    enabled: Boolean = true
) {
    Box(
        modifier = modifier
            .size(size.coerceAtLeast(40.dp))
            .sgInteractive(
                enabled = enabled,
                shape = SgShape.full,
                pressedScale = 0.9f,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(SgShape.full)
                .background(background)
                .alpha(if (enabled) 1f else SgState.disabledAlpha),
            contentAlignment = Alignment.Center
        ) {
            SgIcon(icon, contentDescription, tint = tint, size = iconSize)
        }
    }
}

/* ================================================================== */
/* 表单                                                                */
/* ================================================================== */

/**
 * 统一输入框：Material3 [OutlinedTextField] 实现，对外 API 不变。
 * 弱表面填充 + 发丝线；聚焦强调色描边；
 * 错误态切换危险色描边并在下方给出错误文案（无障碍可读）。
 * gradient = true 时填充改为卡片同款动态渐变（与聊天气泡 / 卡片同一语言）。
 */
@Composable
fun SgTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    singleLine: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    visualTransformation: androidx.compose.ui.text.input.VisualTransformation =
        androidx.compose.ui.text.input.VisualTransformation.None,
    minLines: Int = 1,
    maxLines: Int = 4,
    shape: Shape = SgShape.medium,
    isError: Boolean = false,
    errorText: String? = null,
    enabled: Boolean = true,
    elevated: Boolean = false,
    gradient: Boolean = false,
    onDone: (() -> Unit)? = null
) {
    val colors = LocalSgColors.current
    Column(modifier = modifier) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (gradient) {
                        // 与聊天气泡 / 卡片同源的动态渐变，禁用时降低亮度
                        Modifier
                            .sgAnimatedGradient(
                                colors = colors.cardGradient,
                                durationMs = 8000,
                                travel = 0.9f
                            )
                            .alpha(if (enabled) 1f else SgState.disabledAlpha)
                    } else {
                        // 输入框 = 新拟态「凹陷」面（内阴影），聚焦 / 报错只改描边
                        Modifier
                            .glassConcave(shape = shape)
                            .alpha(if (enabled) 1f else SgState.disabledAlpha)
                    }
                ),
            enabled = enabled,
            textStyle = TextStyle(
                color = colors.onSurface,
                fontSize = SgTextRole.BodyLarge.fontSize,
                lineHeight = SgTextRole.BodyLarge.lineHeight
            ),
            placeholder = {
                SgText(
                    text = placeholder,
                    role = SgTextRole.BodyLarge,
                    color = colors.onSurfaceSecondary
                )
            },
            shape = shape,
            isError = isError,
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            visualTransformation = visualTransformation,
            keyboardOptions = KeyboardOptions(
                keyboardType = keyboardType,
                imeAction = if (onDone != null) ImeAction.Done else ImeAction.Default
            ),
            keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = colors.action,
                unfocusedBorderColor = colors.hairline,
                errorBorderColor = colors.danger,
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                errorContainerColor = Color.Transparent,
                disabledContainerColor = Color.Transparent,
                focusedTextColor = colors.onSurface,
                unfocusedTextColor = colors.onSurface,
                errorTextColor = colors.onSurface,
                disabledTextColor = colors.onSurface.copy(alpha = SgState.disabledAlpha),
            ),
        )
        if (isError && errorText != null) {
            Spacer(Modifier.height(SgSpacing.xs))
            SgText(text = errorText, role = SgTextRole.Label, color = colors.danger)
        }
    }
}

/**
 * 统一开关：Material3 [Switch] 实现，对外 API 不变。
 * 实色轨道 + 反白滑块；配色沿用拾光主题：
 * 开 = accent（主题色）轨道 + onAccent 滑块，关 = surfaceVariant 轨道。
 */
@Composable
fun SgSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val colors = LocalSgColors.current
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedTrackColor = colors.accent,
            checkedThumbColor = colors.onAccent,
            checkedBorderColor = Color.Transparent,
            uncheckedTrackColor = colors.surfaceVariant,
            uncheckedThumbColor = colors.onSurfaceSecondary,
            uncheckedBorderColor = Color.Transparent,
            disabledCheckedTrackColor = colors.accent.copy(alpha = SgState.disabledAlpha),
            disabledCheckedThumbColor = colors.onAccent.copy(alpha = SgState.disabledAlpha),
            disabledCheckedBorderColor = Color.Transparent,
            disabledUncheckedTrackColor = colors.surfaceVariant.copy(alpha = SgState.disabledAlpha),
            disabledUncheckedThumbColor = colors.onSurfaceSecondary.copy(alpha = SgState.disabledAlpha),
            disabledUncheckedBorderColor = Color.Transparent,
        )
    )
}

/* ================================================================== */
/* 列表 / 分区 / 状态                                                  */
/* ================================================================== */

/**
 * 圆形对勾开关：开 = 实心深色圆 + 反白勾；关 = 灰圈 + 无勾。
 * 与 [SgSwitch] 的胶囊样式不同，用于「勾选型」开关（截图中的实时动态）。
 */
@Composable
fun SgCheckSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val colors = LocalSgColors.current
    val fillProgress = animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = rememberSgSpring(dampingRatio = 1f, stiffness = 500f),
        label = "checkSwitchFill"
    )
    val checkProgress = animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = rememberSgSpring(dampingRatio = 1f, stiffness = 600f),
        label = "checkSwitchCheck"
    )
    Box(
        modifier = modifier
            .size(30.dp)
            .sgInteractive(
                enabled = enabled,
                shape = SgShape.full,
                pressedScale = 0.92f,
                semanticRole = Role.Switch,
                onClick = { onCheckedChange(!checked) }
            )
            .alpha(if (enabled) 1f else SgState.disabledAlpha),
        contentAlignment = Alignment.Center
    ) {
        // 底圈：关 = 发丝圈，开 = 实心强调色
        Box(
            Modifier
                .fillMaxSize()
                .clip(SgShape.full)
                .drawBehind {
                    val p = fillProgress.value
                    drawCircle(
                        color = colors.surfaceVariant.copy(alpha = 1f - 0.55f * p),
                        radius = size.minDimension / 2f - 1.dp.toPx()
                    )
                    if (p > 0f) {
                        drawCircle(color = colors.accent, alpha = p)
                    }
                    drawCircle(
                        color = colors.hairline,
                        radius = size.minDimension / 2f - 0.5.dp.toPx(),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx())
                    )
                }
        )
        // 白色对勾，按进度描出
        SgIcon(
            SgIcons.Check,
            if (checked) "已开启" else "未开启",
            tint = Color.White,
            size = 16.dp,
            modifier = Modifier.graphicsLayer {
                alpha = checkProgress.value
                scaleX = 0.6f + 0.4f * checkProgress.value
                scaleY = 0.6f + 0.4f * checkProgress.value
            }
        )
    }
}

/** 统一设置行：卡片 + 标题 / 说明 + 尾部插槽（开关 / 值 + 箭头）。 */
@Composable
fun SettingRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    val colors = LocalSgColors.current
    SgCard(
        modifier = modifier,
        onClick = onClick,
        contentPadding = PaddingValues(0.dp),
        semanticRole = if (onClick != null) Role.Button else null
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = SgSpacing.touchTarget)
                .padding(horizontal = SgSpacing.cardPadding, vertical = SgSpacing.md),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                SgText(text = title, role = SgTextRole.BodyLarge, color = colors.onSurface)
                if (subtitle != null) {
                    Spacer(Modifier.height(2.dp))
                    SgText(
                        text = subtitle,
                        role = SgTextRole.Label,
                        color = colors.onSurfaceSecondary
                    )
                }
            }
            if (trailing != null) {
                Spacer(Modifier.width(SgSpacing.sm))
                trailing()
            }
        }
    }
}

/** 可点击的操作行：尾部展示当前值 + 箭头，用于进入下一层配置。 */
@Composable
fun SettingActionRow(
    title: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null
) {
    val colors = LocalSgColors.current
    SettingRow(
        title = title,
        modifier = modifier,
        subtitle = subtitle,
        onClick = onClick,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SgText(text = value, role = SgTextRole.Label, color = colors.onSurfaceSecondary)
                Spacer(Modifier.width(SgSpacing.xs))
                SgIcon(
                    imageVector = SgIcons.ChevronRight,
                    contentDescription = null,
                    tint = colors.onSurfaceTertiary,
                    size = 20.dp
                )
            }
        }
    )
}

/**
 * 分段控件：用于「时光」页在会话 / 记忆之间切换，
 * 把两类内容从长列表拆成两个明确视图，降低信息密度。
 */
@Composable
fun SgSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalSgColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .glassConcave(SgShape.full)
            .padding(SgSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(SgSpacing.xs)
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    // 用 heightIn 而非固定高度：字体放大时自动长高，不裁切选项文字
                    .heightIn(min = 38.dp)
                    .then(
                        if (selected) {
                            Modifier.glassConvex(SgShape.full)
                        } else {
                            Modifier
                        }
                    )
                    .sgInteractive(
                        shape = SgShape.full,
                        semanticRole = Role.Tab,
                        onClick = { onSelect(index) }
                    ),
                contentAlignment = Alignment.Center
            ) {
                SgText(
                    text = label,
                    role = SgTextRole.BodyLarge,
                    color = if (selected) colors.action else colors.onSurfaceSecondary
                )
            }
        }
    }
}

/** 统一分组标签：强调色圆点 + 次级文字。 */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    val colors = LocalSgColors.current
    Row(
        modifier = modifier.padding(start = SgSpacing.xs, top = SgSpacing.sm, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(width = 8.dp, height = 8.dp)
                .clip(SgShape.full)
                .background(colors.accent)
        )
        Spacer(Modifier.width(SgSpacing.sm))
        SgText(text = text, role = SgTextRole.Label, color = colors.onSurfaceSecondary)
    }
}

/** 统一错误态：危险图标 + 说明 + 可选重试。 */
@Composable
fun ErrorState(
    message: String,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null
) {
    val colors = LocalSgColors.current
    Column(
        modifier = modifier.fillMaxSize().padding(SgSpacing.xxl),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(60.dp)
                .clip(SgShape.large)
                .background(colors.dangerSoft),
            contentAlignment = Alignment.Center
        ) {
            SgIcon(
                imageVector = SgIcons.ErrorOutline,
                contentDescription = null,
                tint = colors.danger,
                size = 28.dp
            )
        }
        Spacer(Modifier.height(SgSpacing.lg))
        SgText(text = message, role = SgTextRole.BodyLarge, color = colors.onSurface)
        if (onRetry != null) {
            Spacer(Modifier.height(SgSpacing.lg))
            SecondaryButton(text = "重试", onClick = onRetry)
        }
    }
}

/** 统一建议胶囊（对话欢迎页引导语）。 */
@Composable
fun SuggestionChip(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalSgColors.current
    Box(
        modifier = modifier
            .glassConvex(shape = SgShape.full, elevation = 3.dp)
            .sgInteractive(shape = SgShape.full, onClick = onClick)
            .padding(horizontal = SgSpacing.lg, vertical = SgSpacing.md)
    ) {
        SgText(text = text, role = SgTextRole.Body, color = colors.onSurface)
    }
}

/** 列表内的危险操作按钮（删除）：浅危险底 + 危险图标，触控区补足 44dp。 */
@Composable
fun DestructiveIconButton(
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalSgColors.current
    SgIconButton(
        icon = SgIcons.DeleteOutline,
        contentDescription = contentDescription,
        onClick = onClick,
        modifier = modifier,
        tint = colors.danger,
        background = colors.dangerSoft,
        size = 36.dp,
        iconSize = 18.dp
    )
}

/* ================================================================== */
/* 弹窗                                                                */
/* ================================================================== */

/** 统一弹窗：HyperOS 进出场（明显回弹缩放 + 淡入淡出），发丝线卡片。全应用 Dialog 共用。
 *
 *  由 [visible] 驱动：父层置 false 后本体仍保持组合、先播退场动画再停止渲染，
 *  因此按钮 / 遮罩 / 返回键任一关闭路径都有退场动画；调用方不要用 `if` 包裹本函数。
 */
@Composable
fun SgDialog(
    visible: Boolean,
    onDismiss: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    icon: (@Composable () -> Unit)? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null
) {
    val colors = LocalSgColors.current
    val dark = LocalSgDark.current
    val glassShape = SgGlassShape.popup
    val reduced = rememberReducedMotion()

    // 0 = 完全收回、1 = 完全展开；临界阻尼（无回弹）
    val progress = remember { Animatable(0f) }
    // Dialog 是否仍参与组合：退场动画播完才移除。
    // 不能用 `visible || progress.value > 0f` 作为组合条件——那样每帧都会重组整个弹窗内容。
    var render by remember { mutableStateOf(visible) }
    // 退场动画期间父层状态可能已清空（如 deleting = null），锁定显隐切换前的文案避免闪变
    var shownTitle by remember { mutableStateOf(title) }
    var shownMessage by remember { mutableStateOf(message) }
    LaunchedEffect(visible, title, message) {
        if (visible) {
            shownTitle = title
            shownMessage = message
        }
    }
    LaunchedEffect(visible) {
        if (visible) {
            render = true
            if (reduced) {
                progress.snapTo(1f)
            } else {
                progress.animateTo(1f, transitionEnter())
            }
        } else {
            if (reduced) {
                progress.snapTo(0f)
            } else {
                progress.animateTo(0f, transitionExit())
            }
            render = false
        }
    }

    if (render) {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            val dialogView = LocalView.current
            DisposableEffect(dialogView) {
                // 去掉系统 Dialog 窗口继承的主题背景，否则圆角卡片外会露出方形窗口底色
                val provider = dialogView.parent as? androidx.compose.ui.window.DialogWindowProvider
                    ?: ((dialogView.parent as? android.view.View)?.parent
                        as? androidx.compose.ui.window.DialogWindowProvider)
                provider?.window?.setBackgroundDrawable(
                    android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
                )
                onDispose {}
            }
            val centered = icon != null
            Box(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 36.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = modifier
                        .fillMaxWidth()
                        .widthIn(max = 440.dp)
                        // 缩放 + 透明度合并到一个图层，并且只在绘制阶段读进度：
                        // 弹窗进出场期间不重组、不重建 Layout
                        .graphicsLayer {
                            val p = progress.value
                            // 进场从 dialogScaleFrom 弹到 1；退场从 1 收到 dialogScaleTo
                            val scaleFrom = if (visible) {
                                SgMotion.dialogScaleFrom
                            } else {
                                SgMotion.dialogScaleTo
                            }
                            val s = scaleFrom + (1f - scaleFrom) * p
                            scaleX = s
                            scaleY = s
                            alpha = p.coerceIn(0f, 1f)
                        }
                        .glassConvex(shape = glassShape)
                        .padding(SgSpacing.dialogPadding)
                ) {
                    if (icon != null) {
                        Box(Modifier.align(Alignment.CenterHorizontally)) { icon() }
                        Spacer(Modifier.height(SgSpacing.lg))
                    }
                    SgText(
                        text = shownTitle,
                        role = SgTextRole.TitleLarge,
                        color = colors.onSurface,
                        textAlign = if (centered) TextAlign.Center else TextAlign.Unspecified,
                        modifier = Modifier.fillMaxWidth()
                    )
                    val msg = shownMessage
                    if (msg != null) {
                        Spacer(Modifier.height(SgSpacing.sm))
                        SgText(
                            text = msg,
                            role = SgTextRole.BodySmall,
                            color = colors.onSurfaceSecondary,
                            textAlign = if (centered) TextAlign.Center else TextAlign.Unspecified,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (content != null) {
                        Spacer(Modifier.height(SgSpacing.lg))
                        content()
                    }
                    Spacer(Modifier.height(SgSpacing.xl))
                    if (dismissButton != null) {
                        dismissButton()
                        Spacer(Modifier.height(SgSpacing.sm))
                    }
                    confirmButton()
                }
            }
        }
    }
}

/**
 * 统一删除确认：应用内底部圆角面板，而不是系统/居中对话框。
 * 危险图标 + 说明 + 危险按钮 + 取消，与应用内其他弹层保持同一套样式。
 */
@Composable
fun DeleteConfirmDialog(
    visible: Boolean,
    message: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    title: String = "删除记录",
    confirmText: String = "删除"
) {
    if (!visible) return
    BackHandler(enabled = true) { onDismiss() }
    val colors = LocalSgColors.current
    SgBottomSheet(onDismiss = onDismiss) { dismiss ->
        SheetHeader(title, onClose = dismiss)
        Column(Modifier.padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(SgShape.large)
                        .background(colors.dangerSoft),
                    contentAlignment = Alignment.Center
                ) {
                    SgIcon(
                        imageVector = SgIcons.DeleteOutline,
                        contentDescription = null,
                        tint = colors.danger,
                        size = 24.dp
                    )
                }
                Spacer(Modifier.width(12.dp))
                SgText(
                    text = message,
                    role = SgTextRole.Body,
                    color = colors.onSurfaceSecondary,
                    modifier = Modifier
                        .weight(1f)
                        .padding(top = 3.dp)
                )
            }
            Spacer(Modifier.height(18.dp))
            DangerButton(
                text = confirmText,
                onClick = onConfirm,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            SecondaryButton(
                text = "取消",
                onClick = dismiss,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

/* ================================================================== */
/* 页面骨架                                                            */
/* ================================================================== */

/**
 * 统一页面骨架：纸底 + 内容区（无顶栏）。
 * 顶部统一避让状态栏，页面标题与操作下沉到内容区与底栏。
 */
@Composable
fun SgScaffold(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val colors = LocalSgColors.current
    Box(
        modifier
            .fillMaxSize()
            .background(colors.bg)
            // 页面背景：极缓慢流动的动态渐变（明度恒定，文字对比度不受影响）
            .sgAnimatedGradient(colors = colors.bgGradient, durationMs = 11000, travel = 0.85f)
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
        ) {
            content()
        }
    }
}

/**
 * 图片大图查看：全屏遮罩 + 居中大图，点遮罩或右上角关闭按钮退出。
 * 对话消息与会话详情共用。
 */
@Composable
fun SgImageViewer(
    path: String,
    onDismiss: () -> Unit,
    /** 传入时右上角多一个删除按钮（详情页删除 AI / 分享加入的图片）。 */
    onDelete: (() -> Unit)? = null
) {
    val colors = LocalSgColors.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        // Telephoto：本地文件交给 Coil 解码，支持双击放大 / 双指缩放 / 单指拖拽平移，
        // 超大图自动分块加载（不 OOM）。单击退出，双击只放大不退出。
        ZoomableAsyncImage(
            model = runCatching { java.io.File(path) }.getOrNull(),
            contentDescription = "查看大图",
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit,
            onClick = { onDismiss() }
        )
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(SgSpacing.md),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val delete = onDelete
            if (delete != null) {
                SgIconButton(
                    icon = SgIcons.DeleteOutline,
                    contentDescription = "删除图片",
                    onClick = {
                        delete()
                        onDismiss()
                    },
                    tint = colors.danger,
                    background = Color.White,
                    size = 40.dp,
                    iconSize = 20.dp
                )
            }
            SgIconButton(
                icon = SgIcons.Close,
                contentDescription = "关闭",
                onClick = onDismiss,
                tint = Color.Black,
                background = Color.White,
                size = 40.dp,
                iconSize = 20.dp
            )
        }
    }
}

/** 内容区限宽修饰：宽屏限宽 720 居中、窄屏满宽。 */
@Composable
fun Modifier.sgContentWidth(): Modifier {
    return this.then(if (isWideScreen()) Modifier.widthIn(max = 720.dp) else Modifier)
}

/**
 * 页面主内容容器：限宽 + 水平居中（桌面/平板窗口下呈现居中卡片列），同时占满高度，
 * 以便内部 weight / fillMaxSize 子项能正确撑开。须放在一个已限高的 Box（contentAlignment = TopCenter）内。
 */
@Composable
fun Modifier.sgPageContainer(): Modifier {
    return this.sgContentWidth().fillMaxWidth().fillMaxHeight()
}
