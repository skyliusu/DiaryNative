package com.mt.pronto.data.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** PIN 哈希与槽位迁移的 JVM 单测（不需要设备 / Robolectric）。 */
class PinHasherTest {

    private class FakeStore : PinStore {
        val map = LinkedHashMap<String, String>()
        override fun getString(key: String, def: String): String = map[key] ?: def
        override fun putString(key: String, value: String) {
            map[key] = value
        }
        override fun remove(key: String) {
            map.remove(key)
        }
    }

    // ── 哈希本身 ──

    @Test
    fun `hash is 64 lowercase hex chars`() {
        val salt = PinHasher.newSaltHex()
        val hash = PinHasher.hashPin("1234", salt)
        assertEquals(32, salt.length)
        assertEquals(64, hash!!.length)
        assertEquals(hash.lowercase(), hash)
        assertTrue(hash.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun `verify accepts correct pin and rejects wrong`() {
        val salt = PinHasher.newSaltHex()
        val hash = PinHasher.hashPin("2468", salt)!!
        assertTrue(PinHasher.verifyPin("2468", salt, hash))
        assertFalse(PinHasher.verifyPin("2469", salt, hash))
        assertFalse(PinHasher.verifyPin("", salt, hash))
        // 期望值为空时一律拒绝，避免「未设置」被当成空密码通过
        assertFalse(PinHasher.verifyPin("2468", salt, ""))
    }

    @Test
    fun `same pin with different salt gives different hash`() {
        val a = PinHasher.newSaltHex()
        val b = PinHasher.newSaltHex()
        assertNotEquals(a, b)
        assertNotEquals(PinHasher.hashPin("1234", a), PinHasher.hashPin("1234", b))
    }

    @Test
    fun `invalid salt returns null`() {
        assertNull(PinHasher.hashPin("1234", ""))
        assertNull(PinHasher.hashPin("1234", "zz"))
        assertNull(PinHasher.hashPin("1234", "0011")) // 长度不足 16 字节
    }

    @Test
    fun `isValidPin requires 4 to 12 ascii digits`() {
        assertFalse(PinHasher.isValidPin("123"))
        assertTrue(PinHasher.isValidPin("1234"))
        assertTrue(PinHasher.isValidPin("123456789012"))
        assertFalse(PinHasher.isValidPin("1234567890123"))
        assertFalse(PinHasher.isValidPin("12a4"))
        assertFalse(PinHasher.isValidPin(""))
    }

    // ── 槽位读写 ──

    @Test
    fun `set then verify roundtrip via slots`() {
        val store = FakeStore()
        assertFalse(PinSlots.has(store, PinSlots.APP_LOCK))
        PinSlots.set(store, PinSlots.APP_LOCK, "1234")
        assertTrue(PinSlots.has(store, PinSlots.APP_LOCK))
        assertTrue(PinSlots.verify(store, PinSlots.APP_LOCK, "1234"))
        assertFalse(PinSlots.verify(store, PinSlots.APP_LOCK, "4321"))
        // 磁盘上只有盐与哈希，没有明文
        assertFalse(store.map.containsKey(PinSlots.APP_LOCK))
        assertTrue(store.map.containsKey(PinSlots.hashKey(PinSlots.APP_LOCK)))
        assertTrue(store.map.containsKey(PinSlots.saltKey(PinSlots.APP_LOCK)))
    }

    @Test
    fun `legacy plaintext migrates and is removed`() {
        val store = FakeStore()
        store.map[PinSlots.PRIVACY] = "8642"
        // 首次访问触发迁移：明文被哈希化并删除
        assertTrue(PinSlots.verify(store, PinSlots.PRIVACY, "8642"))
        assertFalse(store.map.containsKey(PinSlots.PRIVACY))
        assertTrue(store.map.containsKey(PinSlots.hashKey(PinSlots.PRIVACY)))
        assertTrue(PinSlots.verify(store, PinSlots.PRIVACY, "8642"))
        assertFalse(PinSlots.verify(store, PinSlots.PRIVACY, "2468"))
    }

    @Test
    fun `migration is idempotent and keeps the salt`() {
        val store = FakeStore()
        store.map[PinSlots.DECOY] = "1111"
        assertTrue(PinSlots.has(store, PinSlots.DECOY))
        val salt = store.map[PinSlots.saltKey(PinSlots.DECOY)]
        val hash = store.map[PinSlots.hashKey(PinSlots.DECOY)]
        repeat(3) { assertTrue(PinSlots.has(store, PinSlots.DECOY)) }
        assertEquals(salt, store.map[PinSlots.saltKey(PinSlots.DECOY)])
        assertEquals(hash, store.map[PinSlots.hashKey(PinSlots.DECOY)])
    }

    @Test
    fun `verifyWithFallback uses primary then falls back`() {
        val store = FakeStore()
        PinSlots.set(store, PinSlots.APP_LOCK, "1234")
        // 没有独立隐私密码 → 跟随应用锁 PIN
        assertTrue(
            PinSlots.verifyWithFallback(store, PinSlots.PRIVACY, PinSlots.APP_LOCK, "1234")
        )
        assertFalse(
            PinSlots.verifyWithFallback(store, PinSlots.PRIVACY, PinSlots.APP_LOCK, "9999")
        )
        // 设了独立密码 → 只用独立密码，应用锁 PIN 不再能进隐私空间
        PinSlots.set(store, PinSlots.PRIVACY, "5678")
        assertTrue(
            PinSlots.verifyWithFallback(store, PinSlots.PRIVACY, PinSlots.APP_LOCK, "5678")
        )
        assertFalse(
            PinSlots.verifyWithFallback(store, PinSlots.PRIVACY, PinSlots.APP_LOCK, "1234")
        )
    }

    @Test
    fun `clear removes salt hash and legacy keys`() {
        val store = FakeStore()
        PinSlots.set(store, PinSlots.APP_LOCK, "1234")
        store.map[PinSlots.APP_LOCK] = "1234" // 模拟历史明文残留
        PinSlots.clear(store, PinSlots.APP_LOCK)
        assertFalse(PinSlots.has(store, PinSlots.APP_LOCK))
        assertFalse(store.map.containsKey(PinSlots.saltKey(PinSlots.APP_LOCK)))
        assertFalse(store.map.containsKey(PinSlots.hashKey(PinSlots.APP_LOCK)))
        assertFalse(store.map.containsKey(PinSlots.APP_LOCK))
    }
}
