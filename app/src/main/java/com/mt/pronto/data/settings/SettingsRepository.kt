package com.mt.pronto.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.dataStore
import com.mt.pronto.data.settings.proto.AiConfig
import com.mt.pronto.data.settings.proto.AppSettings
import com.mt.pronto.data.settings.proto.Appearance
import com.mt.pronto.data.settings.proto.BackupPolicy
import com.mt.pronto.data.settings.proto.Notification
import com.mt.pronto.data.settings.proto.Privacy
import com.mt.pronto.data.settings.proto.UpdatePolicy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/**
 * 结构化设置的统一入口。UI 观察 [settings]（Flow），写入走 [update]。
 * 敏感值不在 Protobuf 内，只有 hasXxx 标记；真实密文在 data.flags.Flags。
 */
interface SettingsRepository {
    val settings: Flow<AppSettings>
    suspend fun get(): AppSettings
    suspend fun update(transform: (AppSettings) -> AppSettings)
    suspend fun reset()
}

private val Context.appSettingsStore: DataStore<AppSettings> by dataStore(
    fileName = "app_settings.pb",
    serializer = AppSettingsSerializer,
)

class ProtoSettingsRepository(private val context: Context) : SettingsRepository {
    private val store: DataStore<AppSettings>
        get() = context.applicationContext.appSettingsStore

    override val settings: Flow<AppSettings> = store.data

    override suspend fun get(): AppSettings = store.data.first()

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        store.updateData { current -> transform(current) }
    }

    override suspend fun reset() {
        store.updateData { DEFAULT }
    }
}

/** 便捷：只改 AI 子配置。 */
suspend fun SettingsRepository.updateAi(transform: (AiConfig) -> AiConfig) {
    update { s -> s.copy(ai = transform(s.ai ?: AiConfig())) }
}

/** 便捷：只改 Privacy 子配置。 */
suspend fun SettingsRepository.updatePrivacy(transform: (Privacy) -> Privacy) {
    update { s -> s.copy(privacy = transform(s.privacy ?: Privacy())) }
}

/** 便捷：只改 Appearance 子配置。 */
suspend fun SettingsRepository.updateAppearance(transform: (Appearance) -> Appearance) {
    update { s -> s.copy(appearance = transform(s.appearance ?: Appearance())) }
}

/** 便捷：只改 Backup 子配置。 */
suspend fun SettingsRepository.updateBackup(transform: (BackupPolicy) -> BackupPolicy) {
    update { s -> s.copy(backup = transform(s.backup ?: BackupPolicy())) }
}

/** 便捷：只改 Update 子配置。 */
suspend fun SettingsRepository.updateUpdate(transform: (UpdatePolicy) -> UpdatePolicy) {
    update { s -> s.copy(update = transform(s.update ?: UpdatePolicy())) }
}

/** 便捷：只改 Notification 子配置。 */
suspend fun SettingsRepository.updateNotification(transform: (Notification) -> Notification) {
    update { s -> s.copy(notification = transform(s.notification ?: Notification())) }
}
