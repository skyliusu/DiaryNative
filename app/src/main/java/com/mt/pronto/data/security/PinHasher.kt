package com.mt.pronto.data.security

import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * 隐私 PIN / 应用锁 PIN 的加盐哈希。
 *
 * 口径与 Rust 侧 `pronto-core/src/pin.rs` 完全一致，便于两个包（`com.diary.app` /
 * `com.diary.app.rs`）用同一套参数校验：
 * PBKDF2-HMAC-SHA256、120_000 轮、16 字节盐、32 字节输出；
 * 落盘只写 `salt(hex)` + `hash(hex)`，明文 PIN 永不写磁盘。
 */
object PinHasher {
    /** 盐长度（字节）。 */
    const val SALT_LEN = 16

    /** KDF 轮数（与加密备份一致，便于口径统一）。 */
    const val ITERATIONS = 120_000

    /** 输出长度（字节）。 */
    const val HASH_LEN = 32

    /** PIN 最短位数。 */
    const val MIN_LEN = 4

    /** PIN 最长位数（Rust 侧 4–12；Kotlin 输入框限制到 8）。 */
    const val MAX_LEN = 12

    private const val ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val HEX = "0123456789abcdef"

    private val random = SecureRandom()

    /** 校验 PIN 形态：4–12 位 ASCII 数字。 */
    fun isValidPin(pin: String): Boolean =
        pin.length in MIN_LEN..MAX_LEN && pin.all { it in '0'..'9' }

    /** 新随机盐（hex，32 个字符）。 */
    fun newSaltHex(): String {
        val bytes = ByteArray(SALT_LEN)
        random.nextBytes(bytes)
        return toHex(bytes)
    }

    /** `PIN + salt(hex)` → hash(hex)；盐非法返回 `null`。 */
    fun hashPin(pin: String, saltHex: String): String? {
        val salt = fromHex(saltHex) ?: return null
        if (salt.size != SALT_LEN) return null
        val chars = pin.toCharArray()
        val spec = PBEKeySpec(chars, salt, ITERATIONS, HASH_LEN * 8)
        return try {
            val key = SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec)
            toHex(key.encoded)
        } catch (_: Exception) {
            null
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    /** 常数时间校验 PIN（比较的是 hex 串，长度不同直接 false）。 */
    fun verifyPin(pin: String, saltHex: String, expectedHex: String): Boolean {
        val expected = expectedHex.trim().lowercase()
        if (expected.isEmpty()) return false
        val actual = hashPin(pin, saltHex) ?: return false
        return constantTimeEquals(actual, expected)
    }

    /** 常数时间字符串比较：逐字节异或累积，不因首个不等就提前返回。 */
    internal fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) diff = diff or (a[i].code xor b[i].code)
        return diff == 0
    }

    internal fun toHex(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            out.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return out.toString()
    }

    internal fun fromHex(hex: String): ByteArray? {
        val s = hex.trim().lowercase()
        if (s.length % 2 != 0) return null
        val out = ByteArray(s.length / 2)
        for (i in out.indices) {
            val hi = HEX.indexOf(s[i * 2])
            val lo = HEX.indexOf(s[i * 2 + 1])
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }
}
