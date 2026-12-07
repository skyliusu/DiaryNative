package com.mt.pronto.ui.memory

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.mt.pronto.backup.BackupManager
import com.mt.pronto.backup.BackupPrefs
import com.mt.pronto.backup.BackupScope
import com.mt.pronto.backup.BackupSecretStore
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.SgIcon
import com.mt.pronto.ui.SgIcons
import com.mt.pronto.ui.SgSegmentedControl
import com.mt.pronto.ui.SgSpinner
import com.mt.pronto.ui.SgSwitch
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.SgTextField
import com.mt.pronto.ui.SuperellipseShape
import com.mt.pronto.ui.glassConvex
import com.mt.pronto.viewmodel.MemoryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 加密备份 / WebDAV：
 * - 本地加密导出 / 从文件恢复；
 * - WebDAV 上传 / 下载；
 * - 每天首次打开时自动上传（密码由 Keystore 保护）。
 */
@Composable
fun BackupToolScreen(viewModel: MemoryViewModel, onBack: () -> Unit) {
    val colors = LocalSgColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var password by remember { mutableStateOf("") }
    var scopeChoice by remember { mutableStateOf(BackupPrefs.scope(context)) }
    var includeImages by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf(BackupPrefs.webDavUrl(context)) }
    var user by remember { mutableStateOf(BackupPrefs.webDavUser(context)) }
    var davPassword by remember { mutableStateOf("") }
    var auto by remember { mutableStateOf(BackupPrefs.auto(context)) }
    var backupFrequency by remember { mutableStateOf(com.mt.pronto.SettingsPrefs.autoBackupFrequency(context)) }
    var chargingOnly by remember { mutableStateOf(com.mt.pronto.SettingsPrefs.autoBackupChargingOnly(context)) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var plainStatus by remember { mutableStateOf("") }
    var showBackupSettings by remember { mutableStateOf(false) }
    var showWebDav by remember { mutableStateOf(false) }
    val backupEnabled = auto
    val freqLabel = com.mt.pronto.SettingsPrefs.autoBackupFrequencies
        .firstOrNull { it.first == backupFrequency }?.second ?: "已关闭"


    // 纯文本（JSON）导入：对方没有拾光、或加密备份密码丢了时的兜底
    val importJsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) { importMemoriesJson(context, uri) }
                plainStatus = if (ok) "已导入纯文本备份" else "导入失败：文件格式不正确"
                Toast.makeText(context, plainStatus, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val hasStoredBackupPassword = BackupPrefs.backupPasswordEnc(context) != null
    val hasStoredDavPassword = BackupPrefs.webDavPasswordEnc(context) != null

    fun resolveBackupPassword(): String? {
        if (password.isNotBlank()) return password
        return BackupSecretStore.decrypt(BackupPrefs.backupPasswordEnc(context))
    }

    fun persistConfig() {
        BackupPrefs.setScope(context, scopeChoice)
        BackupPrefs.setWebDavUrl(context, url)
        BackupPrefs.setWebDavUser(context, user)
        if (davPassword.isNotBlank()) BackupPrefs.setWebDavPassword(context, davPassword)
        val pwd = resolveBackupPassword()
        if (!pwd.isNullOrBlank()) BackupPrefs.setBackupPassword(context, pwd)
        BackupPrefs.setAuto(context, auto)
    }

    val createFile = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val pwd = resolveBackupPassword()
        if (pwd.isNullOrBlank()) {
            Toast.makeText(context, "请先输入备份密码", Toast.LENGTH_SHORT).show()
            return@rememberLauncherForActivityResult
        }
        busy = true
        scope.launch {
            runCatching {
                val bytes = withContext(Dispatchers.IO) {
                    val json = BackupManager.buildJson(context, scopeChoice, includeImages)
                    BackupManager.encrypt(json, pwd)
                }
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: error("无法写入文件")
                }
            }.onSuccess {
                status = "已导出加密备份"
                Toast.makeText(context, "备份已导出", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "导出失败：${it.message}", Toast.LENGTH_SHORT).show()
            }
            busy = false
        }
    }

    val openFile = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val pwd = resolveBackupPassword()
        if (pwd.isNullOrBlank()) {
            Toast.makeText(context, "请先输入备份密码", Toast.LENGTH_SHORT).show()
            return@rememberLauncherForActivityResult
        }
        busy = true
        scope.launch {
            var hasPrivacy = false
            val imported = withContext(Dispatchers.IO) {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes == null) -2 else {
                    val json = BackupManager.decrypt(bytes, pwd)
                    if (json == null) -2 else {
                        hasPrivacy = json.containsPrivacy()
                        BackupManager.restoreJson(context, json)
                    }
                }
            }
            busy = false
            if (imported >= 0) {
                status = "已恢复 $imported 条记忆" +
                    if (hasPrivacy) "；隐私记忆需在设置中设置隐私密码后查看" else ""
                Toast.makeText(context, status, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "恢复失败：密码错误或文件格式不正确", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun uploadNow() {
        persistConfig()
        val pwd = resolveBackupPassword()
        if (url.isBlank() || pwd.isNullOrBlank()) {
            Toast.makeText(context, "请填写 WebDAV 地址和备份密码", Toast.LENGTH_SHORT).show()
            return
        }
        val davPwd = davPassword.ifBlank {
            BackupSecretStore.decrypt(BackupPrefs.webDavPasswordEnc(context)).orEmpty()
        }
        busy = true
        scope.launch {
            runCatching {
                val ok = withContext(Dispatchers.IO) {
                    val json = BackupManager.buildJson(context, scopeChoice, includeImages)
                    val bytes = BackupManager.encrypt(json, pwd)
                    BackupManager.upload(url, user, davPwd, bytes)
                }
                if (!ok) error("WebDAV 返回失败")
                BackupPrefs.setLastAt(context, System.currentTimeMillis())
            }.onSuccess {
                status = "已上传到 WebDAV"
                Toast.makeText(context, "上传成功", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "上传失败：${it.message}", Toast.LENGTH_SHORT).show()
            }
            busy = false
        }
    }

    fun downloadNow() {
        persistConfig()
        val pwd = resolveBackupPassword()
        if (url.isBlank() || pwd.isNullOrBlank()) {
            Toast.makeText(context, "请填写 WebDAV 地址和备份密码", Toast.LENGTH_SHORT).show()
            return
        }
        val davPwd = davPassword.ifBlank {
            BackupSecretStore.decrypt(BackupPrefs.webDavPasswordEnc(context)).orEmpty()
        }
        busy = true
        scope.launch {
            var hasPrivacy = false
            val imported = runCatching {
                withContext(Dispatchers.IO) {
                    val bytes = BackupManager.download(url, user, davPwd)
                        ?: error("下载失败")
                    val json = BackupManager.decrypt(bytes, pwd) ?: error("密码错误")
                    hasPrivacy = json.containsPrivacy()
                    BackupManager.restoreJson(context, json)
                }
            }
            busy = false
            if (imported.getOrNull() != null && imported.getOrNull()!! >= 0) {
                status = "已从 WebDAV 恢复" +
                    if (hasPrivacy) "；隐私记忆需在设置中设置隐私密码后查看" else ""
                Toast.makeText(context, status, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(
                    context,
                    "恢复失败：${imported.exceptionOrNull()?.message ?: "文件或密码错误"}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    SettingsScaffold("备份与迁移", onBack) {
        SettingsGroup("备份") {
            SettingsLinkRow(
                title = "备份设置",
                subtitle = if (backupEnabled) {
                    "已开启自动备份 · " + freqLabel
                } else {
                    "已关闭自动备份"
                }
            ) { showBackupSettings = !showBackupSettings }
        }
        if (showBackupSettings) {
            Spacer(Modifier.height(8.dp))
            SettingsGroup("") {
                SettingsSwitchRow(
                    title = "自动上传",
                    checked = auto,
                    onCheckedChange = {
                        auto = it
                        BackupPrefs.setAuto(context, it)
                    }
                )
                if (auto) {
                    SettingsDivider()
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        SgSegmentedControl(
                            options = com.mt.pronto.SettingsPrefs.autoBackupFrequencies.map { it.second },
                            selectedIndex = com.mt.pronto.SettingsPrefs.autoBackupFrequencies
                                .indexOfFirst { it.first == backupFrequency }.coerceAtLeast(0),
                            onSelect = { index ->
                                val key = com.mt.pronto.SettingsPrefs.autoBackupFrequencies[index].first
                                backupFrequency = key
                                com.mt.pronto.SettingsPrefs.setAutoBackupFrequency(context, key)
                            }
                        )
                    }
                    if (backupFrequency != "off") {
                        SettingsDivider()
                        SettingsSwitchRow(
                            title = "仅充电时上传",
                            checked = chargingOnly,
                            onCheckedChange = {
                                chargingOnly = it
                                com.mt.pronto.SettingsPrefs.setAutoBackupChargingOnly(context, it)
                            }
                        )
                    }
                }
                SettingsDivider()
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    SgText("备份范围", role = SgTextRole.Body, color = colors.onSurface)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BackupScope.entries.forEach { item ->
                            ToolChip(
                                text = item.label,
                                selected = scopeChoice == item,
                                onClick = { scopeChoice = item }
                            )
                        }
                    }
                }
                SettingsDivider()
                SettingsSwitchRow(
                    title = "包含图片",
                    checked = includeImages,
                    onCheckedChange = { includeImages = it }
                )
                SettingsDivider()
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    SgText("备份密码", role = SgTextRole.Body, color = colors.onSurface)
                    Spacer(Modifier.height(10.dp))
                    SgTextField(
                        value = password,
                        onValueChange = { password = it },
                        placeholder = if (hasStoredBackupPassword) "留空沿用已保存密码" else "至少 6 位，用于加密备份",
                        singleLine = true,
                        keyboardType = KeyboardType.Password,
                        visualTransformation = PasswordVisualTransformation(),
                        shape = SuperellipseShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                SettingsDivider()
                SettingsActionRow("保存配置") {
                    persistConfig()
                    Toast.makeText(context, "配置已保存", Toast.LENGTH_SHORT).show()
                }
            }
        }

        Spacer(Modifier.height(24.dp))
        SettingsGroup("导入与导出") {
            SettingsLinkRow(
                title = "从文件导入",
                onClick = { openFile.launch(arrayOf("application/octet-stream", "*/*")) }
            )
            SettingsDivider()
            SettingsLinkRow(
                title = "导出备份",
                subtitle = "导出到「文件」应用",
                onClick = {
                    createFile.launch(
                        "shiguang-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.getDefault()).format(Date())}.sgbk"
                    )
                }
            )
            SettingsDivider()
            SettingsLinkRow(
                title = "导出纯文本",
                subtitle = "不加密的 JSON，不含图片",
                onClick = {
                    scope.launch {
                        val json = withContext(Dispatchers.IO) { exportMemoriesJson(context) }
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, "拾光纯文本备份")
                                    putExtra(Intent.EXTRA_TEXT, json)
                                }
                            )
                            plainStatus = "已导出纯文本"
                        }.onFailure { plainStatus = "导出失败：${it.message}" }
                    }
                }
            )
            SettingsDivider()
            SettingsLinkRow(
                title = "导入纯文本",
                onClick = { importJsonLauncher.launch("application/json") }
            )
        }

        Spacer(Modifier.height(24.dp))
        SettingsGroup("设备间迁移") {
            SettingsLinkRow(
                title = "设备间迁移",
                subtitle = if (url.isNotBlank()) "WebDAV 已配置" else "用 WebDAV 在设备之间同步备份",
                onClick = { showWebDav = !showWebDav }
            )
        }
        if (showWebDav) {
            Spacer(Modifier.height(8.dp))
            SettingsGroup("") {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    SgTextField(
                        value = url,
                        onValueChange = { url = it },
                        placeholder = "https://dav.example.com/…/shiguang.sgbk",
                        singleLine = true,
                        shape = SuperellipseShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(10.dp))
                    SgTextField(
                        value = user,
                        onValueChange = { user = it },
                        placeholder = "WebDAV 用户名",
                        singleLine = true,
                        shape = SuperellipseShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(10.dp))
                    SgTextField(
                        value = davPassword,
                        onValueChange = { davPassword = it },
                        placeholder = if (hasStoredDavPassword) "留空沿用已保存密码" else "WebDAV 密码 / 应用密码",
                        singleLine = true,
                        keyboardType = KeyboardType.Password,
                        visualTransformation = PasswordVisualTransformation(),
                        shape = SuperellipseShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                SettingsDivider()
                SettingsActionRow("上传备份") { uploadNow() }
                SettingsDivider()
                SettingsActionRow("云端恢复") { downloadNow() }
            }
        }

        if (status.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SgIcon(SgIcons.CheckCircle, null, tint = colors.onSurfaceSecondary, size = 15.dp)
                Spacer(Modifier.width(6.dp))
                SgText(status, role = SgTextRole.Label, color = colors.onSurfaceSecondary)
            }
        }
        if (plainStatus.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            SgText(
                plainStatus,
                role = SgTextRole.Label,
                color = colors.onSurfaceTertiary,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
        }
        if (busy) {
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                SgSpinner(size = 18.dp, color = colors.onSurfaceSecondary)
            }
        }
    }
}

private fun String.containsPrivacy(): Boolean =
    contains("\"privacy\": true") || contains("\"privacy\":true")
