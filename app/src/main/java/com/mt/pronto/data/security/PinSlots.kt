package com.mt.pronto.data.security

/**
 * PIN 落盘槽位的读写端口。
 *
 * 抽象出来是为了让迁移 / 校验逻辑能在 JVM 单测里用内存实现跑，
 * 不依赖 `android.content.SharedPreferences`（单测里是 stub，方法会抛异常）。
 */
interface PinStore {
    fun getString(key: String, def: String): String
    fun putString(key: String, value: String)
    fun remove(key: String)
}

/**
 * PIN 槽位：应用锁 / 隐私空间独立密码 / 诱饵 PIN。
 *
 * 每个槽位只存 `«slot»_salt` + `«slot»_hash` 两个键。旧版本把明文写在
 * `«slot»`（`app_lock_pin` / `privacy_pin` / `decoy_pin`），首次访问该槽位时
 * 会就地哈希、写回新键并删掉明文键——对用户完全透明，不需要重设 PIN。
 */
object PinSlots {
    const val APP_LOCK = "app_lock_pin"
    const val PRIVACY = "privacy_pin"
    const val DECOY = "decoy_pin"

    fun isValidPin(pin: String): Boolean = PinHasher.isValidPin(pin)

    fun saltKey(slot: String): String = "${slot}_salt"

    fun hashKey(slot: String): String = "${slot}_hash"

    /** 该槽位是否已设置 PIN（顺带完成明文迁移）。 */
    fun has(store: PinStore, slot: String): Boolean {
        migrateIfNeeded(store, slot)
        return store.getString(hashKey(slot), "").isNotEmpty()
    }

    /** 该槽位的哈希值；未设置返回空串（响应式读取的初始值用）。 */
    fun hashOf(store: PinStore, slot: String): String {
        migrateIfNeeded(store, slot)
        return store.getString(hashKey(slot), "")
    }

    /** 写入新 PIN：重新生成随机盐，覆盖新旧两种键。 */
    fun set(store: PinStore, slot: String, pin: String) {
        val salt = PinHasher.newSaltHex()
        val hash = PinHasher.hashPin(pin, salt) ?: return
        store.putString(saltKey(slot), salt)
        store.putString(hashKey(slot), hash)
        store.remove(slot)
    }

    /** 常数时间校验；槽位为空时一律 false。 */
    fun verify(store: PinStore, slot: String, input: String): Boolean {
        migrateIfNeeded(store, slot)
        val hash = store.getString(hashKey(slot), "")
        if (hash.isEmpty()) return false
        val salt = store.getString(saltKey(slot), "")
        return PinHasher.verifyPin(input, salt, hash)
    }

    /**
     * 先看主槽位，主槽位没设置时回落到备用槽位。
     * 隐私空间密码的语义正是「独立密码优先，否则跟随应用锁 PIN」。
     */
    fun verifyWithFallback(
        store: PinStore,
        primary: String,
        fallback: String,
        input: String
    ): Boolean = if (has(store, primary)) verify(store, primary, input) else verify(store, fallback, input)

    /** 清除槽位（新键与历史明文键一起清）。 */
    fun clear(store: PinStore, slot: String) {
        store.remove(saltKey(slot))
        store.remove(hashKey(slot))
        store.remove(slot)
    }

    /**
     * 旧明文迁移：只在首次访问该槽位时做一次。
     *
     * 刻意做成「按槽位懒迁移」而不是启动时一次性迁移三个槽位——
     * 每次 PBKDF2 120_000 轮在主线程约几十到几百毫秒，
     * 一次只付一个槽位的代价，且只在升级后的首次读取时付。
     */
    private fun migrateIfNeeded(store: PinStore, slot: String) {
        val legacy = store.getString(slot, "")
        if (legacy.isEmpty()) return
        if (store.getString(hashKey(slot), "").isEmpty()) {
            val salt = PinHasher.newSaltHex()
            PinHasher.hashPin(legacy, salt)?.let { hash ->
                store.putString(saltKey(slot), salt)
                store.putString(hashKey(slot), hash)
            }
        }
        store.remove(slot)
    }
}
