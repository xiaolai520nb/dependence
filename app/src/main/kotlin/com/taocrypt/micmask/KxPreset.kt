package com.taocrypt.micmask

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 调音台预设：名字 + 当前加载的 .kx（名字 + 原文）+ 调音台参数（音量等全部功能）。
 * 存在 Prefs.main 的 "kx_presets"（JSON 数组）；"kx_preset_cur" 记当前选中的预设名。
 */
data class KxPreset(
    val name: String,
    val kxName: String = "",
    val kxText: String = "",
    val mixerJson: String = "",
) {
    fun toJson(): JSONObject = JSONObject().put("name", name).put("kxName", kxName)
        .put("kxText", kxText).put("mixer", mixerJson)

    companion object {
        fun fromJson(o: JSONObject): KxPreset = KxPreset(
            o.optString("name"), o.optString("kxName"), o.optString("kxText"), o.optString("mixer"),
        )
    }
}

object KxPresetStore {
    private const val KEY = "kx_presets"
    private const val KEY_CUR = "kx_preset_cur"

    fun list(ctx: Context): List<KxPreset> {
        val s = Prefs.main(ctx).getString(KEY, null) ?: return emptyList()
        return runCatching {
            val a = JSONArray(s)
            (0 until a.length()).map { KxPreset.fromJson(a.getJSONObject(it)) }.filter { it.name.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    private fun save(ctx: Context, l: List<KxPreset>) {
        val a = JSONArray(); l.forEach { a.put(it.toJson()) }
        Prefs.main(ctx).edit().putString(KEY, a.toString()).apply()
    }

    /** 同名覆盖 */
    fun put(ctx: Context, p: KxPreset): List<KxPreset> {
        val next = list(ctx).filterNot { it.name == p.name } + p
        save(ctx, next); return next
    }

    fun remove(ctx: Context, name: String): List<KxPreset> {
        val next = list(ctx).filterNot { it.name == name }
        save(ctx, next); return next
    }

    fun current(ctx: Context): String = Prefs.main(ctx).getString(KEY_CUR, "") ?: ""
    fun setCurrent(ctx: Context, name: String) { Prefs.main(ctx).edit().putString(KEY_CUR, name).apply() }
}
