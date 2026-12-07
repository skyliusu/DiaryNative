package com.mt.pronto.backup

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.mt.pronto.data.db.AppDatabase
import com.mt.pronto.data.db.GroupEntity
import com.mt.pronto.data.db.MemoryEntity
import com.mt.pronto.data.db.MessageEntity
import com.mt.pronto.data.db.SessionEntity
import com.mt.pronto.data.db.SnapEntity
import com.mt.pronto.notification.ReminderScheduler
import com.mt.pronto.snap.SnapCategory
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

enum class BackupScope(val label: String) {
    ALL("全部记忆（含隐私）"),
    WITHOUT_PRIVACY("不含隐私记忆"),
    PRIVACY_ONLY("仅隐私记忆")
}

/** 加密备份设置；密码相关字段只保存 Keystore 加密后的密文。 */
object BackupPrefs {
    private fun p(context: Context) =
        context.getSharedPreferences("backup_settings", Context.MODE_PRIVATE)

    fun webDavUrl(context: Context): String = p(context).getString("webdav_url", "").orEmpty()
    fun setWebDavUrl(context: Context, value: String) {
        p(context).edit().putString("webdav_url", value.trim()).apply()
    }

    fun webDavUser(context: Context): String = p(context).getString("webdav_user", "").orEmpty()
    fun setWebDavUser(context: Context, value: String) {
        p(context).edit().putString("webdav_user", value.trim()).apply()
    }

    fun webDavPasswordEnc(context: Context): String? =
        p(context).getString("webdav_password", null)

    fun setWebDavPassword(context: Context, value: String) {
        val enc = BackupSecretStore.encrypt(value)
        p(context).edit().putString("webdav_password", enc).apply()
    }

    fun backupPasswordEnc(context: Context): String? =
        p(context).getString("backup_password", null)

    fun setBackupPassword(context: Context, value: String) {
        val enc = BackupSecretStore.encrypt(value)
        p(context).edit().putString("backup_password", enc).apply()
    }

    fun auto(context: Context): Boolean = p(context).getBoolean("auto", false)
    fun setAuto(context: Context, value: Boolean) {
        p(context).edit().putBoolean("auto", value).apply()
    }

    fun scope(context: Context): BackupScope =
        runCatching {
            BackupScope.valueOf(
                p(context).getString("scope", BackupScope.WITHOUT_PRIVACY.name)
                    ?: BackupScope.WITHOUT_PRIVACY.name
            )
        }.getOrDefault(BackupScope.WITHOUT_PRIVACY)

    fun setScope(context: Context, value: BackupScope) {
        p(context).edit().putString("scope", value.name).apply()
    }

    fun lastAt(context: Context): Long = p(context).getLong("last_at", 0L)
    fun setLastAt(context: Context, value: Long) {
        p(context).edit().putLong("last_at", value).apply()
    }
}

/** 用 Android Keystore 保护自动备份密码 / WebDAV 密码，避免明文落盘。 */
object BackupSecretStore {
    private const val ALIAS = "shiguang_backup_secret"

    private fun key(): SecretKey? = runCatching {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
            ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
                .apply {
                    init(
                        KeyGenParameterSpec.Builder(
                            ALIAS,
                            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                        )
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .build()
                    )
                }.generateKey()
    }.getOrNull()

    fun encrypt(value: String): String? = runCatching {
        if (value.isBlank()) return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key() ?: return null)
        val iv = cipher.iv
        val bytes = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        Base64.encodeToString(iv + bytes, Base64.NO_WRAP)
    }.getOrNull()

    fun decrypt(encoded: String?): String? = runCatching {
        if (encoded.isNullOrBlank()) return null
        val all = Base64.decode(encoded, Base64.NO_WRAP)
        if (all.size < 13) return null
        val iv = all.copyOfRange(0, 12)
        val body = all.copyOfRange(12, all.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key() ?: return null, GCMParameterSpec(128, iv))
        String(cipher.doFinal(body), Charsets.UTF_8)
    }.getOrNull()
}

/**
 * 加密备份：
 * - JSON 数据（记忆 / 分组 / 会话 / 识记）→ PBKDF2 + AES-GCM；
 * - 支持本地文件、WebDAV 上传/下载；
 * - 每天首次打开时按设置自动上传（密码由 Keystore 保护）。
 */
object BackupManager {

    private const val MAGIC = "SGB1"
    private const val VERSION = 2
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    fun autoBackupOnLaunch(context: Context) {
        if (!BackupPrefs.auto(context)) return
        val url = BackupPrefs.webDavUrl(context)
        if (url.isBlank()) return
        // 3.16：频率改由设置里的「自动备份」决定（关闭 / 每天 / 每周），
        // 与备份页的自动备份总开关叠加生效。
        val interval = com.mt.pronto.SettingsPrefs.autoBackupIntervalMs(context)
        if (interval <= 0L) return
        if (System.currentTimeMillis() - BackupPrefs.lastAt(context) < interval) return
        // 仅充电时备份：拿不到电量状态就按「未在充电」处理，宁可这次不备份
        if (com.mt.pronto.SettingsPrefs.autoBackupChargingOnly(context) && !isCharging(context)) return
        val backupPwd = BackupSecretStore.decrypt(BackupPrefs.backupPasswordEnc(context)) ?: return
        val davPwd = BackupSecretStore.decrypt(BackupPrefs.webDavPasswordEnc(context)).orEmpty()
        ioScope.launch {
            runCatching {
                val json = buildJson(context, BackupPrefs.scope(context))
                val bytes = encrypt(json, backupPwd)
                if (upload(url, BackupPrefs.webDavUser(context), davPwd, bytes)) {
                    BackupPrefs.setLastAt(context, System.currentTimeMillis())
                }
            }
        }
    }

    /** 是否正在充电（供「仅充电时自动备份」使用）。 */
    private fun isCharging(context: Context): Boolean = runCatching {
        val manager = context.getSystemService(android.os.BatteryManager::class.java)
        manager?.isCharging == true
    }.getOrDefault(false)

    suspend fun buildJson(
        context: Context,
        scope: BackupScope,
        includeImages: Boolean = false
    ): String {
        val db = AppDatabase.get(context)
        val root = JSONObject().apply {
            put("app", "diary")
            put("format", "shiguang-backup")
            put("version", VERSION)
            put("exportedAt", System.currentTimeMillis())
            put("scope", scope.name)
        }

        val groups = JSONArray()
        db.groupDao().all().forEach { g ->
            groups.put(JSONObject().apply { put("id", g.id); put("name", g.name) })
        }
        root.put("groups", groups)

        val mems = JSONArray()
        db.memoryDao().all()
            .filter {
                when (scope) {
                    BackupScope.ALL -> true
                    BackupScope.WITHOUT_PRIVACY -> !it.privacy
                    BackupScope.PRIVACY_ONLY -> it.privacy
                }
            }
            .forEach { m ->
                val imageData = JSONArray()
                if (includeImages) {
                    var total = 0L
                    m.images.forEachIndexed { index, path ->
                        val file = java.io.File(path)
                        if (file.isFile && file.length() in 1..3_000_000L &&
                            total + file.length() <= 30_000_000L
                        ) {
                            runCatching {
                                val bytes = file.readBytes()
                                total += bytes.size
                                imageData.put(
                                    JSONObject().apply {
                                        put("name", "m${m.id}_$index.jpg")
                                        put(
                                            "data",
                                            Base64.encodeToString(bytes, Base64.NO_WRAP)
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
                mems.put(
                    JSONObject().apply {
                        put("title", m.title)
                        put("content", m.content)
                        put("createdAt", m.createdAt)
                        put("updatedAt", m.updatedAt)
                        put("category", m.category)
                        put("groupId", m.groupId)
                        put("source", m.source)
                        put("images", JSONArray().apply { m.images.forEach { put(it) } })
                        put("imageData", imageData)
                        put("imageHashes", JSONArray().apply { m.imageHashes.forEach { put(it) } })
                        put("links", JSONArray().apply { m.links.forEach { put(it) } })
                        put("tags", JSONArray().apply { m.tags.forEach { put(it) } })
                        put("imageLabels", JSONArray().apply { m.imageLabels.forEach { put(it) } })
                        put("privacy", m.privacy)
                        put("archived", m.archived)
                        put("realtime", m.realtime)
                        put("reminderAt", m.reminderAt)
                        put("reminderLeadMin", m.reminderLeadMin)
                        put("reminderRepeat", m.reminderRepeat)
                        put("birthday", m.birthday)
                    }
                )
            }
        root.put("memories", mems)

        if (scope != BackupScope.PRIVACY_ONLY) {
            val sessions = JSONArray()
            db.sessionDao().all().forEach { s ->
                val messages = JSONArray()
                db.messageDao().ofSession(s.id).forEach { msg ->
                    messages.put(
                        JSONObject().apply {
                            put("role", msg.role)
                            put("content", msg.content)
                            put("sortOrder", msg.sortOrder)
                            put("images", JSONArray().apply { msg.images.forEach { put(it) } })
                            put("createdAt", msg.createdAt)
                        }
                    )
                }
                sessions.put(
                    JSONObject().apply {
                        put("title", s.title)
                        put("createdAt", s.createdAt)
                        put("updatedAt", s.updatedAt)
                        put("messages", messages)
                    }
                )
            }
            root.put("sessions", sessions)

            val snaps = JSONArray()
            db.snapDao().all().forEach { s ->
                snaps.put(
                    JSONObject().apply {
                        put("title", s.title)
                        put("summary", s.summary)
                        put("content", s.content)
                        put("category", s.category.name)
                        put("tags", JSONArray().apply { s.tags.forEach { put(it) } })
                        put("sourcePackage", s.sourcePackage)
                        put("sourceLabel", s.sourceLabel)
                        put("screenTitle", s.screenTitle)
                        put("capturedAt", s.capturedAt)
                        put("imagePath", s.imagePath ?: "")
                        put("trigger", s.trigger)
                    }
                )
            }
            root.put("snaps", snaps)
        }
        return root.toString(2)
    }

    /** 导入备份，返回导入的记忆数；格式非法返回 -1。 */
    suspend fun restoreJson(context: Context, json: String): Int = runCatching {
        val root = JSONObject(json)
        if (root.optString("format") != "shiguang-backup") return -1
        val db = AppDatabase.get(context)

        val groupMap = mutableMapOf<Long, Long>()
        root.optJSONArray("groups")?.let { groups ->
            for (i in 0 until groups.length()) {
                val o = groups.optJSONObject(i) ?: continue
                val oldId = o.optLong("id")
                val newId = db.groupDao().nextId()
                db.groupDao().insert(
                    GroupEntity(
                        id = newId,
                        name = o.optString("name"),
                        createdAt = System.currentTimeMillis()
                    )
                )
                groupMap[oldId] = newId
            }
        }

        var imported = 0
        val mems = root.optJSONArray("memories") ?: JSONArray()
        for (i in 0 until mems.length()) {
            val o = mems.optJSONObject(i) ?: continue
            val newId = db.memoryDao().nextId()
            val restoredImages = mutableListOf<String>()
            o.optJSONArray("imageData")?.let { data ->
                if (data.length() > 0) {
                    val dir = java.io.File(context.filesDir, "backup_images").apply { mkdirs() }
                    for (j in 0 until data.length()) {
                        val item = data.optJSONObject(j) ?: continue
                        runCatching {
                            val bytes = Base64.decode(
                                item.optString("data"),
                                Base64.NO_WRAP
                            )
                            val name = item.optString("name")
                                .ifBlank { "m${newId}_$j.jpg" }
                                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                            val out = java.io.File(dir, "${newId}_$name")
                            out.writeBytes(bytes)
                            restoredImages.add(out.absolutePath)
                        }
                    }
                }
            }
            val memory = MemoryEntity(
                id = newId,
                title = o.optString("title"),
                content = o.optString("content"),
                createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                updatedAt = o.optLong("updatedAt", System.currentTimeMillis()),
                category = o.optString("category", "note"),
                groupId = groupMap[o.optLong("groupId")] ?: 0L,
                source = o.optString("source", "manual"),
                images = restoredImages.ifEmpty { o.stringList("images") },
                imageHashes = o.stringList("imageHashes"),
                links = o.stringList("links"),
                tags = o.stringList("tags"),
                imageLabels = o.stringList("imageLabels"),
                privacy = o.optBoolean("privacy"),
                archived = o.optBoolean("archived"),
                realtime = o.optBoolean("realtime"),
                reminderAt = o.optLong("reminderAt"),
                reminderLeadMin = o.optInt("reminderLeadMin"),
                reminderRepeat = o.optInt("reminderRepeat"),
                birthday = o.optString("birthday", "")
            )
            db.memoryDao().insert(memory)
            if (memory.reminderAt > 0 && !memory.archived) {
                ReminderScheduler.schedule(context, memory)
            }
            imported++
        }

        root.optJSONArray("sessions")?.let { sessions ->
            for (i in 0 until sessions.length()) {
                val o = sessions.optJSONObject(i) ?: continue
                val newSessionId = db.sessionDao().nextId()
                db.sessionDao().insert(
                    SessionEntity(
                        id = newSessionId,
                        title = o.optString("title"),
                        createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                        updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                    )
                )
                o.optJSONArray("messages")?.let { messages ->
                    for (j in 0 until messages.length()) {
                        val msg = messages.optJSONObject(j) ?: continue
                        db.messageDao().insert(
                            MessageEntity(
                                sessionId = newSessionId,
                                role = msg.optString("role", "user"),
                                content = msg.optString("content"),
                                sortOrder = msg.optInt("sortOrder", j),
                                images = msg.stringList("images"),
                                createdAt = msg.optLong("createdAt", System.currentTimeMillis())
                            )
                        )
                    }
                }
            }
        }

        root.optJSONArray("snaps")?.let { snaps ->
            for (i in 0 until snaps.length()) {
                val o = snaps.optJSONObject(i) ?: continue
                db.snapDao().insert(
                    SnapEntity(
                        id = db.snapDao().nextId(),
                        title = o.optString("title"),
                        summary = o.optString("summary"),
                        content = o.optString("content"),
                        category = runCatching<SnapCategory> {
                            SnapCategory.valueOf(o.optString("category"))
                        }.getOrDefault(SnapCategory.OTHER),
                        tags = o.stringList("tags"),
                        sourcePackage = o.optString("sourcePackage"),
                        sourceLabel = o.optString("sourceLabel"),
                        screenTitle = o.optString("screenTitle"),
                        capturedAt = o.optLong("capturedAt", System.currentTimeMillis()),
                        imagePath = o.optString("imagePath").takeIf { it.isNotBlank() },
                        trigger = o.optString("trigger", "manual")
                    )
                )
            }
        }
        imported
    }.getOrDefault(-1)

    fun encrypt(json: String, password: String): ByteArray {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val key = derive(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val body = cipher.doFinal(json.toByteArray(Charsets.UTF_8))
        return MAGIC.toByteArray(Charsets.UTF_8) + salt + iv + body
    }

    fun decrypt(bytes: ByteArray, password: String): String? = runCatching {
        val magicLen = MAGIC.length
        if (bytes.size < magicLen + 16 + 12 + 16) return null
        if (String(bytes, 0, magicLen, Charsets.UTF_8) != MAGIC) return null
        val salt = bytes.copyOfRange(magicLen, magicLen + 16)
        val iv = bytes.copyOfRange(magicLen + 16, magicLen + 28)
        val body = bytes.copyOfRange(magicLen + 28, bytes.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, derive(password, salt), GCMParameterSpec(128, iv))
        String(cipher.doFinal(body), Charsets.UTF_8)
    }.getOrNull()

    private fun derive(password: String, salt: ByteArray): SecretKey {
        val spec = PBEKeySpec(password.toCharArray(), salt, 120_000, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec).encoded
        return SecretKeySpec(bytes, "AES")
    }

    suspend fun upload(url: String, user: String, password: String, bytes: ByteArray): Boolean =
        runCatching {
            val request = Request.Builder()
                .url(url)
                .apply { if (user.isNotBlank()) header("Authorization", Credentials.basic(user, password)) }
                .put(bytes.toRequestBody("application/octet-stream".toMediaType()))
                .build()
            client.newCall(request).execute().use { it.isSuccessful }
        }.getOrDefault(false)

    suspend fun download(url: String, user: String, password: String): ByteArray? =
        runCatching {
            val request = Request.Builder()
                .url(url)
                .apply { if (user.isNotBlank()) header("Authorization", Credentials.basic(user, password)) }
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.bytes() else null
            }
        }.getOrNull()

    private fun JSONObject.stringList(key: String): List<String> {
        val arr = optJSONArray(key) ?: return emptyList()
        return (0 until arr.length()).mapNotNull {
            arr.optString(it).takeIf { value -> value.isNotBlank() }
        }
    }
}
