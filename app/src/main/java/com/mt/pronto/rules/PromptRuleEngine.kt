package com.mt.pronto.rules

import android.content.Context
import com.mt.pronto.AiAgent
import com.mt.pronto.helper.AppLogger
import org.json.JSONObject

/**
 * 提示词规则引擎（参照澎湃记 `rules/` 的思路：规则数据外置、可编辑、带回落）。
 *
 * 系统提示词与人格定义在 `assets/prompt_default.json`，
 * 修改该文件即可调整助手语气，无需改代码；
 * 文件缺失或损坏时自动回落到 [AiAgent.builtInPersonas]。
 */
object PromptRuleEngine {

    private const val ASSET = "prompt_default.json"

    @Volatile
    private var cache: List<AiAgent.Persona>? = null

    /** 读取人格列表（带缓存）；异常或缺失时回落内置。 */
    fun personas(context: Context): List<AiAgent.Persona> {
        cache?.let { return it }
        val loaded = load(context)
        if (loaded.isNotEmpty()) cache = loaded
        return loaded.ifEmpty { AiAgent.builtInPersonas }
    }

    fun promptFor(context: Context, id: String): String {
        val list = personas(context)
        return list.firstOrNull { it.id == id }?.prompt
            ?: list.firstOrNull { it.id == "default" }?.prompt
            ?: AiAgent.builtInPersonas.first().prompt
    }

    /** 重新读取（配置更新后调用）。 */
    fun reload(context: Context) {
        cache = null
        personas(context)
    }

    private fun load(context: Context): List<AiAgent.Persona> = runCatching {
        val text = context.applicationContext.assets.open(ASSET)
            .bufferedReader().use { it.readText() }
        parse(text)
    }.getOrElse { e ->
        AppLogger.w("PromptRuleEngine", "读取提示词配置失败，回落内置", e)
        emptyList()
    }

    /** 纯函数解析：便于单元测试，不依赖 Android assets。 */
    fun parse(text: String): List<AiAgent.Persona> = runCatching {
        val root = JSONObject(text)
        val arr = root.optJSONArray("personas") ?: return emptyList()
        val out = mutableListOf<AiAgent.Persona>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            val prompt = o.optString("prompt")
            if (id.isBlank() || prompt.isBlank()) continue
            out.add(
                AiAgent.Persona(
                    id = id,
                    label = o.optString("label").ifBlank { id },
                    prompt = prompt
                )
            )
        }
        out
    }.getOrDefault(emptyList())
}
