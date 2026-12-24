package com.taocrypt.micmask.inject

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow

/**
 * 「调音台」参数：从 凯撒 Kx插件/kx_drv/3552调音台2.kxl（ProFx MX6 调音台 + ProFx NoiseGate）的参数表移植。
 *
 * 参数名与 ProFx 一致：
 *   Volume Ch 1..6 / Send 1 Ch 1..6 / Send 2 Ch 1..6 / Enable
 *   Main Volume / Recording Level / Pre Fader Rec / Swap Main/Record
 *   NoiseGate: ON Threshold(dB) / OFF Delta(dB) / Hold Time(sec) / Attack(sec) / Release(sec)
 *
 * 音量/增益单位 dB（-100 = -∞ 关断），时间单位秒。
 * 手机里只有一路麦克风信号：只接 Ch1（Ch2~6 没有信号源）。
 */
data class KxMixerParams(
    val chVol: List<Float> = List(6) { 0f },       // Volume Ch 1..6
    val send1: List<Float> = List(6) { -100f },    // Send 1 Ch 1..6（-100 = 关）
    val send2: List<Float> = List(6) { -100f },    // Send 2 Ch 1..6
    val chOn: List<Boolean> = List(6) { true },    // Enable
    val mainVol: Float = 0f,                       // Main Volume
    val recLevel: Float = 0f,                      // Recording Level
    val preFaderRec: Boolean = false,              // Pre Fader Rec
    val swapMainRec: Boolean = false,              // Swap Main/Record
    val gateOn: Boolean = false,                   // NoiseGate 开关
    val gateThr: Float = -45f,                     // ON Threshold (dB)
    val gateDelta: Float = 6f,                     // OFF Delta (dB)
    val gateHold: Float = 0.1f,                    // Hold Time (s)
    val gateAttack: Float = 0.01f,                 // Attack (s)
    val gateRelease: Float = 0.15f,                // Release (s)
) {
    fun toJson(): String {
        fun fa(l: List<Float>) = JSONArray().also { a -> l.forEach { a.put(it.toDouble()) } }
        fun ba(l: List<Boolean>) = JSONArray().also { a -> l.forEach { a.put(it) } }
        return JSONObject()
            .put("chVol", fa(chVol)).put("send1", fa(send1)).put("send2", fa(send2)).put("chOn", ba(chOn))
            .put("mainVol", mainVol.toDouble()).put("recLevel", recLevel.toDouble())
            .put("preFaderRec", preFaderRec).put("swapMainRec", swapMainRec)
            .put("gateOn", gateOn).put("gateThr", gateThr.toDouble()).put("gateDelta", gateDelta.toDouble())
            .put("gateHold", gateHold.toDouble()).put("gateAttack", gateAttack.toDouble()).put("gateRelease", gateRelease.toDouble())
            .toString()
    }

    companion object {
        fun fromJson(s: String?): KxMixerParams {
            if (s.isNullOrBlank()) return KxMixerParams()
            return runCatching {
                val o = JSONObject(s)
                val d = KxMixerParams()
                fun fl(key: String, def: List<Float>): List<Float> {
                    val a = o.optJSONArray(key) ?: return def
                    return List(6) { i -> if (i < a.length()) a.optDouble(i, def[i].toDouble()).toFloat() else def[i] }
                }
                fun bl(key: String, def: List<Boolean>): List<Boolean> {
                    val a = o.optJSONArray(key) ?: return def
                    return List(6) { i -> if (i < a.length()) a.optBoolean(i, def[i]) else def[i] }
                }
                KxMixerParams(
                    chVol = fl("chVol", d.chVol), send1 = fl("send1", d.send1), send2 = fl("send2", d.send2), chOn = bl("chOn", d.chOn),
                    mainVol = o.optDouble("mainVol", d.mainVol.toDouble()).toFloat(),
                    recLevel = o.optDouble("recLevel", d.recLevel.toDouble()).toFloat(),
                    preFaderRec = o.optBoolean("preFaderRec", d.preFaderRec),
                    swapMainRec = o.optBoolean("swapMainRec", d.swapMainRec),
                    gateOn = o.optBoolean("gateOn", d.gateOn),
                    gateThr = o.optDouble("gateThr", d.gateThr.toDouble()).toFloat(),
                    gateDelta = o.optDouble("gateDelta", d.gateDelta.toDouble()).toFloat(),
                    gateHold = o.optDouble("gateHold", d.gateHold.toDouble()).toFloat(),
                    gateAttack = o.optDouble("gateAttack", d.gateAttack.toDouble()).toFloat(),
                    gateRelease = o.optDouble("gateRelease", d.gateRelease.toDouble()).toFloat(),
                )
            }.getOrDefault(KxMixerParams())
        }
    }
}

/**
 * ProFx MX6 调音台 + NoiseGate 的 DSP 实现（3552调音台2.kxl 移植）。
 * 48k 单声道 float（-1..1）原地处理。
 *
 * 信号流（只有 Ch1 有信号）：
 *   NoiseGate → Ch1 Volume → Main Volume → 输出
 *                  ├→ Send1 / Send2（并入输出；没有独立返回总线）
 *                  └→ Record（Pre Fader Rec 时取自推子前）× Recording Level（Swap Main/Record 时当输出）
 *
 * 默认参数 = 直通（0 dB、Send 关、噪声门关）。
 */
class KxMixer(private val sr: Int = 48000) {
    @Volatile private var p = KxMixerParams()
    private var gateOpen = false
    private var holdLeft = 0
    private var gateGain = 0f

    fun set(params: KxMixerParams) { p = params }
    fun get(): KxMixerParams = p

    private fun lin(db: Float): Float = if (db <= -90f) 0f else 10f.pow(db / 20f).toFloat()

    fun process(x: FloatArray, n: Int) {
        val q = p
        val dv = lin(q.chVol[0])
        val s1 = lin(q.send1[0])
        val s2 = lin(q.send2[0])
        val mv = lin(q.mainVol)
        val rv = lin(q.recLevel)
        val on = q.chOn[0]
        val thrOn = lin(q.gateThr)
        val thrOff = lin(q.gateThr - q.gateDelta)
        val holdN = (q.gateHold * sr).toInt().coerceAtLeast(0)
        val att = if (q.gateAttack <= 0f) 1f else 1f - exp(-1f / (q.gateAttack * sr))
        val rel = if (q.gateRelease <= 0f) 1f else 1f - exp(-1f / (q.gateRelease * sr))
        for (i in 0 until n) {
            var s = x[i]
            if (q.gateOn) {
                val a = abs(s)
                if (a >= thrOn) { gateOpen = true; holdLeft = holdN }
                else if (holdLeft > 0) holdLeft--
                else if (a < thrOff) gateOpen = false
                val target = if (gateOpen) 1f else 0f
                val c = if (target > gateGain) att else rel
                gateGain += (target - gateGain) * c
                s *= gateGain
            } else {
                gateOpen = false; holdLeft = 0; gateGain = 0f
            }
            if (!on) { x[i] = 0f; continue }
            val ch = s * dv
            val main = ch * mv
            val rec = (if (q.preFaderRec) s else ch) * rv
            x[i] = if (q.swapMainRec) rec else main + ch * s1 + ch * s2
        }
    }
}
