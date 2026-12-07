package com.mt.pronto.ui.memory

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.mt.pronto.AgentPrefs
import com.mt.pronto.AppLock
import com.mt.pronto.BiometricHelper
import com.mt.pronto.ui.LocalSgColors
import com.mt.pronto.ui.PrimaryButton
import com.mt.pronto.ui.SgText
import com.mt.pronto.ui.SgTextRole
import com.mt.pronto.ui.SgTextField

/** 隐私记忆设置：启用开关 + 生物识别 + 修改 PIN。 */
@Composable
fun PrivacySettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val colors = LocalSgColors.current

    var on by remember { mutableStateOf(AgentPrefs.privacyMemoryOn(context)) }
    var bio by remember { mutableStateOf(AgentPrefs.biometricEnabled(context)) }
    var showPinSheet by remember { mutableStateOf(false) }
    var showPrivacyPinSheet by remember { mutableStateOf(false) }
    var showDecoyPinSheet by remember { mutableStateOf(false) }
    var ownPrivacyPin by remember { mutableStateOf(AgentPrefs.hasOwnPrivacyPin(context)) }
    var decoySet by remember { mutableStateOf(AgentPrefs.hasDecoyPin(context)) }
    var askRemovePin by remember { mutableStateOf(false) }
    // PIN 响应式读取：清除/设置后本页状态立刻同步（磁盘上只有哈希，这里只关心是否已设置）
    val hasPin by AgentPrefs.observeHasPin(context)
        .collectAsState(initial = AgentPrefs.hasAppLockPin(context))
    var appLockOn by remember { mutableStateOf(AgentPrefs.appLockOn(context)) }

    SettingsScaffold("隐私记忆", onBack) {
        SettingsGroup("") {
            SettingsSwitchRow(
                "启用隐私记忆",
                "标记为隐私的记忆默认隐藏，需验证后查看",
                checked = on,
                onCheckedChange = { next ->
                    if (next && !hasPin) {
                        showPinSheet = true // 先设置 PIN，再开启
                    } else {
                        on = next
                        AgentPrefs.setPrivacyMemoryOn(context, next)
                        // 关闭隐私记忆 = 关闭隐私密码：应用锁没开就把 PIN 一起清掉，
                        // 否则会出现「关了隐私还要输密码」的残留状态。
                        if (!next && !AgentPrefs.appLockOn(context)) {
                            AgentPrefs.clearPin(context)
                            bio = false
                            AgentPrefs.setBiometricEnabled(context, false)
                        }
                    }
                }
            )
            SettingsDivider()
            SettingsSwitchRow(
                "生物识别验证",
                if (on) null else "需先启用隐私记忆",
                checked = bio,
                enabled = on,
                onCheckedChange = {
                    bio = it
                    AgentPrefs.setBiometricEnabled(context, it)
                }
            )
            SettingsDivider()
            SettingsLinkRow(
                if (hasPin) "修改 PIN 码" else "设置 PIN 码",
                if (hasPin) "已设置" else "未设置"
            ) {
                showPinSheet = true
            }
            if (hasPin) {
                SettingsDivider()
                SettingsLinkRow(
                    "关闭隐私密码",
                    if (appLockOn) "应用锁开启中，需先关闭应用锁" else "清除 PIN，不再要求验证"
                ) {
                    askRemovePin = true
                }
            }
            SettingsDivider()
            SettingsSwitchRow(
                "应用锁",
                if (hasPin) "启动拾光时验证 PIN" else "需先设置 PIN",
                checked = appLockOn,
                enabled = hasPin,
                onCheckedChange = { next ->
                    appLockOn = next
                    AgentPrefs.setAppLockOn(context, next)
                }
            )
            SettingsDivider()
            SettingsLinkRow(
                "隐私空间密码",
                if (ownPrivacyPin) "独立密码" else "跟随应用锁 PIN"
            ) {
                showPrivacyPinSheet = true
            }
            if (ownPrivacyPin && hasPin) {
                SettingsDivider()
                SettingsLinkRow(
                    "恢复跟随应用锁 PIN",
                    "清除独立隐私密码，改用应用锁 PIN"
                ) {
                    AgentPrefs.clearPrivacyPin(context)
                    ownPrivacyPin = false
                }
            }
            SettingsDivider()
            SettingsLinkRow(
                "诱饵 PIN",
                if (decoySet) "已设置 · 输入后进入空白隐私页" else "未设置"
            ) {
                showDecoyPinSheet = true
            }
            if (decoySet) {
                SettingsDivider()
                SettingsLinkRow(
                    "清除诱饵 PIN",
                    "清除后输入真实隐私密码直接进入隐私空间"
                ) {
                    AgentPrefs.clearDecoyPin(context)
                    decoySet = false
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        SettingsInfoCard(
            "把单条记忆标记为「隐私」后，它会从普通记忆页隐藏。在记忆页顶部下拉并完成验证后，"
                + "进入独立的隐私记忆页面；离开页面 / 切到后台会自动上锁，并禁止截屏与最近任务预览。"
                + "隐私空间可以设置独立密码；诱饵 PIN 会进入外观相同但没有真实数据的空白页。"
                + "关闭「启用隐私记忆」会同时清除应用锁 PIN（应用锁仍开启时保留）。"
        )
    }

    if (showPinSheet) {
        PinSetupSheet(
            onDismiss = { showPinSheet = false },
            onDone = {
                on = true
                AgentPrefs.setPrivacyMemoryOn(context, true)
                showPinSheet = false
            }
        )
    }

    if (showPrivacyPinSheet) {
        PinSetupSheet(
            title = "设置隐私空间密码",
            description = "独立于应用锁，只用于进入隐私记忆空间；至少 4 位。",
            validate = {
                if (AgentPrefs.hasDecoyPin(context) && AgentPrefs.verifyDecoyPin(context, it)) {
                    "不能与诱饵 PIN 相同"
                } else null
            },
            onSave = {
                AgentPrefs.setPrivacyPin(context, it)
                ownPrivacyPin = true
            },
            onDismiss = { showPrivacyPinSheet = false },
            onDone = { showPrivacyPinSheet = false }
        )
    }
    if (showDecoyPinSheet) {
        PinSetupSheet(
            title = "设置诱饵 PIN",
            description = "输入这个 PIN 会进入外观相同、但没有真实数据的空白隐私页；至少 4 位。",
            validate = {
                when {
                    !AgentPrefs.hasPrivacyPin(context) -> "请先设置隐私空间密码"
                    AgentPrefs.verifyPrivacyPin(context, it) -> "不能与真实隐私密码相同"
                    else -> null
                }
            },
            onSave = {
                AgentPrefs.setDecoyPin(context, it)
                decoySet = true
            },
            onDismiss = { showDecoyPinSheet = false },
            onDone = { showDecoyPinSheet = false }
        )
    }

    com.mt.pronto.ui.DeleteConfirmDialog(
        visible = askRemovePin,
        title = "关闭隐私密码",
        message = "清除 PIN 后会同时关闭隐私记忆，隐私内容将重新隐藏且无法进入隐私空间。确定继续？",
        confirmText = "关闭",
        onConfirm = {
            AgentPrefs.clearPin(context)
            // 没有 PIN 就无法进入独立隐私页，必须同时关闭隐私记忆，
            // 否则隐私内容会从普通页和隐私页同时消失。
            AgentPrefs.setPrivacyMemoryOn(context, false)
            on = false
            bio = false
            AgentPrefs.setBiometricEnabled(context, false)
            askRemovePin = false
        },
        onDismiss = { askRemovePin = false }
    )
}

/** 设置 / 修改 PIN：两次输入一致且 4-8 位。 */
@Composable
private fun PinSetupSheet(
    onDismiss: () -> Unit,
    onDone: () -> Unit,
    title: String = "设置 PIN 码",
    description: String = "设置 4-8 位 PIN，用于隐私记忆验证（与应用锁共用）。",
    validate: (String) -> String? = { null },
    onSave: ((String) -> Unit)? = null
) {
    val context = LocalContext.current
    val colors = LocalSgColors.current
    val view = androidx.compose.ui.platform.LocalView.current
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    val activity = view.context.findActivity()
    androidx.compose.runtime.DisposableEffect(activity) {
        com.mt.pronto.ui.SecureWindow.acquire(activity)
        onDispose { com.mt.pronto.ui.SecureWindow.release(activity) }
    }

    val submit: () -> Unit = {
        val validation = validate(pin)
        when {
            pin.length < 4 -> error = "PIN 至少 4 位"
            pin != confirm -> error = "两次输入不一致"
            validation != null -> error = validation
            else -> {
                (onSave ?: { AppLock.setPin(context, it) })(pin)
                onDone()
            }
        }
    }

    SgBottomSheet(onDismiss = onDismiss) { dismiss ->
        SheetHeader(title, onClose = dismiss)
        Column(Modifier.padding(horizontal = 20.dp)) {
            SgText(
                description,
                role = SgTextRole.Label,
                color = colors.onSurfaceSecondary
            )
            Spacer(Modifier.height(12.dp))
            SgTextField(
                value = pin,
                onValueChange = { pin = it.filter { c -> c.isDigit() }.take(8); error = null },
                placeholder = "输入 PIN",
                singleLine = true,
                keyboardType = KeyboardType.NumberPassword,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            SgTextField(
                value = confirm,
                onValueChange = { confirm = it.filter { c -> c.isDigit() }.take(8); error = null },
                placeholder = "确认 PIN",
                singleLine = true,
                keyboardType = KeyboardType.NumberPassword,
                isError = error != null,
                errorText = error,
                modifier = Modifier.fillMaxWidth(),
                onDone = submit
            )
            Spacer(Modifier.height(16.dp))
            PrimaryButton(
                text = "确认",
                onClick = submit,
                enabled = pin.isNotBlank() && confirm.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}
