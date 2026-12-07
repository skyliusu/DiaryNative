package com.mt.pronto.ui.memory

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mt.pronto.AgentPrefs
import com.mt.pronto.aiframework.mcp.McpConfig
import com.mt.pronto.mcp.McpSelfTest
import com.mt.pronto.mcp.McpSelfTestResult
import com.mt.pronto.mcp.McpServer
import com.mt.pronto.mcp.McpServerService
import com.mt.pronto.mcp.McpServerStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.SgIcon
import com.mt.pronto.ui.SgShape
import com.mt.pronto.ui.SgSwitch
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.SgTextField
import com.mt.pronto.ui.sgInteractive
import com.mt.pronto.ui.sgPageContainer
import com.mt.pronto.ui.sgSurface
import com.mt.pronto.ui.SgIcons

/**
 * AI 功能配置：模型接口（地址 / Key / 模型名）与对话模式（Agent 开关）。
 * 直接读写 agentdai_settings，与旧设置页共享同一份配置。
 */
@Composable
fun AiSettingsScreen(onBack: () -> Unit) {
    val colors = LocalSgColors.current
    val context = LocalContext.current

    var apiUrl by remember { mutableStateOf(AgentPrefs.aiApiUrl(context)) }
    var apiKey by remember { mutableStateOf(AgentPrefs.aiApiKey(context)) }
    var model by remember { mutableStateOf(AgentPrefs.aiModel(context)) }
    var agentMode by remember { mutableStateOf(AgentPrefs.agentMode(context)) }
    var aiEnabled by remember { mutableStateOf(AgentPrefs.aiEnabled(context)) }
    var retryOnFail by remember { mutableStateOf(AgentPrefs.aiRetryOnFail(context)) }
    var saveMode by remember { mutableStateOf(AgentPrefs.aiSaveMode(context)) }
    var mcpEnabled by remember { mutableStateOf(AgentPrefs.mcpEnabled(context)) }
    var mcpPort by remember { mutableStateOf(AgentPrefs.mcpPort(context)) }
    var mcpToken by remember { mutableStateOf(AgentPrefs.mcpToken(context)) }
    var mcpAllowLan by remember { mutableStateOf(AgentPrefs.mcpAllowLan(context)) }
    var testingMcp by remember { mutableStateOf(false) }
    var mcpTest by remember { mutableStateOf<McpSelfTestResult?>(null) }
    var showModelConfig by remember { mutableStateOf(false) }
    val mcpScope = rememberCoroutineScope()
    val mcpState by McpServerStatus.state.collectAsStateWithLifecycle()
    val lanIp = remember(mcpAllowLan) {
        if (mcpAllowLan) McpServer.lanIpv4() else null
    }
    // 地址统一由 McpConfig 拼装：设置页显示的地址必须和服务端实际监听的一致，
    // 两处各写一份字符串迟早会漂移（改端口、改路径时最容易漏）。
    val mcpConfig = remember(mcpPort, mcpAllowLan) {
        McpConfig(httpPort = mcpPort, allowLan = mcpAllowLan).normalized()
    }
    val loopbackUrl = mcpConfig.loopbackEndpoint
    val lanUrl = lanIp?.let { ip -> mcpConfig.lanEndpoint?.replace(McpConfig.LAN_HOST, ip) }

    LaunchedEffect(Unit) {
        if (mcpEnabled) McpServerService.ensureRunning(context)
    }

    fun copyMcpConfig() {
        val text = buildString {
            appendLine("拾光 MCP")
            appendLine("地址：$loopbackUrl")
            lanUrl?.let { appendLine("局域网：$it") }
            appendLine("Token：$mcpToken")
            appendLine("协议：Streamable HTTP · 2025-11-25 / 2025-06-18")
            append("小爱接入：在 MiAIPlus 的「插件 → MCP 插件」添加上述地址和 Token")
        }
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText("拾光 MCP", text))
        Toast.makeText(context, "MCP 接入信息已复制", Toast.LENGTH_SHORT).show()
    }

    fun copyMcpToken() {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText("拾光 MCP Token", mcpToken))
        Toast.makeText(context, "Token 已单独复制", Toast.LENGTH_SHORT).show()
    }

    fun restartMcp() {
        AgentPrefs.setMcpPort(context, mcpPort)
        AgentPrefs.setMcpToken(context, mcpToken)
        AgentPrefs.setMcpAllowLan(context, mcpAllowLan)
        mcpTest = null
        if (mcpEnabled) McpServerService.restart(context)
    }

    val configured = apiUrl.isNotBlank() && apiKey.isNotBlank()

    SettingsScaffold(
        title = if (showModelConfig) "AI 模型管理" else "AI 功能",
        onBack = { if (showModelConfig) showModelConfig = false else onBack() }
    ) {
        if (showModelConfig) {
            Spacer(Modifier.height(8.dp))
            SettingsGroup("接口配置") {
                SettingsField("API 地址", apiUrl, "https://.../v1/chat/completions") {
                    apiUrl = it
                    AgentPrefs.setAiApiUrl(context, it.trim())
                }
                SettingsDivider()
                SettingsField("API Key", apiKey, "sk-...") {
                    apiKey = it
                    AgentPrefs.setAiApiKey(context, it.trim())
                }
                SettingsDivider()
                SettingsField("模型名称", model, "gpt-4o-mini") {
                    model = it
                    AgentPrefs.setAiModel(context, it.trim().ifBlank { "gpt-4o-mini" })
                }
            }
            SettingsHint("图片识别需要模型支持视觉输入（如 gpt-4o / qwen-vl-max）；纯文本模型只能看到文字。")
            Spacer(Modifier.height(24.dp))
            SettingsGroup("对话模式") {
                SettingsSwitchRow(
                    "Agent 模式",
                    checked = agentMode,
                    onCheckedChange = {
                        agentMode = it
                        AgentPrefs.setAgentMode(context, it)
                    }
                )
            }
            SettingsHint("开启后由 AI 规划并执行多步任务")
            return@SettingsScaffold
        }

            // 配置状态条
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(SgShape.medium)
                    .sgSurface(shape = SgShape.medium)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SgIcon(
                    if (configured) SgIcons.CheckCircle else SgIcons.Circle,
                    null,
                    tint = if (configured) colors.onSurface else colors.onSurfaceTertiary,
                    size = 20.dp
                )
                Spacer(Modifier.width(10.dp))
                SgText(
                    if (configured) "AI 接口已就绪" else "尚未配置 AI 接口",
                    role = SgTextRole.BodyLarge,
                    color = if (configured) colors.onSurface else colors.onSurfaceSecondary
                )
            }

            Spacer(Modifier.height(24.dp))
            SettingsGroup("AI 功能") {
                SettingsSwitchRow(
                    "启用 AI 功能",
                    checked = aiEnabled,
                    onCheckedChange = {
                        aiEnabled = it
                        AgentPrefs.setAiEnabled(context, it)
                    }
                )
                SettingsDivider()
                SettingsLinkRow(
                    "AI 模型管理",
                    subtitle = "当前模型方案：${if (model.isBlank()) "默认" else model}",
                    onClick = { showModelConfig = true }
                )
            }

            Spacer(Modifier.height(24.dp))
            SettingsGroup("体验配置") {
                SettingsSwitchRow(
                    "分析失败时自动重试",
                    checked = retryOnFail,
                    onCheckedChange = {
                        retryOnFail = it
                        AgentPrefs.setAiRetryOnFail(context, it)
                    }
                )
            }
            SettingsHint("可能会消耗较多词元")
            Spacer(Modifier.height(24.dp))
            SettingsGroup("") {
                SettingsSwitchRow(
                    "节省模式",
                    checked = saveMode,
                    onCheckedChange = {
                        saveMode = it
                        AgentPrefs.setAiSaveMode(context, it)
                    }
                )
            }
            SettingsHint("降低识别的费用，识别精度可能会降低")

            Spacer(Modifier.height(24.dp))
            SettingsGroup("实验性功能") {
                SettingsSwitchRow(
                    "MCP Server",
                    checked = mcpEnabled,
                    onCheckedChange = {
                        mcpEnabled = it
                        AgentPrefs.setMcpEnabled(context, it)
                        if (it) McpServerService.start(context) else McpServerService.stop(context)
                    }
                )
            }
            SettingsHint("允许其他应用通过 MCP 协议访问拾光")
            Spacer(Modifier.height(24.dp))
            SettingsGroup("") {
                if (mcpEnabled) {
                    SettingsDivider()
                    McpStatusRow(
                        text = when {
                            mcpState.error != null -> "启动失败：${mcpState.error}"
                            mcpState.running -> "运行中 · 端口 ${mcpState.port}"
                            mcpState.starting -> "正在启动…"
                            else -> "未运行"
                        },
                        ok = mcpState.running,
                        error = mcpState.error != null
                    )
                    SettingsDivider()
                    SettingsField(
                        "端口",
                        mcpPort.toString(),
                        "8711"
                    ) { raw ->
                        val port = raw.trim().toIntOrNull()?.coerceIn(1024, 65535) ?: 8711
                        mcpPort = port
                        AgentPrefs.setMcpPort(context, port)
                    }
                    SettingsDivider()
                    SettingsField(
                        "访问 Token",
                        mcpToken,
                        "自动生成"
                    ) { raw ->
                        val token = raw.trim()
                        if (token.isNotBlank()) {
                            mcpToken = token
                            AgentPrefs.setMcpToken(context, token)
                        }
                    }
                    SettingsDivider()
                    SettingsSwitchRow(
                        "允许局域网访问",
                        if (mcpAllowLan) "监听 0.0.0.0，同一局域网可访问" else "默认只监听 127.0.0.1",
                        checked = mcpAllowLan,
                        onCheckedChange = { next ->
                            mcpAllowLan = next
                            AgentPrefs.setMcpAllowLan(context, next)
                            if (mcpEnabled) McpServerService.restart(context)
                        }
                    )
                    SettingsDivider()
                    SettingsActionRow("复制接入信息") { copyMcpConfig() }
                    SettingsDivider()
                    SettingsActionRow("只复制 Token") { copyMcpToken() }
                    SettingsDivider()
                    SettingsActionRow(if (testingMcp) "测试中…" else "测试 MCP 服务") {
                        if (!testingMcp) {
                            testingMcp = true
                            mcpTest = null
                            mcpScope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    McpSelfTest.run(
                                        port = mcpPort,
                                        token = mcpToken,
                                        path = mcpConfig.httpPath,
                                        allowLan = mcpAllowLan
                                    )
                                }
                                testingMcp = false
                                mcpTest = result
                            }
                        }
                    }
                    SettingsDivider()
                    SettingsActionRow("重启 MCP 服务") {
                        restartMcp()
                        Toast.makeText(context, "正在重启 MCP 服务", Toast.LENGTH_SHORT).show()
                    }
                    SettingsDivider()
                    SettingsActionRow("重新生成 Token") {
                        mcpToken = AgentPrefs.regenerateMcpToken(context)
                        if (mcpEnabled) McpServerService.restart(context)
                        Toast.makeText(context, "Token 已更新，请同步到小爱", Toast.LENGTH_SHORT).show()
                    }
                }
            }

            if (mcpEnabled) {
                Spacer(Modifier.height(10.dp))
                mcpTest?.let { result ->
                    SettingsInfoCard(
                        result.message,
                        tint = if (result.ok) colors.surfaceVariant else colors.dangerSoft
                    )
                    Spacer(Modifier.height(10.dp))
                }
                SettingsInfoCard(
                    "本机地址：$loopbackUrl\n" +
                        (lanUrl?.let { "局域网：$it\n" } ?: "") +
                        "协议：Streamable HTTP · 2025-11-25 / 2025-06-18"
                )
                Spacer(Modifier.height(10.dp))
                SettingsInfoCard(
                    "接入小爱：超级小爱需要安装支持 HTTP MCP 的模块（如 MiAIPlus）。" +
                        "在 MiAIPlus 的「插件 → MCP 插件」添加本页地址和 Token，协议选 " +
                        "2025-11-25（或 2025-06-18），点「获取工具」后启用即可。原生小爱不直接支持添加 MCP。"
                )
            }

            Spacer(Modifier.height(24.dp))
            SettingsActionRow("恢复默认", danger = true) {
                McpServerService.stop(context)
                AgentPrefs.resetAi(context)
                aiEnabled = true
                retryOnFail = false
                saveMode = false
                mcpEnabled = false
                mcpPort = 8711
                mcpToken = AgentPrefs.mcpToken(context)
                mcpAllowLan = false
                mcpTest = null
                testingMcp = false
            }

            Spacer(Modifier.height(24.dp))
            SettingsSection("模型配置") {
                SettingsField("API 地址", apiUrl, "https://.../v1/chat/completions") {
                    apiUrl = it
                    AgentPrefs.setAiApiUrl(context, it.trim())
                }
                SettingsField("API Key", apiKey, "sk-...") {
                    apiKey = it
                    AgentPrefs.setAiApiKey(context, it.trim())
                }
                SettingsField("模型名称", model, "gpt-4o-mini") {
                    model = it
                    AgentPrefs.setAiModel(context, it.trim().ifBlank { "gpt-4o-mini" })
                }
            }

            Spacer(Modifier.height(24.dp))
            SettingsInfoCard(
                "模型的地址、Key 与名称已移到「AI 模型管理」。"
            )
    }
}

/** 分组：小节标题 + 行内容（纯白纸上靠发丝线分隔）。 */
@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    SettingsGroup(title, content)
}

@Composable
private fun McpStatusRow(text: String, ok: Boolean, error: Boolean) {
    val colors = LocalSgColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(SgShape.full)
                .background(
                    if (error) colors.danger else if (ok) colors.onSurface else colors.onSurfaceTertiary
                )
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            SgText("服务状态", role = SgTextRole.Body, color = colors.onSurface)
            SgText(
                text,
                role = SgTextRole.Label,
                color = if (error) colors.danger else colors.onSurfaceSecondary
            )
        }
    }
}

/** 单行输入字段：标题 + 输入框，输入即落盘。 */
@Composable
private fun SettingsField(
    label: String,
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit
) {
    val colors = LocalSgColors.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        SgText(label, role = SgTextRole.Label, color = colors.onSurfaceSecondary)
        Spacer(Modifier.height(6.dp))
        SgTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = placeholder,
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
