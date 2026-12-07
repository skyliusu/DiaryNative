package com.mt.pronto.data.export

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.os.Binder
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.BaseColumns
import com.mt.pronto.DiaryApplication
import com.mt.pronto.data.db.GroupEntity
import com.mt.pronto.data.db.MemoryEntity
import com.mt.pronto.data.repository.GroupRepository
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/**
 * 签名级只读导出（PLAN §14.5 方案 C）：给双装的 `app-rs` 读同一份记忆。
 *
 * - authority = `com.diary.app.memories`（随 applicationId）
 * - 仅同签名调用方可 query；写接口一律拒绝
 * - `payload` 列：JSON `{ memories, groups }`，字段 camelCase = Room 列名 = Rust serde
 */
/**
 * 给 Rust 的 JSON 必须显式写出默认值：kotlinx.serialization 默认 `encodeDefaults=false`，
 * 否则 `protocolVersion`、`mode`、空 `state` 这些等于默认值的字段会被省略，
 * Rust 侧就得为「缺字段」额外兜底（对面已经兜了，但线上格式保持完整更好排查）。
 */
private val bridgeJson = Json { encodeDefaults = true }

class MemoriesExportProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun query(
        uri: android.net.Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        enforceSameSignature()
        val app = context?.applicationContext as? DiaryApplication
            ?: return emptyCursor()
        // /count → P2-5 行数自检（Rust 侧核对 Provider 报的行数与自身解析条数）
        if (uri.path?.contains("count") == true || selection == "count") {
            return try {
                val container = app.container
                val json = runBlocking {
                    runCatching { container.rustCommandClient.pullAndApply() }
                    org.json.JSONObject().apply {
                        put("memories", container.database.memoryDao().count())
                        put("groups", container.database.groupDao().count())
                    }.toString()
                }
                MatrixCursor(arrayOf(BaseColumns._ID, COLUMN_PAYLOAD)).apply {
                    addRow(arrayOf<Any>(1L, json))
                }
            } catch (e: Exception) {
                emptyCursor()
            }
        }
        // /llm → AI 配置（给 Rust 聊天用）
        if (uri.path?.contains("llm") == true || selection == "llm") {
            return try {
                val ctx = app
                val json = org.json.JSONObject().apply {
                    put("baseUrl", com.mt.pronto.AgentPrefs.aiApiUrl(ctx))
                    put("apiKey", com.mt.pronto.AgentPrefs.aiApiKey(ctx))
                    put("model", com.mt.pronto.AgentPrefs.aiModel(ctx))
                }.toString()
                MatrixCursor(arrayOf(BaseColumns._ID, COLUMN_PAYLOAD)).apply {
                    addRow(arrayOf<Any>(1L, json))
                }
            } catch (e: Exception) {
                emptyCursor()
            }
        }
        // /thumbs → 卡片缩略图（Rust 包读不到 Kotlin 的私有目录，只能由主包解码后 base64 交出去）
        if (uri.path?.contains("thumbs") == true || selection == "thumbs") {
            return try {
                val wanted = org.json.JSONArray(selectionArgs?.getOrNull(0) ?: "[]")
                val maxSide = selectionArgs?.getOrNull(1)?.toIntOrNull()?.coerceIn(64, 512) ?: 256
                val thumbs = org.json.JSONObject()
                val root = context?.filesDir?.parentFile?.absolutePath.orEmpty()
                for (i in 0 until minOf(wanted.length(), MAX_THUMBS)) {
                    val path = wanted.optString(i, "")
                    if (path.isBlank() || root.isEmpty() || !path.startsWith(root)) continue
                    encodeThumb(path, maxSide)?.let { thumbs.put(path, it) }
                }
                val json = org.json.JSONObject().apply {
                    put("maxSide", maxSide)
                    put("thumbs", thumbs)
                }.toString()
                MatrixCursor(arrayOf(BaseColumns._ID, COLUMN_PAYLOAD)).apply {
                    addRow(arrayOf<Any>(1L, json))
                }
            } catch (e: Exception) {
                emptyCursor()
            }
        }
        return try {
            val container = app.container
            // P2-2：带 since 参数就只发增量，否则全量
            val since = uri.getQueryParameter("since")?.toLongOrNull() ?: 0L
            val payload = runBlocking {
                // 导出前先消费 app-rs 尚未落库的写命令，保证导出的快照包含最新写入
                runCatching { container.rustCommandClient.pullAndApply() }
                val serverTime = System.currentTimeMillis()
                val memoryDao = container.database.memoryDao()
                val groups = GroupRepository(
                    container.database.groupDao(),
                    memoryDao,
                ).all()
                if (since > 0) {
                    val states = memoryDao.syncStates()
                    val changed = memoryDao.changedSince(since)
                    val delta = ExportDelta(
                        protocolVersion = 1,
                        mode = "delta",
                        serverTime = serverTime,
                        since = since,
                        memories = changed,
                        groups = groups,
                        state = states.map { listOf(it.id, it.updatedAt, it.deletedAt) },
                        counts = ExportCounts(memories = states.size, groups = groups.size),
                    )
                    bridgeJson.encodeToString(ExportDelta.serializer(), delta)
                } else {
                    val memories = container.memoryRepository.all()
                    val bundle = ExportBundle(
                        memories = memories,
                        groups = groups,
                        serverTime = serverTime,
                        counts = ExportCounts(memories = memories.size, groups = groups.size),
                    )
                    bridgeJson.encodeToString(ExportBundle.serializer(), bundle)
                }
            }
            MatrixCursor(arrayOf(BaseColumns._ID, COLUMN_PAYLOAD)).apply {
                addRow(arrayOf<Any>(1L, payload))
            }
        } catch (e: Exception) {
            // 读库失败也返回空 cursor，避免调用方崩溃
            emptyCursor()
        }
    }

    override fun getType(uri: android.net.Uri): String =
        "vnd.android.cursor.item/vnd.pronto.memories.json"

    override fun insert(uri: android.net.Uri, values: ContentValues?): android.net.Uri? =
        throw UnsupportedOperationException("read-only")

    override fun delete(uri: android.net.Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("read-only")

    override fun update(
        uri: android.net.Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException("read-only")

    override fun openFile(uri: android.net.Uri, mode: String): ParcelFileDescriptor =
        throw UnsupportedOperationException("read-only")

    override fun call(method: String, arg: String?, extras: android.os.Bundle?): android.os.Bundle {
        enforceSameSignature()
        if (method != METHOD_PULL_COMMANDS) return android.os.Bundle.EMPTY
        val app = context?.applicationContext as? DiaryApplication ?: return android.os.Bundle.EMPTY
        val report = runCatching {
            runBlocking { app.container.rustCommandClient.pullAndApply() }
        }.getOrNull() ?: return android.os.Bundle.EMPTY
        return android.os.Bundle().apply {
            putInt("fetched", report.fetched)
            putInt("applied", report.applied)
            putInt("skipped", report.skipped)
            putInt("failed", report.failed)
            putInt("remaining", report.remaining)
        }
    }


    /**
     * 把本地图片读成 `data:image/jpeg;base64,…`：先按 2 的幂采样解码，再按最长边缩到 [maxSide]。
     * 只用于给 Rust 版渲染列表缩略图；失败返回 null 由调用方跳过。
     */
    private fun encodeThumb(path: String, maxSide: Int): String? = try {
        val file = java.io.File(path)
        if (!file.isFile || file.length() <= 0L) return null
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        while (longest / (sample * 2) >= maxSide) sample *= 2
        val decoded = android.graphics.BitmapFactory.decodeFile(
            path,
            android.graphics.BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null
        val scale = maxSide.toFloat() / maxOf(decoded.width, decoded.height)
        val scaled = if (scale < 1f) {
            android.graphics.Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).toInt().coerceAtLeast(1),
                (decoded.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            decoded
        }
        val out = java.io.ByteArrayOutputStream()
        scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 78, out)
        if (scaled !== decoded) scaled.recycle()
        decoded.recycle()
        "data:image/jpeg;base64," + android.util.Base64.encodeToString(
            out.toByteArray(),
            android.util.Base64.NO_WRAP,
        )
    } catch (e: Throwable) {
        null
    }

    private fun emptyCursor(): Cursor =
        MatrixCursor(arrayOf(BaseColumns._ID, COLUMN_PAYLOAD))

    private fun enforceSameSignature() {
        val callingUid = Binder.getCallingUid()
        if (callingUid == android.os.Process.myUid()) return
        val ctx = context ?: throw SecurityException("no context")
        val pm = ctx.packageManager
        val mine = signatureSet(ctx.packageName, pm) ?: throw SecurityException("self sig")
        val packages = pm.getPackagesForUid(callingUid) ?: throw SecurityException("uid $callingUid")
        for (pkg in packages) {
            if (signatureSet(pkg, pm) == mine) return
        }
        throw SecurityException("caller signature mismatch uid=$callingUid")
    }

    private fun signatureSet(pkg: String, pm: android.content.pm.PackageManager): Set<String>? {
        return try {
            val info = if (Build.VERSION.SDK_INT >= 28) {
                pm.getPackageInfo(pkg, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, android.content.pm.PackageManager.GET_SIGNATURES)
            }
            val sigs = if (Build.VERSION.SDK_INT >= 28) {
                info.signingInfo?.apkContentsSigners
            } else {
                @Suppress("DEPRECATION")
                info.signatures
            } ?: return null
            sigs.map { digest(it.toByteArray()) }.toSet()
        } catch (_: Exception) {
            null
        }
    }

    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    companion object {
        /** 单次最多返回多少张缩略图（防止一次 query 传输过大）。 */
        private const val MAX_THUMBS = 64

        const val AUTHORITY = "com.diary.app.memories"
        const val COLUMN_PAYLOAD = "payload"
        const val PATH = "export"
        const val METHOD_PULL_COMMANDS = "pullCommands"
    }
}

@Serializable
data class ExportBundle(
    val memories: List<MemoryEntity> = emptyList(),
    val groups: List<GroupEntity> = emptyList(),
    /** P2-2：本次导出的服务端时间（Rust 侧据此写同步水位）。 */
    val serverTime: Long = 0L,
    /** 与 `memories.size`/`groups.size` 一致，供 Rust 侧核对是否截断。 */
    val counts: ExportCounts = ExportCounts(),
)

@Serializable
data class ExportCounts(
    val memories: Int = 0,
    val groups: Int = 0,
)

/**
 * P2-2 增量响应：只带窗口内变化的行 + 全量分组 + 全量行状态。
 *
 * - `memories`：`updatedAt >= since` 的未删除行（可能为空）
 * - `state`：所有未删除行的 `[id, updatedAt, deletedAt]`，用于对齐恢复/删除
 * - `counts.memories` 必须等于 `state.size`，否则 Rust 会要求回退全量
 */
@Serializable
data class ExportDelta(
    val protocolVersion: Int = 1,
    val mode: String = "delta",
    val serverTime: Long = 0L,
    val since: Long = 0L,
    val memories: List<MemoryEntity> = emptyList(),
    val groups: List<GroupEntity> = emptyList(),
    val state: List<List<Long?>> = emptyList(),
    val counts: ExportCounts = ExportCounts(),
)
