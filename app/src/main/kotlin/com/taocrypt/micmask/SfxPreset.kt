package com.taocrypt.micmask

import org.json.JSONObject

/**
 * 语音场景预设：只存语音包页自己的东西（KX 脚本 + 送麦叠加KX / 外放叠加KX / 送麦时外放 / 音量 / 循环），
 * 和虚拟声卡页的「场景预设」（fxCard 旋钮、调音台、user_presets_2）完全分开。
 */
data class SfxPreset(
    val name: String,
    val kxName: String = "",
    val kxText: String = "",
    val sfxKx: Boolean = false,
    val sfxMonKx: Boolean = false,
    val sfxMonFx: Boolean = false,
    val sfxMonLocal: Boolean = false,
    val sfxGain: Float = 0.8f,
    val sfxLoop: Boolean = false,
    /** 音乐调音台参数（KxMixerParams 的 JSON），空 = 默认 */
    val musicMixer: String = "",
) {
    fun toJson(): JSONObject = JSONObject().put("v", 1).put("name", name)
        .put("kxName", kxName).put("kxText", kxText)
        .put("sfxKx", sfxKx).put("sfxMonKx", sfxMonKx)
        .put("sfxMonFx", sfxMonFx).put("sfxMonLocal", sfxMonLocal)
        .put("sfxGain", sfxGain.toDouble()).put("sfxLoop", sfxLoop)
        .put("musicMixer", musicMixer)

    companion object {
        fun fromJson(o: JSONObject): SfxPreset = SfxPreset(
            o.optString("name", "语音场景").take(24),
            o.optString("kxName", ""), o.optString("kxText", ""),
            o.optBoolean("sfxKx", false), o.optBoolean("sfxMonKx", false),
            o.optBoolean("sfxMonFx", false), o.optBoolean("sfxMonLocal", false),
            o.optDouble("sfxGain", 0.8).toFloat().coerceIn(0f, 8f),
            o.optBoolean("sfxLoop", false),
            o.optString("musicMixer", ""),
        )
    }
}
