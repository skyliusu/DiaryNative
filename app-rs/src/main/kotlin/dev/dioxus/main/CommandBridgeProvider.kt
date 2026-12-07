package dev.dioxus.main

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.BaseColumns
import android.util.Log
import java.security.MessageDigest

/**
 * P2-7 跨进程写命令桥（app-rs 侧）：把 Rust 的待执行写命令暴露给正式版
 * （`com.diary.app`，Room 的唯一写入者），等它执行完再 ack 删除。
 *
 * 数据方向：
 * ```
 * app-rs（Rust UI 写操作） → files/command_queue.json
 *   → 本 Provider（签名级只读 + ack）
 *   → 正式版 RustCommandClient → Room 事务 → call("ack")
 * ```
 *
 * 安全：与 `MemoriesExportProvider` 同一套签名校验（同签名才放行），
 * 另配 `signature` 级自定义权限做第二道闸。
 *
 * 协议见 `docs/rust/P2-write-ownership.md` §5.1。
 */
class CommandBridgeProvider : ContentProvider() {

    override fun onCreate(): Boolean {
        // Provider 先于 Activity 创建，这里自己保证 Rust 侧已注入私有目录。
        val ctx = context ?: return false
        NativePaths.ensure(ctx.applicationContext)
        return true
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        enforceSameSignature()
        val limit = uri.getQueryParameter("limit")?.toIntOrNull()?.coerceIn(1, 128) ?: 64
        val json = try {
            pendingCommandsJson(limit) ?: EMPTY_ENVELOPE
        } catch (e: Throwable) {
            Log.w(TAG, "pendingCommandsJson failed: $e")
            EMPTY_ENVELOPE
        }
        return MatrixCursor(arrayOf(BaseColumns._ID, COLUMN_PAYLOAD)).apply {
            addRow(arrayOf<Any>(1L, json))
        }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        enforceSameSignature()
        if (method != METHOD_ACK) return Bundle.EMPTY
        val ids = extras?.getString(KEY_REQUEST_IDS) ?: "[]"
        val remaining = try {
            ackCommands(ids)
        } catch (e: Throwable) {
            Log.w(TAG, "ackCommands failed: $e")
            -1
        }
        Log.i(TAG, "ack ids=${ids.length}b remaining=$remaining")
        return Bundle().apply { putInt(KEY_REMAINING, remaining) }
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.item/vnd.pronto.commands.json"

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException("read-only")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("read-only")

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException("read-only")

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        enforceSameSignature()
        if (mode != "r") throw SecurityException("read-only file bridge")
        val root = context?.filesDir?.canonicalFile
            ?: throw java.io.FileNotFoundException("no filesDir")
        val rawPath = uri.getQueryParameter("path")?.takeIf { it.isNotBlank() }
            ?: throw java.io.FileNotFoundException("missing path")
        val target = java.io.File(rawPath).canonicalFile
        val rootPrefix = root.path + java.io.File.separator
        if (!target.isFile || !target.path.startsWith(rootPrefix)) {
            throw SecurityException("path outside app-rs filesDir")
        }
        return ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    // ── 签名校验（与 MemoriesExportProvider 同款）──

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

    @Suppress("DEPRECATION")
    private fun signatureSet(pkg: String, pm: android.content.pm.PackageManager): Set<String>? {
        return try {
            val info = if (Build.VERSION.SDK_INT >= 28) {
                pm.getPackageInfo(pkg, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                pm.getPackageInfo(pkg, android.content.pm.PackageManager.GET_SIGNATURES)
            }
            val sigs = if (Build.VERSION.SDK_INT >= 28) {
                info.signingInfo?.apkContentsSigners
            } else {
                info.signatures
            } ?: return null
            sigs.map { digest(it.toByteArray()) }.toSet()
        } catch (_: Exception) {
            null
        }
    }

    private fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private external fun pendingCommandsJson(max: Int): String?
    private external fun ackCommands(idsJson: String): Int

    companion object {
        private const val TAG = "CommandBridge"
        /** P5 接管后条目随 `${applicationId}` 走：com.diary.app.commands / com.diary.app.rs.commands。 */
        val AUTHORITY: String = BuildConfig.APPLICATION_ID + ".commands"
        const val COLUMN_PAYLOAD = "payload"
        const val PATH_PENDING = "pending"
        const val METHOD_ACK = "ack"
        const val KEY_REQUEST_IDS = "requestIds"
        const val KEY_REMAINING = "remaining"
        const val EMPTY_ENVELOPE = """{"protocolVersion":1,"pending":0,"commands":[]}"""
    }
}
