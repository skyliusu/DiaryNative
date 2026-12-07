package com.mt.pronto.data.settings

import androidx.datastore.core.Serializer
import com.mt.pronto.data.settings.proto.AppSettings
import com.squareup.wire.ProtoAdapter
import okio.Buffer
import okio.ByteString
import java.io.InputStream
import java.io.OutputStream

/**
 * DataStore 的序列化器：用 Wire 生成的 [ProtoAdapter] 在 [AppSettings] 与字节之间转换。
 * 兼容空文件（首次启动）——返回 [DEFAULT]。
 */
object AppSettingsSerializer : Serializer<AppSettings> {
    override val defaultValue: AppSettings = DEFAULT

    override suspend fun readFrom(input: InputStream): AppSettings = try {
        val bytes = input.readBytes()
        if (bytes.isEmpty()) DEFAULT else AppSettings.ADAPTER.decode(ByteString.of(*bytes))
    } catch (e: Exception) {
        // 协议演进/损坏时退回默认，绝不因设置读取失败导致启动崩溃
        DEFAULT
    }

    override suspend fun writeTo(t: AppSettings, output: OutputStream) {
        val bytes = AppSettings.ADAPTER.encode(t)
        val buffer = Buffer().write(bytes)
        output.write(buffer.readByteArray())
    }
}

/** 合理默认值（proto3 默认是空串/false，这里给出产品默认值）。 */
val DEFAULT: AppSettings = AppSettings(
    themeColor = "orange",
    dividerVisible = true,
    appIcon = "default",
    themeEngine = "glass",
    ai = com.mt.pronto.data.settings.proto.AiConfig(
        enabled = true,
        apiUrl = "",
        model = "gpt-4o-mini",
        apiStyle = "OPENAI_CHAT",
        persona = "default",
        retryOnFail = false,
        saveMode = "normal",
        hasApiKey = false,
        agentMode = false,
        autoAnalyze = false,
    ),
    backup = com.mt.pronto.data.settings.proto.BackupPolicy(frequency = "off", chargingOnly = false),
    update = com.mt.pronto.data.settings.proto.UpdatePolicy(remind = true, betaChannel = false),
    quickFeatures = listOf("new", "timeline", "search", "privacy"),
    groupOrder = emptyList(),
    appearance = com.mt.pronto.data.settings.proto.Appearance(
        darkMode = false,
        waterfallLayout = false,
        bottomBarTabs = "MEMORY,GROUPS,REMINDERS",
        themeIcon = false,
        hideBackground = false,
    ),
    privacy = com.mt.pronto.data.settings.proto.Privacy(
        appLockOn = false,
        lockTimeout = 300,
        biometricEnabled = false,
        privacyMemoryOn = false,
        notificationMemoryOn = false,
        notificationMemorySeparate = false,
        notificationApps = "",
        notificationKeywords = "",
    ),
    notification = com.mt.pronto.data.settings.proto.Notification(
        realtimeDefault = false,
        screenshotAnalyze = false,
    ),
)
