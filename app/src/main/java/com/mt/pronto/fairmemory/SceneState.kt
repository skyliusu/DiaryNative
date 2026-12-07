package com.mt.pronto.fairmemory

import android.content.Context
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList

const val ROUTE_HOME = "home"
const val ROUTE_EDITOR = "editor"
const val ROUTE_CHAT = "chat"

/**
 * 现场数据快照：把用户「还没提交」的输入记下来，供 KILL 后接续。
 * 只存轻量文本，不存 Bitmap、不做 Room 写库——查杀广播只有 3 秒窗口。
 */
data class SceneSnapshot(
    val route: String = ROUTE_HOME,
    val editor: Map<String, String> = emptyMap(),
    val chatInput: String = "",
    val at: Long = 0L,
) {
    fun hasContent(): Boolean =
        editor.values.any { it.isNotBlank() } || chatInput.isNotBlank()
}

/** 编解码抽成纯函数，JVM 单测可直接覆盖。 */
object SceneStateCodec {
    fun encode(s: SceneSnapshot): String = JSONObject().apply {
        put("route", s.route)
        put("chatInput", s.chatInput)
        put("at", s.at)
        put("editor", JSONObject().apply {
            s.editor.forEach { (k, v) -> put(k, v) }
        })
    }.toString()

    fun decode(raw: String?): SceneSnapshot? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val o = JSONObject(raw)
            val e = o.optJSONObject("editor")
            val editor = LinkedHashMap<String, String>()
            val keys = e?.keys()
            if (e != null && keys != null) {
                while (keys.hasNext()) {
                    val k = keys.next()
                    editor[k] = e.optString(k, "")
                }
            }
            SceneSnapshot(
                route = o.optString("route", ROUTE_HOME),
                editor = editor,
                chatInput = o.optString("chatInput", ""),
                at = o.optLong("at", 0L),
            )
        }.getOrNull()
    }
}

object SceneStateStore {
    private const val PREF = "fair_memory_scene"
    private const val KEY = "snapshot"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /**
     * @param sync true = commit 同步落盘（KILL 场景，进程随时可能被杀）；
     *             false = apply 异步（TRIM 场景，不阻塞广播线程）。
     */
    fun save(context: Context, snapshot: SceneSnapshot, sync: Boolean): Boolean {
        val value = SceneStateCodec.encode(snapshot.copy(at = System.currentTimeMillis()))
        val editor = prefs(context).edit().putString(KEY, value)
        return if (sync) {
            runCatching { editor.commit() }.getOrDefault(false)
        } else {
            runCatching { editor.apply() }.isSuccess
        }
    }

    /** 启动后取回并清除快照：只恢复一次，避免每次冷启动都弹回旧草稿。 */
    fun consume(context: Context): SceneSnapshot? {
        val p = prefs(context)
        val snapshot = SceneStateCodec.decode(runCatching { p.getString(KEY, null) }.getOrNull())
        runCatching { p.edit().remove(KEY).apply() }
        return snapshot
    }

    fun clear(context: Context) {
        runCatching { prefs(context).edit().remove(KEY).apply() }
    }
}

/**
 * 现场数据注册表：UI 在组合生命周期内注册「读取当前状态」的 lambda，
 * 广播到来时由后台线程统一收集。lambda 捕获的是 rememberUpdatedState，
 * 因此拿到的一定是最新输入，且不会为了让备份可用而在每次输入时写磁盘。
 */
object SceneStateRegistry {
    private data class Provider(val key: String, val read: () -> Map<String, String>)

    private val providers = CopyOnWriteArrayList<Provider>()

    @Volatile
    private var routeProvider: (() -> String)? = null

    fun setRouteProvider(read: () -> String) {
        routeProvider = read
    }

    fun clearRouteProvider() {
        routeProvider = null
    }

    /** 返回注销函数，供 DisposableEffect.onDispose 调用。 */
    fun register(key: String, read: () -> Map<String, String>): () -> Unit {
        val provider = Provider(key, read)
        providers.add(provider)
        return { providers.remove(provider) }
    }

    fun collect(): SceneSnapshot {
        val collected = HashMap<String, Map<String, String>>()
        providers.forEach { provider ->
            val values = runCatching { provider.read() }.getOrDefault(emptyMap())
            collected[provider.key] = values
        }
        val route = runCatching { routeProvider?.invoke().orEmpty() }.getOrDefault("")
        return SceneSnapshot(
            route = route.ifBlank { ROUTE_HOME },
            editor = collected["editor"].orEmpty(),
            chatInput = collected["chat"]?.get("chatInput").orEmpty(),
            at = System.currentTimeMillis(),
        )
    }
}

/** 进程内待恢复现场，由 Application 在启动时从磁盘装载一次。 */
object SceneRestore {
    private val lock = Any()

    @Volatile
    private var pending: SceneSnapshot? = null

    fun offer(snapshot: SceneSnapshot?) {
        synchronized(lock) { pending = snapshot?.takeIf { it.hasContent() } }
    }

    fun shouldOpenEditor(): Boolean = synchronized(lock) {
        pending?.route == ROUTE_EDITOR && pending?.editor?.values?.any { it.isNotBlank() } == true
    }

    fun shouldOpenChat(): Boolean = synchronized(lock) {
        pending?.route == ROUTE_CHAT && pending?.chatInput?.isNotBlank() == true
    }

    fun takeEditor(): Map<String, String> = synchronized(lock) {
        val value = pending?.editor.orEmpty()
        pending = pending?.copy(editor = emptyMap())
        value
    }

    fun takeChatInput(): String = synchronized(lock) {
        val value = pending?.chatInput.orEmpty()
        pending = pending?.copy(chatInput = "")
        value
    }
}
