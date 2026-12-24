package com.taocrypt.micmask.inject

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * kX 插件效果链（按 kx-audio-driver 源码重写）。
 *
 *   EQ Highpass (b9c879c8):  Frequency / Width(Q) → RBJ 高通 biquad
 *   APS Comp    (441a09a2):  Attack/Release/PostGain/Threshold/Ratio/Pre-Delay
 *   APS Expander(141a09a2):  暂直通（微码没对好）
 *   GainX       (E063BF42):  增益 dB
 *   Pitch       (441a09a7):  变调（双抽头延迟线）
 *   Timbre      (80100004):  Bass/Treble 音色控制（kxfx_ufx timbre.cpp 的系数 + timbre_dsp 微码流程）
 *   EQ P1       (8010000D):  1 段参数均衡（kxfx_ufx eqp1.cpp / uo/umath.cpp 的 biquad 数学）
 *   EQ P5       (8010000F):  5 段参数均衡
 *   NoiseGate2Ts(7065d870):  噪声门（kxfx_pack NoiseGate2Ts.cpp 参数换算 + 微码流程）
 *   其余（k1lt / Src / ADC / MX6 / ASIO / HarmonicsGen / Dynamica）仍直通。
 *
 * 48k 单声道 float（-1..1）原地处理，与 FxChain 同数据域。
 */
class KxDsp(private val sr: Int = 48000, private val script: KxScript.Script,
             val daByGuid: Map<String, String> = emptyMap()) {

    private abstract class Node { abstract fun process(x: FloatArray, n: Int) }

    private class Pass : Node() { override fun process(x: FloatArray, n: Int) {} }

    /** 多个节点串成一段 */
    private class Seq(val nodes: List<Node>) : Node() {
        override fun process(x: FloatArray, n: Int) { for (nd in nodes) nd.process(x, n) }
    }

    /** biquad（转置 DF2），y[n] = b0 x[n] + b1 x[n-1] + b2 x[n-2] - a1 y[n-1] - a2 y[n-2] */
    private class Biquad(val b0: Float, val b1: Float, val b2: Float, val a1: Float, val a2: Float) : Node() {
        private var z1 = 0f
        private var z2 = 0f
        override fun process(x: FloatArray, n: Int) {
            for (i in 0 until n) {
                val v = x[i]
                val y = b0 * v + z1
                z1 = b1 * v - a1 * y + z2
                z2 = b2 * v - a2 * y
                x[i] = y
            }
        }
    }

    /** GainX：增益（100=原量等），单声道直接乘 */
    private class Gain(val g: Float) : Node() {
        override fun process(x: FloatArray, n: Int) {
            if (g == 1f) return
            for (i in 0 until n) x[i] *= g
        }
    }

    /** APS Comp：Attack ms, Release ms, Post Gain dB, Threshold dB, Ratio, Pre-Delay ms */
    private inner class Dynamics(
        atkMs: Float, relMs: Float, postGainDb: Float, thresholdDb: Float, ratio: Float, preDelayMs: Float,
        private val expander: Boolean,
    ) : Node() {
        private val atk = coef(atkMs)
        private val rel = coef(relMs)
        private val post = 10f.pow(postGainDb / 20f)
        private val ratio = if (ratio < 1f) 1f else ratio
        // 源码 _THRESHOLD 寄存器是 log 域（1 + dB*0.0051905）；换回线性幅度 = 10^(dB/20)
        private val thrLin = 10f.pow(thresholdDb / 20f)
        private var env = 0f
        private val dl = FloatArray(maxOf(1, (preDelayMs * sr / 1000f).toInt()))
        private val useDl = preDelayMs > 0.5f
        private var dlp = 0

        private fun coef(ms: Float): Float = if (ms <= 0f) 1f else 1f - exp(-1f / (ms * 0.001f * sr))

        override fun process(x: FloatArray, n: Int) = processSc(x, null, n)

        /** [sc] 非空 = 侧链输入（APS Compressor+ 侧链开：电平检测用侧链，音频仍走 x） */
        fun processSc(x: FloatArray, sc: FloatArray?, n: Int) {
            for (i in 0 until n) {
                var s = x[i]
                if (useDl) { val v = dl[dlp]; dl[dlp] = s; dlp++; if (dlp >= dl.size) dlp = 0; s = v }
                val a = if (sc != null) abs(sc[i]) else abs(s)
                env += (a - env) * (if (a > env) atk else rel)
                val g: Float = if (!expander) {
                    // 对数域压缩：out = th * (env/th)^(1/ratio) → gain = (env/th)^(1/ratio − 1)
                    if (env > thrLin) (thrLin / env) * (env / thrLin).pow(1f / ratio) else 1f
                } else {
                    // 下行扩展器：env < th 时 out = th·(env/th)^ratio → gain = (env/th)^(ratio−1)
                    if (env < thrLin && env > 1e-7f) (env / thrLin).pow(ratio - 1f) else 1f
                }
                x[i] = s * g * post
            }
        }
    }

    /**
     * Pitch（441a09a7）：变调（Level 0..100%，Pitch −1250..1250 音分）。
     * 延迟线变调：读指针延迟 d=(1−p)·L 以 (ratio−1) 样本/样本 递减（这样读指针跑得比写快 → 升调）；
     * 两个抽头相位差 0.5 用 sin² 权重交叉淡化（一个抽头在回绕点权重为 0，避免咔哒）。
     * 之前版本相位方向反了（ratio 2.06 时读指针倒着 0.06 倍速走 → 全是噪音）。
     */
    private class Pitch(val level: Float, cents: Float, private val sr: Int) : Node() {
        private val ratio: Float = 2.0.pow(cents / 1200.0).toFloat()
        private val size: Int = 2048
        private val buf = FloatArray(size)
        private var w = 0
        private var phase = 0f
        override fun process(x: FloatArray, n: Int) {
            if (ratio == 1f) return
            for (i in 0 until n) {
                val v = x[i]
                buf[w] = v
                val d1 = (1f - phase) * size
                val p2 = if (phase >= 0.5f) phase - 0.5f else phase + 0.5f
                val d2 = (1f - p2) * size
                val w1 = 0.5f * (1f - cos(6.2831853f * phase))
                val wet = w1 * tap(d1) + (1f - w1) * tap(d2)
                x[i] = v + level * (wet - v)
                w++; if (w >= size) w = 0
                phase += (ratio - 1f) / size
                if (phase >= 1f) phase -= 1f
                if (phase < 0f) phase += 1f
            }
        }
        private fun tap(d: Float): Float {
            var rp = w - d
            if (rp < 0f) rp += size
            var i0 = rp.toInt()
            if (i0 >= size) i0 -= size
            val fr = rp - i0
            val i1 = if (i0 + 1 < size) i0 + 1 else 0
            return buf[i0] * (1f - fr) + buf[i1] * fr
        }
    }

    /**
     * Timbre（80100004）Bass / Treble 音色控制。
     * 系数来自 kxfx_ufx/src/plug-ins/timbre.cpp 的 set_param（BF=150, TF=6800, FN=24000），
     * 信号流来自同目录 timbre_dsp.h 的微码：
     *   y = lsl + x;  lsl = lb1*x − la1*y;  xt = hsl + y*hb0;  hsl = y*hb1 − xt*ha1;  out = 4*xt
     */
    private class Timbre(bass: Float, treble: Float) : Node() {
        private val lb1: Float; private val la1: Float
        private val hb0: Float; private val hb1: Float; private val ha1: Float
        private var lsl = 0f
        private var hsl = 0f
        init {
            val FN = 24000.0
            val pi = Math.PI
            val BF = 150.0
            val TF = 6800.0
            var f1 = BF
            var f2 = BF * 10.0.pow(abs(bass) / 200.0)
            if (bass < 0f) { val t = f1; f1 = f2; f2 = t }
            lb1 = (-exp(-pi * f2 / FN)).toFloat()
            la1 = (-exp(-pi * f1 / FN)).toFloat()
            f1 = TF
            f2 = TF / 10.0.pow(abs(treble) / 200.0)
            if (treble < 0f) { val t = f1; f1 = f2; f2 = t }
            var b0 = -1.0
            var b1 = exp(-pi * f2 / FN)
            val a1 = -exp(-pi * f1 / FN)
            val n = (1.0 + a1) / ((-1.0 + b1) * 4.0)
            b0 *= n; b1 *= n
            hb0 = b0.toFloat(); hb1 = b1.toFloat(); ha1 = a1.toFloat()
        }
        override fun process(x: FloatArray, n: Int) {
            for (i in 0 until n) {
                val v = x[i]
                val y = lsl + v
                lsl = lb1 * v - la1 * y
                val xt = hsl + y * hb0
                hsl = y * hb1 - xt * ha1
                x[i] = 4f * xt
            }
        }
    }

    /**
     * NoiseGate2Ts（7065d870）噪声门。
     * 参数换算来自 kxfx_pack/NoiseGate2Ts.cpp（HOLD, THUP, THDN, ER, EA 0..1000 → 线性增益），
     * 信号流来自 da_NoiseGate2Ts.cpp 的微码：
     *   ampl += hold*(|x| − ampl);  thrs = thup + on*(thdn − thup);  on = (ampl ≥ thrs);
     *   tmp = er + on*(ea − er);  env += tmp*(on − env);  out = x*env
     */
    private class NoiseGate2Ts(holdV: Int, thupV: Int, thdnV: Int, erV: Int, eaV: Int) : Node() {
        private val holdG = dbToG(-holdV / 1000.0 * 80.0).toFloat()
        private val thupG = dbToG(-thupV / 1000.0 * 80.0).toFloat()
        private val thdnG = dbToG(-(thupV + thdnV - thupV * thdnV / 1000.0) / 1000.0 * 80.0).toFloat()
        private val erG = dbToG(-erV / 1000.0 * 80.0).toFloat()
        private val eaG = dbToG(-eaV / 1000.0 * 80.0).toFloat()
        private var ampl = 0f
        private var env = 0f
        private var on = 0f
        override fun process(x: FloatArray, n: Int) {
            for (i in 0 until n) {
                val v = x[i]
                val a = abs(v)
                ampl += holdG * (a - ampl)
                val thrs = thupG + on * (thdnG - thupG)
                val d = ampl - thrs
                on = if (d >= 0f) 1f else 0f
                val tmp = erG + on * (eaG - erG)
                env += tmp * (on - env)
                x[i] = v * env
            }
        }
    }

    /**
     * EQ P1 / EQ P5 的 biquad 数学：kxfx_ufx uo/umath.cpp 的 compute_biquad()、
     * uo/umath.h 的 dBtoG/FN、plug-ins/eqpx.h 的 f_param_to_hz()/bw_param_to_q()。
     */
    private object Eqx {
        const val BELL = 0
        const val BELL2 = 1
        const val BAND_PASS = 2
        const val NOTCH = 3
        const val LO_S_SHELF = 4
        const val HI_S_SHELF = 5
        const val LO_R_SHELF = 6
        const val HI_R_SHELF = 7
        const val LO_PASS = 8
        const val HI_PASS = 9

        /** 插件 param "Filter Type" 0..8 → compute_biquad 的 type */
        val FILTER_TYPES = intArrayOf(BELL2, LO_S_SHELF, HI_S_SHELF, LO_R_SHELF, HI_R_SHELF, LO_PASS, HI_PASS, BAND_PASS, NOTCH)

        private const val LOG2D = 0.693147180559945

        fun fParamToHz(v: Int): Float = (24.0 * 10.0.pow(v / 16384.0)).toFloat()

        fun bwParamToQ(type: Int, v: Int): Float {
            val m1 = doubleArrayOf(-0.044547, 0.976765, 2.853846)
            val m2 = doubleArrayOf(0.677505, 1.545786, 2.650741)
            val K = 5.0 / 127.0
            return when (type) {
                BELL, BELL2, BAND_PASS, NOTCH -> when {
                    v > 126 -> 4f
                    v == 1 -> 1f / 11f
                    v == 0 -> 1f / 12f
                    else -> (m1[0] + 2.0.pow(v * K * m1[1] - m1[2])).toFloat()
                }
                LO_S_SHELF, HI_S_SHELF -> if (v < 31) 2f else 2.0.pow(1.5 - v * K * 0.5).toFloat()
                LO_R_SHELF, HI_R_SHELF -> when {
                    v > 126 -> 0.7072f
                    v < 31 -> sqrt(8.0).toFloat()
                    else -> (m2[0] + 2.0.pow(m2[2] - v * K * m2[1])).toFloat()
                }
                LO_PASS, HI_PASS -> 2.0.pow(3.0 - v * K).toFloat()
                else -> 1f
            }
        }

        /** 返回 a0=1 归一化的 biquad：[b0, b1, b2, a1, a2] */
        fun computeBiquad(type: Int, fIn: Float, g: Float, q: Float): DoubleArray {
            var f = fIn
            if (f > 23808f) f = 23808f
            var w = 2.0 * Math.PI * f / 48000.0
            var t = tan(w * 0.5)
            var tt = t * t
            var K = exp(0.1151292546498 * g)      // dBtoG
            var a0 = 1.0; var a1 = 0.0; var a2 = 0.0
            var b0 = 1.0; var b1 = 0.0; var b2 = 0.0

            if (g == 0f && (type == LO_S_SHELF || type == HI_S_SHELF || type == LO_R_SHELF || type == HI_R_SHELF || type == BELL2)) {
                return doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0)     // NOZEROG → reset_biquad
            }
            val QQ = q.toDouble()
            when (type) {
                BAND_PASS -> {
                    val S = 2.0 * sinh(0.5 * LOG2D * QQ)
                    a0 = 1.0 + t * S + tt; a1 = 2.0 * (tt - 1.0); a2 = 1.0 - t * S + tt
                    b0 = t * S; b1 = 0.0; b2 = -t * S
                }
                NOTCH -> {
                    val S = 2.0 * sinh(0.5 * LOG2D * QQ)
                    a0 = 1.0 + t * S + tt; a1 = 2.0 * (tt - 1.0); a2 = 1.0 - t * S + tt
                    b0 = 1.0 + tt; b1 = 2.0 * (tt - 1.0); b2 = 1.0 + tt
                }
                LO_PASS -> {
                    val S = sqrt(2.0) / QQ
                    a0 = 1.0 + t * S + tt; a1 = 2.0 * (tt - 1.0); a2 = 1.0 - t * S + tt
                    b0 = tt; b1 = 2.0 * tt; b2 = tt
                }
                HI_PASS -> {
                    val S = sqrt(2.0) / QQ
                    a0 = 1.0 + t * S + tt; a1 = 2.0 * (tt - 1.0); a2 = 1.0 - t * S + tt
                    b0 = 1.0; b1 = -2.0; b2 = 1.0
                }
                LO_S_SHELF -> {
                    val S = sqrt(2.0) / QQ
                    val kk = sqrt(K); val IK = 1.0 / kk
                    val rK = sqrt(kk); val rIK = sqrt(IK)
                    a0 = 1.0 + rIK * t * S + tt * IK
                    a1 = 2.0 * (tt * IK - 1.0)
                    a2 = 1.0 - rIK * t * S + tt * IK
                    b0 = 1.0 + rK * t * S + tt * kk
                    b1 = 2.0 * (tt * kk - 1.0)
                    b2 = 1.0 - rK * t * S + tt * kk
                }
                LO_R_SHELF -> {
                    val S = QQ * sqrt(2.0)
                    val X = sqrt(2.0 / (S - 1.0)); val Y = sqrt((S + 1.0) / (S - 1.0))
                    val kk = sqrt(K)
                    val A = X; val B = Y / kk; val C = X; val D = Y * kk
                    a0 = 1.0 + t * A + tt * B; a1 = 2.0 * (tt * B - 1.0); a2 = 1.0 - t * A + tt * B
                    b0 = 1.0 + t * C + tt * D; b1 = 2.0 * (tt * D - 1.0); b2 = 1.0 - t * C + tt * D
                }
                HI_S_SHELF -> {
                    val S = sqrt(2.0) / QQ
                    val kk = sqrt(K); val ik = 1.0 / kk
                    a0 = ik + sqrt(ik) * t * S + tt
                    a1 = 2.0 * (tt - ik)
                    a2 = ik - sqrt(ik) * t * S + tt
                    b0 = kk + sqrt(kk) * t * S + tt
                    b1 = 2.0 * (tt - kk)
                    b2 = kk - sqrt(kk) * t * S + tt
                }
                HI_R_SHELF -> {
                    t = tan((Math.PI - w) * 0.5); tt = t * t
                    val S = QQ * sqrt(2.0)
                    val X = sqrt(2.0 / (S - 1.0)); val Y = sqrt((S + 1.0) / (S - 1.0))
                    val kk = sqrt(K)
                    val A = X; val B = Y / kk; val C = X; val D = Y * kk
                    a0 = 1.0 + t * A + tt * B; a1 = -2.0 * (tt * B - 1.0); a2 = 1.0 - t * A + tt * B
                    b0 = 1.0 + t * C + tt * D; b1 = -2.0 * (tt * D - 1.0); b2 = 1.0 - t * C + tt * D
                }
                BELL2 -> {
                    val BW = QQ
                    val S = 2.0 * w * sinh(BW * LOG2D * 0.5)
                    val M = abs(K * K - K)
                    val K00 = abs(K * K - 1.0)
                    val L00 = abs(K - 1.0)
                    val piSsqr = Math.PI * Math.PI * S * S
                    val wsubpi0 = w * w - Math.PI * Math.PI
                    val wsubpi = wsubpi0 * wsubpi0
                    val num = wsubpi + K * piSsqr
                    val den = wsubpi + (1.0 / K) * piSsqr
                    val KN = sqrt(num / den)
                    val K01 = abs(K * K - KN)
                    val K11 = abs(K * K - KN * KN)
                    val L01 = abs(K - KN)
                    val W2 = sqrt(K11 / K00) * tt
                    val wX = sqrt((K + KN) / (K + 1.0)) * tt
                    val Om1 = tan(w * exp(-0.5 * LOG2D * (2.0 + BW)))
                    val Om2 = wX / Om1
                    val dW = Om2 - Om1
                    val C = dW * dW * L01 - 2.0 * W2 * (L01 - sqrt(L00 * L01))
                    val D = 2.0 * W2 * (K01 - sqrt(K11 * K00))
                    val A = sqrt((C + D) / M)
                    val B = sqrt(K * (K * C + D) / M)
                    a0 = 1.0 + A + W2; a1 = 2.0 * (W2 - 1.0); a2 = 1.0 - A + W2
                    b0 = KN + B + W2; b1 = 2.0 * (W2 - KN); b2 = KN - B + W2
                }
                else -> return doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0)
            }
            val norm = 1.0 / a0
            return doubleArrayOf(b0 * norm, b1 * norm, b2 * norm, a1 * norm, a2 * norm)
        }
    }

    private fun eqBandNode(type: Int, freq: Int, gainTenth: Int, bw: Int): Node {
        val c = Eqx.computeBiquad(type, Eqx.fParamToHz(freq), gainTenth * 0.1f, Eqx.bwParamToQ(type, bw))
        return Biquad(c[0].toFloat(), c[1].toFloat(), c[2].toFloat(), c[3].toFloat(), c[4].toFloat())
    }

    /** EQ P1/P5 的 In/Out Gain（0.1dB 单位，负值范围翻倍）+ Phase Reverse（源码 update_iogain） */
    private fun iogainCb(v: Int, iphase: Boolean): Float {
        val g = if (v < 0) v * 2 else v
        val ib = exp(0.01151292546498 * g)         // cBtoG
        return (if (iphase) -ib else ib).toFloat()
    }

    private fun buildEqp1(p: KxScript.Plugin): Node {
        if (p.param(1) != 0) return Gain(0f)                      // Mute
        if (p.param(0) != 0) return Pass()                        // Bypass
        val typ = p.param(5).coerceIn(0, 8)
        val t = Eqx.FILTER_TYPES[typ]
        val n = eqBandNode(t, p.param(6), p.param(7), p.param(8))
        return Seq(listOf(n, Gain(iogainCb(p.param(2), p.param(3) != 0))))
    }

    private fun buildEqp5(p: KxScript.Plugin): Node {
        if (p.param(1) != 0) return Gain(0f)
        if (p.param(0) != 0) return Pass()
        val list = ArrayList<Node>()
        for (b in 0 until 5) {
            val base = 4 + b * 5
            if (p.param(base) == 0) continue
            val typ = p.param(base + 1).coerceIn(0, 8)
            val t = Eqx.FILTER_TYPES[typ]
            list.add(eqBandNode(t, p.param(base + 2), p.param(base + 3), p.param(base + 4)))
        }
        list.add(Gain(iogainCb(p.param(2), p.param(3) != 0)))
        return Seq(list)
    }

    companion object {
        fun dbToG(d: Double): Double = exp(0.1151292546498 * d)
        fun q31(v: Int): Float = (v.toFloat() / 2147483647f).coerceIn(0f, 1f)

        /** 哪些 KxScript.Type 有真正的 DSP 实现（不是 Pass） */
        fun isImplemented(type: KxScript.Type): Boolean = when (type) {
            KxScript.Type.EQ_HIGHPASS, KxScript.Type.APSCOMP, KxScript.Type.GAINX, KxScript.Type.PITCH,
            KxScript.Type.TIMBRE, KxScript.Type.EQP1, KxScript.Type.EQP5, KxScript.Type.NOISEGATE2TS,
            KxScript.Type.APSEXP, KxScript.Type.APSEXPPLUS, KxScript.Type.EXCITER, KxScript.Type.APSFUZZ,
            KxScript.Type.SPUTNIK, KxScript.Type.NOISEGATEST, KxScript.Type.EQ_BANDPASS, KxScript.Type.EQG10,
            KxScript.Type.GAIN, KxScript.Type.AMP, KxScript.Type.STMIX, KxScript.Type.X4,
            KxScript.Type.FLANGER, KxScript.Type.CHORUS, KxScript.Type.DELAYB, KxScript.Type.DELAYA,
            KxScript.Type.EFXREVERB, KxScript.Type.AUTOWAH, KxScript.Type.MX6, KxScript.Type.HARMONICSGEN,
            KxScript.Type.DYNAMICA, KxScript.Type.REVERB, KxScript.Type.ADC, KxScript.Type.SRC,
            KxScript.Type.K1LT, KxScript.Type.ASIO, KxScript.Type.MX8,
            KxScript.Type.APSCOMPSC, KxScript.Type.INFO, KxScript.Type.FXBUS,
            KxScript.Type.STEREO_EXT, KxScript.Type.HQ_INTEGRATOR, KxScript.Type.MX4, KxScript.Type.SOUNDGEN,
            KxScript.Type.HQ4X2, KxScript.Type.FEEDBACK_DESTROYER -> true
            else -> false
        }
    }

    /**
     * 解析后的效果链自检报告（给界面弹窗用）：
     *   total = .kx 里插件总数、implemented = 有真实 DSP 的个数、passThrough = 没实现/直通的（名字列表）、
     *   unknown = 完全不认识 GUID 的（名字 + guid）、ran = 是否跑过全链测试、testChanged = 测试里输出和输入不同
     */
    data class Report(
        val total: Int,
        val implemented: Int,
        val passThrough: List<String>,
        val unknown: List<String>,
        /** 未知 GUID 但匹配到 .da、由 DaneDsp 执行的插件（pgm_xx 文件名） */
        val daDriven: List<String> = emptyList(),
        val ran: Boolean = false,
        val changed: Boolean = false,
        val inPeak: Float = 0f,
        val outPeak: Float = 0f,
    )

    /** 拿当前链跑一小段正弦（1000Hz，0.1 幅度）自检：有没有被处理、输出电平是否合理 */
    fun selfTest(): Report {
        val ps = script.plugins.values.toList()
        // 完全不认识 = UNKNOWN、不在别名表、也没有对应 .da
        val unknown = ps.filter { it.type == KxScript.Type.UNKNOWN && KxScript.aliasName(it.guidOriginal) == null && !script.hasDa(it) }
            .map { "pgm_${it.id} guid=${it.guidOriginal.ifEmpty { "?" }}" }
        // 认识（有名字）但还没有真实 DSP 的：按类型名或别名表显示
        val pass = ps.filter { p ->
            if (p.type != KxScript.Type.UNKNOWN) !isImplemented(p.type)
            else KxScript.aliasName(p.guidOriginal) != null && !script.hasDa(p)
        }.map { p ->
            val nm = if (p.type != KxScript.Type.UNKNOWN) p.type.name else (KxScript.aliasName(p.guidOriginal) ?: "?")
            "pgm_${p.id} $nm"
        }
        val daDriven = ps.filter { script.hasDa(it) }.map { "pgm_${it.id} ${it.guidOriginal} (.da)" }
        val impl = ps.count { (it.type != KxScript.Type.UNKNOWN && isImplemented(it.type)) || script.hasDa(it) }
        // 测试：跑一遍 process（按连接图），看输出是否被改变
        val x = FloatArray(480)
        var ph = 0.0
        for (i in 0 until 480) { x[i] = (0.1 * sin(ph)).toFloat(); ph += 2 * Math.PI * 1000.0 / sr }
        var ip = 0f
        for (v in x) { val a = abs(v); if (a > ip) ip = a }
        process(x, 480)
        var op = 0f
        for (v in x) { val a = abs(v); if (a > op) op = a }
        var diff = 0f
        for (i in 0 until 480) { val o = (0.1 * sin(2 * Math.PI * 1000.0 * i / sr)).toFloat(); val d = abs(x[i] - o); if (d > diff) diff = d }
        return Report(
            total = ps.size, implemented = impl, passThrough = pass, unknown = unknown, daDriven = daDriven,
            ran = true, changed = diff > 1e-4f, inPeak = ip, outPeak = op,
        )
    }

    /**
     * Exciter（b6f810e8，kx_drv/da/Exciter.da「Simple Aural Exciter」）：
     * 4 抽头高通 (-1/3, 1, -1, 1/3) → log 激励 → out = dry*input + wet*drive
     * 参数：amount（激励量）, wet（湿声）, dry（干声）——都是 Q31 小数（.kx 里是 0x41470000 之类）
     */
    private class Exciter(amount: Float, private val wet: Float, private val dry: Float) : Node() {
        private var x1 = 0f; private var x2 = 0f; private var x3 = 0f
        private val amt = (amount * 16f).coerceIn(0.01f, 16f)
        override fun process(x: FloatArray, n: Int) {
            for (i in 0 until n) {
                val v = x[i]
                val hp = -0.3333f * v + x1 - x2 + 0.3333f * x3
                x3 = x2; x2 = x1; x1 = v
                val a = abs(hp)
                val d = if (a < 1e-7f) 0f else Math.signum(hp) * ln(1f + amt * a) / ln(1f + amt)
                x[i] = v * dry + d * wet
            }
        }
    }

    /** APS Fuzz（0fc51a60，kxfx_pack/apsfuzz.cpp）：Pre LP → log 失真（Edge）→ 带通 EQ（Center/Bandwidth）→ Gain */
    private class ApsFuzz(lpHz: Float, edge: Float, centerHz: Float, bwHz: Float, gainDb: Float) : Node() {
        private val k = (1.0 - exp(-2.0 * Math.PI * lpHz.coerceIn(20f, 24000f) / 48000.0)).toFloat()
        private var lp = 0f
        private val w = 2.0 * Math.PI * centerHz.coerceIn(20f, 20000f) / 48000.0
        private val alpha = (Math.sin(w) / (2.0 * (bwHz / centerHz.coerceAtLeast(1f)).coerceAtLeast(0.05f))).toFloat()
        private val cs = Math.cos(w).toFloat()
        private val a0 = 1f + alpha
        private val b0 = alpha / a0; private val b2 = -alpha / a0
        private val a1 = -2f * cs / a0; private val a2 = (1f - alpha) / a0
        private var z1 = 0f; private var z2 = 0f
        private val g = 10f.pow(gainDb / 20f)
        private val drive = 1f + edge * 0.2f
        override fun process(x: FloatArray, n: Int) {
            for (i in 0 until n) {
                lp += k * (x[i] - lp)
                val v = Math.signum(lp) * ln(1f + drive * abs(lp)) / ln(1f + drive)
                val y = b0 * v + z1
                z1 = b2 * v - a1 * y + z2
                z2 = -a2 * y
                x[i] = y * g
            }
        }
    }

    /** NoiseGateST（825a404c，ProFx 立体声噪声门）：参数 0.1dB / ms 换算，和 KxMixer 的噪声门同一套滞回 */
    private inner class NoiseGateST(thrDb: Float, deltaDb: Float, holdMs: Float, attMs: Float, relMs: Float) : Node() {
        private val thrOn = 10f.pow(thrDb / 20f)
        private val thrOff = 10f.pow((thrDb + deltaDb) / 20f)
        private val holdN = (holdMs * 0.001f * sr).toInt().coerceAtLeast(0)
        private val att = if (attMs <= 0f) 1f else 1f - exp(-1f / (attMs * 0.001f * sr))
        private val rel = if (relMs <= 0f) 1f else 1f - exp(-1f / (relMs * 0.001f * sr))
        private var open = false
        private var holdLeft = 0
        private var gain = 0f
        override fun process(x: FloatArray, n: Int) {
            for (i in 0 until n) {
                val a = abs(x[i])
                if (a >= thrOn) { open = true; holdLeft = holdN }
                else if (holdLeft > 0) holdLeft--
                else if (a < thrOff) open = false
                val target = if (open) 1f else 0f
                gain += (target - gain) * (if (target > gain) att else rel)
                x[i] *= gain
            }
        }
    }

    /** Sputnik（84b75746，kxfx_pack da_Sputnik「Unusual vibrato」）：延迟线调制颤音 */
    private class Sputnik(private val depth: Float, private val rateA: Float, private val rateB: Float, private val b2Depth: Float, private val sr: Int) : Node() {
        private val size = 1024
        private val buf = FloatArray(size)
        private var w = 0
        private var ph = 0f
        private var ph2 = 0f
        override fun process(x: FloatArray, n: Int) {
            for (i in 0 until n) {
                val v = x[i]
                buf[w] = v
                val lfo = sin(6.2831853f * ph)
                val lfo2 = sin(6.2831853f * ph2)
                val d = (64f + depth * 64f * lfo * (1f + b2Depth * lfo2)).coerceIn(0f, (size - 2).toFloat())
                var rp = w - d
                if (rp < 0f) rp += size
                val i0 = rp.toInt().coerceIn(0, size - 1)
                val fr = rp - i0
                val i1 = if (i0 + 1 < size) i0 + 1 else 0
                x[i] = buf[i0] * (1f - fr) + buf[i1] * fr
                w++; if (w >= size) w = 0
                ph += rateA * 10f / sr; if (ph >= 1f) ph -= 1f
                ph2 += rateB * 10f / sr; if (ph2 >= 1f) ph2 -= 1f
            }
        }
    }

    /**
     * EQ Bandpass（6dc235cf，kxfx_pack/EQ_Bandpass.cpp）：
     * 源码写明「The filter is based on RBJ-AUDIO-EQ-Cookbook」，参数 Freq(20..19980 对数映射)、Width(Q)=param/100。
     * 用标准 RBJ 带通（const 0dB 峰值）：b0=alpha/a0, b2=-alpha/a0, a1=-2cos/a0, a2=(1-alpha)/a0。
     * （源码里 dumm=2 那套归一化是给 10k1 微码定点的中间值，直接按 RBJ 标准式等价。）
     */
    private class EqBandpass(freqParam: Int, qParam: Int) : Node() {
        private val b0: Float; private val b2: Float; private val a1: Float; private val a2: Float
        private var z1 = 0f
        private var z2 = 0f
        init {
            val f = (20.0 * exp(ln(20000.0 / 20.0) / (20000.0 - 20.0) * freqParam.coerceIn(20, 19980))).toFloat()
            val q = (qParam.coerceAtLeast(5) / 100.0)
            val w = 2.0 * Math.PI * f / 48000.0
            val sn = sin(w); val cs = cos(w)
            val alpha = sn / (2.0 * q)
            val a0 = 1.0 + alpha
            b0 = (alpha / a0).toFloat()
            b2 = (-alpha / a0).toFloat()
            a1 = (-2.0 * cs / a0).toFloat()
            a2 = ((1.0 - alpha) / a0).toFloat()
        }
        override fun process(x: FloatArray, n: Int) {
            for (i in 0 until n) {
                val v = x[i]
                val y = b0 * v + z1
                z1 = -a1 * y + z2
                z2 = b2 * v - a2 * y
                x[i] = y
            }
        }
    }

    /**
     * EQ G10（80100005，kxfx_ufx/src/plug-ins/eqg10.cpp / eqg10_dsp.h）：
     * 10 段图形均衡（31/62/125/250/500/1k/2k/4k/8k/16k Hz），每段增益 = 参数/10 dB（±12dB），
     * 另带 Input Gain（参数 12，0..-240 → 0..-24 dB）与 Bypass/Mute。
     * 每段用 RBJ 峰值 biquad（Q≈1.41 ≈ 一个倍频程）。
     */
    private class EqG10(bypass: Boolean, mute: Boolean, gainsTenth: IntArray, inGainTenth: Int) : Node() {
        companion object { val BANDS = floatArrayOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f) }
        private val pass = bypass || mute
        private val inGain: Float = if (pass) 1f else 10f.pow(inGainTenth / 200f)
        private val coefs = ArrayList<FloatArray>()
        init {
            if (!pass) for (b in 0 until 10) {
                val gdb = gainsTenth[b] / 10f
                if (gdb == 0f) continue
                val w = 2.0 * Math.PI * BANDS[b].coerceAtMost(20000f) / 48000.0
                val q = 1.41
                val A = 10.0.pow(gdb / 40.0)
                val alpha = Math.sin(w) / (2.0 * q)
                val a0 = 1.0 + alpha / A
                coefs.add(floatArrayOf(
                    ((1.0 + alpha * A) / a0).toFloat(), (-2.0 * Math.cos(w) / a0).toFloat(), ((1.0 - alpha * A) / a0).toFloat(),
                    (-2.0 * Math.cos(w) / a0).toFloat(), ((1.0 - alpha / A) / a0).toFloat(),
                ))
            }
        }
        private val z = Array(coefs.size) { FloatArray(2) }
        override fun process(x: FloatArray, n: Int) {
            if (pass) return
            for (k in coefs.indices) {
                val c = coefs[k]; val zz = z[k]
                val b0 = c[0]; val b1 = c[1]; val b2 = c[2]; val a1 = c[3]; val a2 = c[4]
                for (i in 0 until n) {
                    val v = x[i]
                    val y = b0 * v + zz[0]
                    zz[0] = b1 * v - a1 * y + zz[1]
                    zz[1] = b2 * v - a2 * y
                    x[i] = y
                }
            }
            if (inGain != 1f) for (i in 0 until n) x[i] *= inGain
        }
    }

    /** Gain（79b68b0b，kxfx_pack/gain.cpp）：1 个参数 = 线性增益 ×0x20000000（0x20000000 → 1.0） */
    private class GainLin(val g: Float) : Node() {
        override fun process(x: FloatArray, n: Int) { if (g != 1f) for (i in 0 until n) x[i] *= g }
    }

    /** Amp / gainHQ（d7e58d27，kxfx_pack/amp.cpp）：参数 Lock / Left Level(cB) / Right Level(cB) → dB 增益 */
    private class AmpGain(lock: Boolean, lv: Int, rv: Int) : Node() {
        private val g: Float = 10f.pow(((if (lock) lv else lv) / 10f) / 20f)
        override fun process(x: FloatArray, n: Int) { if (g != 1f) for (i in 0 until n) x[i] *= g }
    }

    /** Stereo Mix + Gain（34131ae6，kxfx_pack/stmix.cpp）：两路混音（单声道链用第 1 路增益） */
    private class StMix(g1: Int, g2: Int) : Node() {
        private val g: Float = 10f.pow(g1 / 200f)
        override fun process(x: FloatArray, n: Int) { if (g != 1f) for (i in 0 until n) x[i] *= g }
    }

    /** x4（f0edcc1f，kxfxlib/da_x4.cpp）：4 倍放大 */
    private class X4 : Node() { override fun process(x: FloatArray, n: Int) { for (i in 0 until n) x[i] *= 4f } }

    /** APS Flanger（99651dbe，kxfx_pack/flanger.cpp）：Wet Level / Feedback / LFO Depth / LFO Frequency */
    private class Flanger(wetPct: Float, fbPct: Float, depthPct: Float, freqParam: Float, private val sr: Int) : Node() {
        private val size = 2048
        private val buf = FloatArray(size)
        private var w = 0
        private var ph = 0f
        private var fb = 0f
        private val wet = wetPct.coerceIn(0f, 100f) / 100f
        private val feedback = (fbPct.coerceIn(-99f, 99f) / 99f) * 0.98999f
        private val depth = (depthPct.coerceIn(0f, 100f) / 100f) * 0.000092f * sr   // 采样
        private val rate = (freqParam.coerceIn(0f, 1000f) / 1000f) * 0.001308f * sr   // 每采样相位增
        override fun process(x: FloatArray, n: Int) {
            for (i in 0 until n) {
                val v = x[i]
                val d = 2f + depth * 0.5f * (1f + sin(6.2831853f * ph))
                var rp = w - d
                if (rp < 0f) rp += size
                var i0 = rp.toInt(); if (i0 >= size) i0 -= size
                val fr = rp - i0
                val i1 = if (i0 + 1 < size) i0 + 1 else 0
                val dl = buf[i0] * (1f - fr) + buf[i1] * fr
                buf[w] = v + dl * feedback
                w++; if (w >= size) w = 0
                ph += rate; if (ph >= 1f) ph -= 1f
                x[i] = v * (1f - wet) + dl * wet
            }
        }
    }

    /** Chorus（995d7333，kxfxlib/da_chorus.cpp）：fxlevel / feedback / depth / modfreq（Q31 小数） */
    private class Chorus(level: Float, fb: Float, depth: Float, modfreq: Float, private val sr: Int) : Node() {
        private val size = 4096
        private val buf = FloatArray(size)
        private var w = 0
        private var ph = 0f
        private val wet = level.coerceIn(0f, 1f)
        private val feedback = fb.coerceIn(-0.95f, 0.95f)
        private val depthS = (depth.coerceAtLeast(0f) * 1200f)
        private val rate = modfreq * sr
        override fun process(x: FloatArray, n: Int) {
            for (i in 0 until n) {
                val v = x[i]
                val d = 1000f + depthS * 0.5f * (1f + sin(6.2831853f * ph))
                var rp = w - d
                if (rp < 0f) rp += size
                var i0 = rp.toInt(); if (i0 >= size) i0 -= size
                val fr = rp - i0
                val i1 = if (i0 + 1 < size) i0 + 1 else 0
                val dl = buf[i0] * (1f - fr) + buf[i1] * fr
                buf[w] = v + dl * feedback
                w++; if (w >= size) w = 0
                ph += rate; if (ph >= 1f) ph -= 1f
                x[i] = v * (1f - wet) + dl * wet
            }
        }
    }

    /** Delay B（bc7d0aa0，kxfxlib/da_delay_b.cpp）：dry / wet / feedback / time / panning（Q31） */
    private class DelayB(
        private val dry: Float, private val wet: Float, feedback: Float, time: Float, private val sr: Int,
        private val panning: Float = 0.5f,
    ) : Node() {
        private val size = 64000
        private val buf = FloatArray(size)
        private var w = 0
        private val d = (time.coerceIn(0f, 1f) * (size - 2)).toInt().coerceAtLeast(1)
        private val fb = feedback.coerceIn(-0.95f, 0.95f)
        override fun process(x: FloatArray, n: Int) {
            for (i in 0 until n) {
                val v = x[i]
                var rp = w - d; if (rp < 0) rp += size
                val dl = buf[rp]
                buf[w] = v + dl * fb
                w++; if (w >= size) w = 0
                x[i] = v * dry + dl * wet
            }
        }
    }

    /** Delay A（80100006，kxfxlib/da_delay_a.cpp）：dry / wet / feedback / time1 / time2 / xfeed（Q31） */
    private class DelayA(private val dry: Float, private val wet: Float, feedback: Float, time: Float, private val sr: Int) : Node() {
        private val size = 64000
        private val buf = FloatArray(size)
        private var w = 0
        private val d = (time.coerceIn(0f, 1f) * (size - 2)).toInt().coerceAtLeast(1)
        private val fb = feedback.coerceIn(-0.95f, 0.95f)
        override fun process(x: FloatArray, n: Int) {
            for (i in 0 until n) {
                val v = x[i]
                var rp = w - d; if (rp < 0) rp += size
                val dl = buf[rp]
                buf[w] = v + dl * fb
                w++; if (w >= size) w = 0
                x[i] = v * dry + dl * wet
            }
        }
    }

    /** EFX ReverbStation（4b430233，kxfx_efx_reverb/rev_da.cpp 的 18 个参数）：简化混响（FDN 式梳状 + 全通） */
    private class EfxReverb(
        inLevel: Float, er: Float, rev: Float, dry: Float, pre: Int, decay: Int, diff: Int, damp: Int, outLevel: Float,
        private val sr: Int,
    ) : Node() {
        private val combs = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491).map { it.coerceAtLeast(1) }
        private val delays = Array(6) { FloatArray(combs[it]) }
        private val idxs = IntArray(6)
        private val lp = FloatArray(6)
        private val fbCoef = 0.2f + decay.coerceIn(0, 60) / 60f * 0.78f
        private val dampCoef = 0.05f + damp.coerceIn(0, 60) / 60f * 0.6f
        private val preN = (pre.coerceIn(0, 60) * 48).coerceAtMost(4096)          // pre-delay 采样（pre×1ms）
        private val preBuf = FloatArray(maxOf(1, preN))
        private var preI = 0
        private val dryG = dry.coerceIn(0f, 6f) / 10f
        private val revG = rev.coerceIn(0f, 6f) / 10f
        private val inG = inLevel.coerceIn(0f, 6f) / 10f
        private val outG = outLevel.coerceIn(0f, 6f) / 10f
        override fun process(x: FloatArray, n: Int) {
            for (i in 0 until n) {
                var v = x[i] * inG
                if (preN > 0) { val t = preBuf[preI]; preBuf[preI] = v; preI++; if (preI >= preN) preI = 0; v = t }
                var acc = 0f
                for (k in 0 until 6) {
                    val d = delays[k]; val id = idxs[k]
                    val o = d[id]
                    lp[k] += (o - lp[k]) * (1f - dampCoef)
                    d[id] = v + lp[k] * fbCoef
                    idxs[k] = if (id + 1 >= d.size) 0 else id + 1
                    acc += o
                }
                x[i] = (x[i] * dryG + acc * revG / 6f) * outG
            }
        }
    }

    /** APS AutoWah（441a09a0，kxfx_pack/autowah.cpp）：包络跟随的带通滤波器 */
    private class AutoWah(private val baseHz: Float, private val bandHz: Float, attack: Float, release: Float, private val range: Float, private val sr: Int) : Node() {
        private var env = 0f
        private val atk = if (attack <= 0f) 1f else 1f - exp(-1f / (attack * 0.001f * sr))
        private val rel = if (release <= 0f) 1f else 1f - exp(-1f / (release * 0.001f * sr))
        private var z1 = 0f; private var z2 = 0f
        private var curF = baseHz
        override fun process(x: FloatArray, n: Int) {
            for (i in 0 until n) {
                val v = x[i]
                val a = abs(v)
                env += (a - env) * (if (a > env) atk else rel)
                curF += (baseHz * (1f + range.coerceIn(0f, 100f) / 100f * env * 4f) - curF) * 0.01f
                val f = curF.coerceIn(60f, 6000f)
                val w = 2.0 * Math.PI * f / sr
                val q = (f / bandHz.coerceAtLeast(1f)).coerceIn(0.5f, 20f)
                val alpha = sin(w).toFloat() / (2f * q)
                val cs = cos(w).toFloat()
                val a0 = 1f + alpha
                val b0 = alpha / a0; val b2 = -alpha / a0
                val a1 = -2f * cs / a0; val a2 = (1f - alpha) / a0
                val y = b0 * v + z1
                z1 = b2 * v - a1 * y + z2
                z2 = -a2 * y
                x[i] = y
            }
        }
    }

    /**
     * ProFx MX6 / MX8 调音台（f02fc662 / 1175058b）—— 按 kxfx_pack/mx6.cpp（ProFx v3.09/3552 布局）重写：
     *   p0..N-1          input_level1..N  输入推子（dB×10，-480 静音）
     *   pN, pN+1         main_level / record_level（dB×10）
     *   pN+2..2N+1       send1>a (Ch1..N，0..100%)
     *   2N+2..3N+1       send2>b (Ch1..N，0..100%)
     *   3N+2..4N+1       input_enable（通道使能）
     *   4N+2..5N+1       rec_enable（→ Rec 总线）
     *   5N+2..6N+1       main_enable（→ Main 总线）
     *   6N+2, 6N+3       swap_outputs(主/录互换) / pre_fader_rec
     * 输入端口 0x4000+2c(L) / 0x4001+2c(R)；输出端口 0x8000/1 Main、0x8002/3 Rec、0x8004/5 Send1、0x8006/7 Send2。
     * 所有路由都在推子后（POST），和 mx6_help.txt 一致。
     */
    private class MxNode(p: KxScript.Plugin, private val nch: Int) : PortNode {
        private val vol = FloatArray(nch) { i -> dbo(p.param(i).toFloat()) }
        private val mainLevel = dbo(p.param(nch).toFloat())
        private val recLevel = dbo(p.param(nch + 1).toFloat())
        private val send1 = FloatArray(nch) { i -> p.param(nch + 2 + i).coerceIn(0, 100) / 100f }
        private val send2 = FloatArray(nch) { i -> p.param(2 * nch + 2 + i).coerceIn(0, 100) / 100f }
        private val inEn = BooleanArray(nch) { i -> p.param(3 * nch + 2 + i) != 0 }
        private val recEn = BooleanArray(nch) { i -> p.param(4 * nch + 2 + i) != 0 }
        private val mainEn = BooleanArray(nch) { i -> p.param(5 * nch + 2 + i) != 0 }
        private val swap = p.param(6 * nch + 2) != 0
        private val preFader = p.param(6 * nch + 3) != 0

        private fun dbo(v: Float): Float = if (v <= -480f) 0f else 10f.pow(v / 200f)

        override fun processPorts(ins: Map<Int, FloatArray>, n: Int): Map<Int, FloatArray> {
            var main = FloatArray(n)
            var rec = FloatArray(n)
            val s1 = FloatArray(n)
            val s2 = FloatArray(n)
            for (c in 0 until nch) {
                if (!inEn[c]) continue
                val l = ins[0x4000 + 2 * c]
                val r = ins[0x4001 + 2 * c]
                if (l == null && r == null) continue
                val gv = vol[c]
                val g1 = send1[c]
                val g2 = send2[c]
                val me = mainEn[c]
                val re = recEn[c]
                for (i in 0 until n) {
                    val m: Float = if (l != null && r != null && l !== r) (l[i] + r[i]) * 0.5f else (l ?: r)!![i]
                    val post = m * gv
                    if (me) main[i] += post
                    if (re) rec[i] += if (preFader) m else post
                    if (g1 != 0f) s1[i] += post * g1
                    if (g2 != 0f) s2[i] += post * g2
                }
            }
            for (i in 0 until n) { main[i] *= mainLevel; rec[i] *= recLevel }
            if (swap) { val t = main; main = rec; rec = t }
            return mapOf(
                0x8000 to main, 0x8001 to main,
                0x8002 to rec, 0x8003 to rec,
                0x8004 to s1, 0x8005 to s1,
                0x8006 to s2, 0x8007 to s2,
            )
        }
    }

    /**
     * HarmonicsGen（251a33a7，kx_drv/da/HarmonicsGen.da）—— 按微码逐条翻译：
     *   A1 峰值包络每采样 −0.00001，不超过 |x|；A2 同样跟 |h2|；
     *   h2 = 2x² − A1²；h3 = x·h2；h4 = 2h2² − A2²；h5 = h3·h2 + h4 + h3；out = h5 + h2 + h1
     */
    private class HarmonicsGen(val vol: Float) : Node() {
        private var a1 = 0f
        private var a2 = 0f
        override fun process(x: FloatArray, n: Int) {
            for (i in 0 until n) {
                val h1 = x[i]
                a1 -= 0.00001f
                val c1 = abs(h1)
                if (c1 > a1) a1 = c1
                val h2 = 2f * h1 * h1 - a1 * a1
                val h3 = h1 * h2
                a2 -= 0.00001f
                val c2 = abs(h2)
                if (c2 > a2) a2 = c2
                val h4 = 2f * h2 * h2 - a2 * a2
                val h5 = h3 * h2 + h4 + h3
                x[i] = (h5 + h2 + h1) * vol
            }
        }
    }

    /**
     * Dynamica（7c0403d2，kxfx_dynamica/dynamica.cpp）17 参数：
     *  0 Input Gain(dB×10) 1 Output Gain(dB×10) 2 Gain Attack 3 Gain Release
     *  4 Level Attack 5 Level Release 6 Threshold1(dB×10) 7 Threshold2(dB×10)
     *  8 Mode1 9 Ratio1 10 Mode2 11 Ratio2 12 Mode3 13 Ratio3 14 LookAhead 15 SideChain 16 Knee
     * 按源码 ratio_to_val / time_to_val / time_to_exp 换算，做成「阈值 + 比例」的动态压缩/扩展。
     */
    private class Dynamica(p: KxScript.Plugin) : Node() {
        private val inG = 10f.pow(p.param(0) / 200f)
        private val outG = 10f.pow(p.param(1) / 200f)
        private val thr1 = 10f.pow(p.param(6) / 200f).coerceIn(1e-4f, 1f)
        private val thr2 = 10f.pow(p.param(7) / 200f).coerceIn(1e-4f, 1f)
        private val ratio1 = ratioToVal(p.param(9)).let { if (p.param(8) == 0) 1f / it else it }.coerceIn(0.1f, 20f)
        private val ratio2 = ratioToVal(p.param(11)).let { if (p.param(10) == 0) 1f / it else it }.coerceIn(0.1f, 20f)
        private val atk = timeCoef(p.param(2).toFloat())
        private val rel = timeCoef(p.param(3).toFloat())
        private val latchAtk = timeCoef(p.param(4).toFloat())
        private val latchRel = timeCoef(p.param(5).toFloat())
        private var env = 0f
        private var level = 0f

        private fun ratioToVal(v: Int): Float {
            // 源码: v<=484: exp(2·ln10·(v/484 − 10))；v>=516: 负值同式；中间=10000
            if (v <= 484) return (10.0.pow(2.0 * (v / 484.0 - 1.0))).toFloat()
            if (v >= 516) return -(10.0.pow(2.0 * ((1000 - v) / 484.0 - 1.0))).toFloat()
            return 10000f
        }
        private fun timeCoef(v: Float): Float {
            // time_to_val = 10^(5v/1000 − 1)，time_to_exp = exp(−1/(48·value))  → 秒→系数
            val ms = Math.pow(10.0, 5.0 * v / 1000.0 - 1.0)
            return (1.0 - Math.exp(-1.0 / (48.0 * ms))).toFloat().coerceIn(0.0001f, 1f)
        }

        override fun process(x: FloatArray, n: Int) {
            for (i in 0 until n) {
                val v = x[i] * inG
                val a = abs(v)
                level += (a - level) * (if (a > level) latchAtk else latchRel)
                env += (level - env) * (if (level > env) atk else rel)
                // 压缩（ratio>1: env>thr 时压） / 扩展（ratio<1: 反向）
                var g = 1f
                if (env > thr1) {
                    if (ratio1 > 1f) g = (thr1 / env) * (env / thr1).pow(1f / ratio1)
                } else if (ratio1 < 1f && env > 1e-7f) {
                    g = (env / thr1).pow(ratio1 - 1f).coerceIn(0f, 8f)
                }
                x[i] = v * g * outG
            }
        }
    }

    /**
     * Rev2（80100009，kxfx_ufx/src/plug-ins/rev2.cpp，26 参数）混响。
     * 参数：0 Bypass 1 Mute 2 DryOn 3 DryMix 4 WetOn 5 WetMix 6 EarlyOn 7 RevOn 8 Early/Rev
     *       11 RevAlgorithm 13 Azimuth 14 PreDelay(ms) 15 Decay 16 Diffuse 17..25 切频
     * 采用源码的混音换算：l = −((mix²)>>4)，gain = 10^(l/10dB)；wet d = cBtoG(l)/1.25，early/rev 按 8 号参数分配。
     * 混响体：4 梳状 + 2 全通（Schroeder/Freeverb 式），Decay→反馈、Diffuse→全通系数、PreDelay→预延迟。
     */
    private class Rev2(p: KxScript.Plugin, private val sr: Int) : Node() {
        private val bypass = p.param(0) != 0 || p.param(1) != 0
        private val dryMix = p.param(3).coerceIn(0, 99)
        private val wetMix = p.param(5).coerceIn(0, 99)
        private val earlyOn = p.param(6) != 0 && p.param(2) != 0
        private val revOn = p.param(7) != 0
        private val erBal = p.param(8).coerceIn(0, 100)
        private val preMs = p.param(14).coerceIn(0, 200)
        private val decay = p.param(15).coerceIn(0, 100)
        private val diffuse = p.param(16).coerceIn(0, 100)
        private val dryG: Float
        private val wetG: Float
        init {
            val l = -((dryMix * dryMix) shr 4)
            dryG = Math.exp(0.01151292546498 * l).toFloat()
            val lw = -((wetMix * wetMix) shr 4)
            val d = (1.0 / 1.25) * Math.exp(0.01151292546498 * lw)
            var f = erBal * 0.01
            val revPart = (2.25 - f) * f
            f = (100 - erBal) * 0.01
            val earlyPart = (2.25 - f) * f
            wetG = (d * (0.5 * revPart + 0.5 * earlyPart)).toFloat()
        }
        private val preN = (preMs * sr / 1000).coerceAtMost(sr)
        private val preBuf = FloatArray(maxOf(1, preN))
        private var preI = 0
        private val combs = intArrayOf(1116, 1188, 1277, 1356).map { (it * sr / 44100).coerceAtLeast(8) }
        private val combBuf = Array(4) { FloatArray(combs[it]) }
        private val combI = IntArray(4)
        private val combLp = FloatArray(4)
        private val apSizes = intArrayOf(556, 441).map { (it * sr / 44100).coerceAtLeast(4) }
        private val apBuf = Array(2) { FloatArray(apSizes[it]) }
        private val apI = IntArray(2)
        private val fb = 0.30f + decay / 100f * 0.62f
        private val apG = 0.2f + diffuse / 100f * 0.5f
        private val damp = 0.45f

        override fun process(x: FloatArray, n: Int) {
            if (bypass) return
            for (i in 0 until n) {
                val inp = x[i]
                var v = inp
                if (preN > 0) { val t = preBuf[preI]; preBuf[preI] = v; preI++; if (preI >= preN) preI = 0; v = t }
                var acc = 0f
                for (k in 0 until 4) {
                    val d = combBuf[k]; val id = combI[k]
                    val o = d[id]
                    combLp[k] += (o - combLp[k]) * (1f - damp)
                    d[id] = v + combLp[k] * fb
                    combI[k] = if (id + 1 >= d.size) 0 else id + 1
                    acc += o
                }
                acc *= 0.25f
                for (k in 0 until 2) {
                    val d = apBuf[k]; val id = apI[k]
                    val o = d[id]
                    d[id] = acc + o * apG
                    acc = o - acc * apG
                    apI[k] = if (id + 1 >= d.size) 0 else id + 1
                }
                val wet = if (earlyOn || revOn) acc * wetG * 2f else 0f
                x[i] = inp * dryG + wet
            }
        }
    }

    /**
     * ADC（9a35a629，kxfx_adc/adc.cpp）：AC97 模拟输入（麦克风）增益。
     *   参数 0 GangRecSource、1/2 Left/RightRecSource、3/4 RecGainL/R（0..15 = 0..+22dB）、
     *   5 LineGain、6 MicGain（0..31 → 0..−46.5dB，1.5dB 步进）、7 CDGain、8 AuxGain、
     *   9 ON_REC、10 ON_LINE、11 ON_MIC、12 ON_CD、13 ON_AUX、14 MicBoost(+20dB)、15/16（UDA）
     *   手机只有一路麦克风：用 MicGain(6) + MicBoost(14) + RecGain(3)（若是 rec 来源）算总增益。
     */
    private class Adc(p: KxScript.Plugin) : Node() {
        private val g: Float
        init {
            var db = 0f
            // MicGain: 0..31 → 0..−46.5 dB (1.5 dB/step)；0 = 0dB
            db += -1.5f * p.param(6).coerceIn(0, 31)
            if (p.param(14) != 0) db += 20f                             // +20dB Mic boost（AC97 MIC_VOL bit6）
            // RecGainL: 0..15 → 0..+22dB（0dB 起）— 只在 Rec 启用时生效
            if (p.param(9) != 0) db += 22f * p.param(3).coerceIn(0, 15) / 15f
            g = 10f.pow(db.coerceIn(-60f, 24f) / 20f)
        }
        override fun process(x: FloatArray, n: Int) {
            if (g != 1f) for (i in 0 until n) x[i] *= g
        }
    }

    /** 硬件路由类插件（SRC / K1LT / ASIO / MX8）：选择声卡输入/输出端口，单声道手机链里 = 不变（恒等） */
    private class Routing : Node() { override fun process(x: FloatArray, n: Int) {} }

    /** 多端口节点（MX6/MX8 调音台）：输入端口号(0x4000..) → 数据；输出端口号(0x8000..) → 数据 */
    private interface PortNode {
        fun processPorts(ins: Map<Int, FloatArray>, n: Int): Map<Int, FloatArray>
    }

    /** 单流节点包成端口式：输入取 0x4000/0x4001，输出同时给 0x8000/0x8001 */
    private class MonoPort(private val nd: Node) : PortNode {
        override fun processPorts(ins: Map<Int, FloatArray>, n: Int): Map<Int, FloatArray> {
            val src = ins[0x4000] ?: ins[0x4001] ?: ins.values.firstOrNull()
            val buf = FloatArray(n)
            if (src != null) System.arraycopy(src, 0, buf, 0, n)
            nd.process(buf, n)
            return mapOf(0x8000 to buf, 0x8001 to buf)
        }
    }

    /**
     * APS Compressor+（a3dd55eb，kxfx_pack/apscompsc.cpp）：参数 0..5 同 APS Comp（Attack/Release/PostGain/Threshold/Ratio/PreDelay），
     * 第 7 个参数 p6 = 侧链开关：开了电平检测就取侧链输入（端口 0x4002/0x4003），音频仍从主输入（0x4000/0x4001）进来。
     */
    private class CompScNode(private val dyn: Dynamics, private val sidechain: Boolean) : PortNode {
        override fun processPorts(ins: Map<Int, FloatArray>, n: Int): Map<Int, FloatArray> {
            val src = ins[0x4000] ?: ins[0x4001] ?: ins.values.firstOrNull()
            val buf = FloatArray(n)
            if (src != null) System.arraycopy(src, 0, buf, 0, n)
            val sc = if (sidechain) (ins[0x4002] ?: ins[0x4003]) else null
            dyn.processSc(buf, sc, n)
            return mapOf(0x8000 to buf, 0x8001 to buf)
        }
    }

    /** Stereo extension（5c0d8a23，kx_drv/da/Stereo extension.da）：左延时 1440 样本、右延时 120 样本，各自叠 mix */
    private class StereoExt(mix: Float) : Node() {
        private val size = 2048
        private val buf = FloatArray(size)
        private var w = 0
        private val m = mix.coerceIn(0f, 1f)
        override fun process(x: FloatArray, n: Int) {
            for (i in 0 until n) {
                val v = x[i]
                buf[w] = v
                val a = buf[((w - 1440) % size + size) % size]
                val b = buf[((w - 120) % size + size) % size]
                x[i] = v + m * 0.5f * (a + b)
                w++; if (w >= size) w = 0
            }
        }
    }

    /** HQ Integrator（16f28b7b，kx_drv/da/HQ Integrator.da）：out = x + Col·x[n−1]（Col = p0） */
    private class HqIntegrator(private val c: Float) : Node() {
        private var prev = 0f
        override fun process(x: FloatArray, n: Int) {
            for (i in 0 until n) { val v = x[i]; x[i] = v + c * prev; prev = v }
        }
    }

    /**
     * 3D Sound Gen（82ed3514，kxfx_pack/da_soundgen.cpp）：4 条 1920 采样(40ms)延迟线 + 反馈网络，
     * 系数取微码默认值 g_1=0.8、g_2=0.32、g_21=−0.32、g_22=0.897；单声道下左右对称，取左路输出。
     */
    private class SoundGen : Node() {
        private val len = 1920
        private val d1 = FloatArray(len); private val d2 = FloatArray(len)
        private val d3 = FloatArray(len); private val d4 = FloatArray(len)
        private var p = 0
        private var sl = 0f; private var sv = 0f
        override fun process(x: FloatArray, n: Int) {
            for (i in 0 until n) {
                val il = x[i]; val ir = x[i]
                val t1r = d1[p]; val t2r = d2[p]; val t3r = d3[p]; val t4r = d4[p]
                val slNew = t1r * 0.32f + t2r * 0.897f
                val srNew = t3r * 0.32f + t4r * 0.897f
                d1[p] = il + sv * 0.8f
                d3[p] = ir + sl * 0.8f
                d2[p] = t1r - t2r * 0.32f
                d4[p] = t3r - t4r * 0.32f
                sl = slNew; sv = srNew
                x[i] = slNew
                p++; if (p >= len) p = 0
            }
        }
    }

    /** 调音台4（c2ec13cf，kx_drv/da/ProFxMX4.da）：4 组立体声输入；p0..3=PBack, p4=MAIN, p5=REC, p6..9=Ch1..4 Rec（Q31） */
    private class Mx4Node(p: KxScript.Plugin) : PortNode {
        private val pback = FloatArray(4) { q31(p.param(it)) }
        private val mainG = q31(p.param(4))
        private val recG = q31(p.param(5))
        private val recCh = FloatArray(4) { q31(p.param(6 + it)) }
        override fun processPorts(ins: Map<Int, FloatArray>, n: Int): Map<Int, FloatArray> {
            val main = FloatArray(n); val rec = FloatArray(n)
            for (c in 0 until 4) {
                val l = ins[0x4000 + 2 * c]; val r = ins[0x4001 + 2 * c]
                if (l == null && r == null) continue
                for (i in 0 until n) {
                    val m = if (l != null && r != null) (l[i] + r[i]) * 0.5f else (l ?: r)!![i]
                    main[i] += m * pback[c]; rec[i] += m * recCh[c]
                }
            }
            for (i in 0 until n) { main[i] *= mainG; rec[i] *= recG }
            return mapOf(0x8000 to main, 0x8001 to main, 0x8002 to rec, 0x8003 to rec)
        }
    }

    /** HQ 4x2（44d5cf12，kx_drv/da/HQ 4x2.da）：4 组立体声输入 → 1 路输出；p0..3=Ch1..4 VOL, p4=MAIN（Q31） */
    private class Hq42Node(p: KxScript.Plugin) : PortNode {
        private val vol = FloatArray(4) { q31(p.param(it)) }
        private val mainG = q31(p.param(4))
        override fun processPorts(ins: Map<Int, FloatArray>, n: Int): Map<Int, FloatArray> {
            val out = FloatArray(n)
            for (c in 0 until 4) {
                val l = ins[0x4000 + 2 * c]; val r = ins[0x4001 + 2 * c]
                if (l == null && r == null) continue
                for (i in 0 until n) {
                    val m = if (l != null && r != null) (l[i] + r[i]) * 0.5f else (l ?: r)!![i]
                    out[i] += m * vol[c]
                }
            }
            for (i in 0 until n) out[i] *= mainG
            return mapOf(0x8000 to out, 0x8001 to out)
        }
    }

    /** Feedback Destroyer 1.2（d78d06ad，kx_drv/da/feedback12.da）：拿 .da 解释器跑原微码（默认参数 0.95/1.0/0.1 与 .kx 一致） */
    private inner class FbDestroyer : Node() {
        private val dsp: DaneDsp? = runCatching {
            val pr = DaneDsp.parse(FB_DESTROYER_DA, "FeedbackDestroyer") ?: return@runCatching null
            DaneDsp(sr).also { it.load(pr) }
        }.getOrNull()
        override fun process(x: FloatArray, n: Int) { dsp?.process(x, n) }
    }

    private val nodes: Map<Int, Node> = script.active.associate { it.id to buildNode(it) }
    private val portNodes: Map<Int, PortNode> = script.active.associate { pl ->
        pl.id to when (pl.type) {
            KxScript.Type.MX6 -> MxNode(pl, 6)
            KxScript.Type.MX8 -> MxNode(pl, 8)
            KxScript.Type.APSCOMPSC -> CompScNode(compScDynamics(pl), pl.param(6) != 0)
            KxScript.Type.MX4 -> Mx4Node(pl)
            KxScript.Type.HQ4X2 -> Hq42Node(pl)
            else -> MonoPort(buildNode(pl))
        }
    }
    private val chain: List<Node> = nodes.values.toList()
    /** 上一块各节点的输出（环路断环：环里回边取上一块的结果） */
    private var prevOut: Map<Int, Map<Int, FloatArray>> = emptyMap()

    /** APS Compressor+ 的压缩器实例（参数 0..5 同 APS Comp） */
    private fun compScDynamics(p: KxScript.Plugin): Dynamics = Dynamics(
        p.param(0).toFloat(), p.param(1).toFloat(), p.param(2).toFloat(), p.param(3).toFloat(),
        p.param(4).toFloat().coerceAtLeast(1f), p.param(5).toFloat(), false
    )

    private fun buildNode(p: KxScript.Plugin): Node = when (p.type) {
        KxScript.Type.EQ_HIGHPASS -> {
            // 源: kxfx_pack/EQ_Highpass.cpp set_param()
            val f = (20.0 * exp((ln(20000.0 / 20.0) / (20000.0 - 20.0)) * p.param(0).toDouble())).toFloat()
            val q = (p.param(1).coerceAtLeast(1) / 100.0).toFloat()
            val w = 2.0 * Math.PI * f / 48000.0
            val sn = sin(w).toFloat()
            val cs = cos(w).toFloat()
            val alpha = sn / (2f * q)
            val a0 = 1f + alpha
            Biquad(((1f + cs) / 2f) / a0, -(1f + cs) / a0, ((1f + cs) / 2f) / a0, -2f * cs / a0, (1f - alpha) / a0)
        }
        KxScript.Type.APSCOMP -> Dynamics(
            p.param(0).toFloat(), p.param(1).toFloat(), p.param(2).toFloat(), p.param(3).toFloat(),
            p.param(4).toFloat().coerceAtLeast(1f), p.param(5).toFloat(), false
        )
        KxScript.Type.APSCOMPSC -> compScDynamics(p)
        KxScript.Type.INFO -> Pass()
        KxScript.Type.FXBUS -> Routing()
        KxScript.Type.STEREO_EXT -> StereoExt(q31(p.param(0)))
        KxScript.Type.HQ_INTEGRATOR -> HqIntegrator(q31(p.param(0)))
        KxScript.Type.SOUNDGEN -> SoundGen()
        KxScript.Type.FEEDBACK_DESTROYER -> FbDestroyer()
        KxScript.Type.MX4 -> Pass()      // 由 Mx4Node（多端口）处理
        KxScript.Type.HQ4X2 -> Pass()    // 由 Hq42Node（多端口）处理
        KxScript.Type.APSEXP -> Dynamics(
            p.param(0).toFloat(), p.param(1).toFloat(), p.param(2).toFloat(), p.param(3).toFloat(),
            p.param(4).toFloat().coerceAtLeast(1f), p.param(5).toFloat(), true
        )
        KxScript.Type.GAINX -> {
            val v = p.param(0)
            if (v <= -120) Gain(0f) else Gain(10f.pow(v / 200f))
        }
        KxScript.Type.PITCH -> Pitch((p.param(0).coerceIn(0, 100)) / 100f, p.param(1).toFloat(), sr)
        KxScript.Type.TIMBRE -> Timbre(p.param(0).toFloat(), p.param(1).toFloat())
        KxScript.Type.EQP1 -> buildEqp1(p)
        KxScript.Type.EQP5 -> buildEqp5(p)
        KxScript.Type.NOISEGATE2TS -> NoiseGate2Ts(p.param(0), p.param(1), p.param(2), p.param(3), p.param(4))
        KxScript.Type.EXCITER -> Exciter(
            p.param(0).toFloat() / 2147483647f, p.param(1).toFloat() / 2147483647f, p.param(2).toFloat() / 2147483647f
        )
        KxScript.Type.APSFUZZ -> ApsFuzz(
            p.param(3).toFloat(), p.param(4).toFloat(), p.param(0).toFloat(), p.param(1).toFloat(), p.param(2).toFloat() * 0.1f
        )
        KxScript.Type.APSEXPPLUS -> Dynamics(
            p.param(0).toFloat(), p.param(1).toFloat(), p.param(2).toFloat(), p.param(3).toFloat(),
            p.param(4).toFloat().coerceAtLeast(1f), p.param(5).toFloat(), true
        )
        KxScript.Type.SPUTNIK -> Sputnik(
            p.param(0).toFloat() / 2147483647f, p.param(1).toFloat() / 2147483647f,
            p.param(2).toFloat() / 2147483647f, p.param(4).toFloat() / 2147483647f, sr
        )
        KxScript.Type.NOISEGATEST -> NoiseGateST(
            p.param(0) * 0.1f, p.param(1) * 0.1f, p.param(2).toFloat(), p.param(3).toFloat(), p.param(4).toFloat()
        )
        KxScript.Type.EQ_BANDPASS -> EqBandpass(p.param(0), p.param(1))
        KxScript.Type.EQG10 -> EqG10(p.param(0) != 0, p.param(1) != 0, IntArray(10) { p.param(2 + it) }, p.param(12))
        KxScript.Type.GAIN -> GainLin(p.param(0).toFloat() / 536870912f)
        KxScript.Type.AMP -> AmpGain(p.param(0) != 0, p.param(1), p.param(2))
        KxScript.Type.STMIX -> StMix(p.param(0), p.param(1))
        KxScript.Type.X4 -> X4()
        KxScript.Type.FLANGER -> Flanger(p.param(0).toFloat(), p.param(1).toFloat(), p.param(2).toFloat(), p.param(3).toFloat(), sr)
        KxScript.Type.CHORUS -> Chorus(p.param(0) / 2147483647f, p.param(1) / 2147483647f, p.param(2) / 2147483647f, p.param(3) / 2147483647f, sr)
        KxScript.Type.DELAYB -> DelayB(p.param(0) / 2147483647f, p.param(1) / 2147483647f, p.param(2) / 2147483647f, p.param(3) / 2147483647f, sr, p.param(4) / 2147483647f)
        KxScript.Type.DELAYA -> DelayA(p.param(0) / 2147483647f, p.param(1) / 2147483647f, p.param(2) / 2147483647f, p.param(3) / 2147483647f, sr)
        KxScript.Type.EFXREVERB -> EfxReverb(
            p.param(0).toFloat(), p.param(1).toFloat(), p.param(2).toFloat(), p.param(3).toFloat(),
            p.param(5), p.param(6), p.param(7), p.param(8), p.param(9).toFloat(), sr
        )
        KxScript.Type.AUTOWAH -> AutoWah(p.param(0).toFloat(), p.param(1).toFloat(), p.param(2).toFloat(), p.param(3).toFloat(), p.param(4).toFloat(), sr)
        KxScript.Type.MX6, KxScript.Type.MX8 -> Pass()   // 由 MxNode（多端口）处理
        KxScript.Type.HARMONICSGEN -> HarmonicsGen(run { val v = p.param(0) / 2147483647f; if (v <= 0f) 1f else v })
        KxScript.Type.DYNAMICA -> Dynamica(p)
        KxScript.Type.REVERB -> Rev2(p, sr)
        KxScript.Type.ADC -> Adc(p)
        KxScript.Type.SRC, KxScript.Type.K1LT, KxScript.Type.ASIO -> Routing()
        else -> {
            // 未知 GUID：assets/kx_drv/da 里有同 guid 的 .da → 用 DaneDsp 直接执行这段微码
            val da = if (p.type == KxScript.Type.UNKNOWN) daByGuid[p.guidOriginal.lowercase()] else null
            if (da != null) DaneDaNode(da) else Pass()
        }
    }

    /** 通用 .da 节点（未知 GUID → 按 guid 匹配到的 .da 原文 → DaneDsp 执行；参数用 .da 里的默认值） */
    private inner class DaneDaNode(text: String) : Node() {
        private val dsp: DaneDsp? = runCatching {
            val pr = DaneDsp.parse(text, "da") ?: return@runCatching null
            DaneDsp(sr).also { it.load(pr) }
        }.getOrNull()
        override fun process(x: FloatArray, n: Int) { dsp?.process(x, n) }
    }

    /** 端口 key：插件 id*0x10000 + 端口号（0x4000/0x8000 等） */
    private fun pkey(pid: Int, port: Int): Int = (pid shl 16) or (port and 0xFFFF)

    /**
     * 处理一块音频（原地）—— 按 .kx 的「端口连接图」逐节点求值：
     *   - 输入：conn_<this_port> = srcPgm 0x<srcPort>  → 本节点 this_port 取 src 的 srcPort 输出；
     *   - 多端口节点（MX6/MX8）一次拿到全部入端口、产出 4 条总线；
     *   - 没接线的输入源（SRC/ADC）首块给输入信号（MIC），后续给静音（防止重复叠加）；
     *   - 环路：回边取上一块的输出（prevOut），首块按 0 处理（避免拓扑死锁）。
     * 输出口取 K1LT 的 0x8000。
     */
    fun process(x: FloatArray, n: Int) {
        var ip = 0f
        for (i in 0 until n) { val a = if (x[i] < 0f) -x[i] else x[i]; if (a > ip) ip = a }
        val bak = FloatArray(n)
        System.arraycopy(x, 0, bak, 0, n)
        val outs = HashMap<Int, Map<Int, FloatArray>>()

        // 执行顺序：从 K1LT 反向 DFS（上游先算）；剩下没走到的节点按 order 补；环路里遇到的已访问节点跳过
        val order = script.order.filter { it in portNodes }
        val deps: Map<Int, List<Int>> = script.active.associate { pl ->
            pl.id to pl.conns.values.map { it.first }.filter { it in portNodes }.distinct()
        }
        val visit = HashSet<Int>()
        val seq = ArrayList<Int>()
        fun dfs(id: Int, stack: Set<Int>) {
            if (!visit.add(id)) return
            for (d in deps[id] ?: emptyList()) {
                if (d !in stack) dfs(d, stack + id)
            }
            seq.add(id)
        }
        val sinkIds = script.plugins.values.filter { it.type == KxScript.Type.K1LT }.map { it.id }.filter { it in portNodes }
        for (s in sinkIds) dfs(s, emptySet())
        for (id in order) dfs(id, emptySet())
        // 环里的节点如果在 seq 里排到了依赖它的节点之前也没关系：下面按 seq 逐节点取「已算好的输出/上一块输出/0」

        for (pid in seq) {
            val pn = portNodes[pid]!!
            val pl = script.plugins[pid]!!
            val ins = HashMap<Int, FloatArray>()
            for ((thisPort, ref) in pl.conns) {
                val (srcPgm, srcPort) = ref
                if (srcPgm == -1) {
                    // 接硬件输入/输出：不给数据（物理连线）
                    continue
                }
                val srcOut = outs[srcPgm] ?: prevOut[srcPgm]
                val buf = srcOut?.get(srcPort) ?: srcOut?.get(0x8000) ?: srcOut?.values?.firstOrNull()
                if (buf != null) ins[thisPort] = buf
            }
            // 没有任何输入连线的节点：只有 ADC（模拟麦克风输入）吃原始输入 x；
            // 其余（SRC 等声卡内部音源选择：系统音源/伴奏/FXBus，手机上没有这些物理输入）喂静音，
            // 否则它们会被当成原声直接进调音台主线 → 把没变声的干声漏出来。
            if (ins.isEmpty()) {
                val b = FloatArray(n)
                if (pl.type == KxScript.Type.ADC) System.arraycopy(x, 0, b, 0, n)
                ins[0x4000] = b
            }
            val got = runCatching { pn.processPorts(ins, n) }.getOrNull()
            if (got != null) outs[pid] = got
        }
        prevOut = outs

        // 输出：K1LT 的 0x8000
        val sink = sinkIds.firstOrNull { it in outs } ?: seq.lastOrNull { it in outs }
        val out = sink?.let { outs[it]?.get(0x8000) ?: outs[it]?.values?.firstOrNull() }
        if (out != null && out !== x) System.arraycopy(out, 0, x, 0, n)
        var op = 0f
        for (i in 0 until n) { val a = if (x[i] < 0f) -x[i] else x[i]; if (a > op) op = a }
        if (ip > 0.002f && op < ip * 0.02f) System.arraycopy(bak, 0, x, 0, n)
        else {
            for (i in 0 until n) {
                val v = x[i]
                if (v > 1f) x[i] = 1f else if (v < -1f) x[i] = -1f
            }
        }
    }

    /** 是否为空链（全直通） */
    val isEmpty: Boolean get() = chain.all { it is Pass }
}

private val FB_DESTROYER_DA: String by lazy { com.taocrypt.micmask.DaCrypt.decText64("RFgxna7Z3Vk3ebyCTYZ6R2pS7QH/i9FTyiK05ZFn2HUF6UKKR12z0BDcI8BMy191MxGj1g9j8S+XRnsX0wlR9jgcxkhO2SCdf0OmRKI+w1Sih1IynBdawUtgw5ireCn07F9X3egFGxJQsma/j9EBPl+Hs9M6hhfm3EiuanomgsLh0kEluKYajEQECR39zGq4O38e66cpBGZtghlRoI10Gr/LfaaPeQdfna+Eqe3GpkrJEWpA7/ZShya+bzsMKAprM6ODDPNWuEFn9pc1HGzJu8daw6tVueEgwcyT3wEf5ypfeuunzeRdSBa5+D3ZRJZGyyY7MqjpynJVkV7k7fJfJ+0NGDJ4XIdaBmM1HfH3bj5V0QPDL9cuROjvX6jdEK0T1Uz4xl7EAYfXm0W9rffNWJj7pn1MXjgeDuuEeuPHiR1RhkklD2HdtNEepa6GpEgn/nmKXghs47FvlzQLuhr95IENhXyd6Lb+6mUO1ay7GwewC9qxiM5/nsG0751cClBSGL8/nghnKxTqCeVmepDDJ6B4lfDEbmEQO7uXpfgjCXxEbIFEQg4fPjQK+DeGv5fvCR36h03PX3WlDiX+PBQX1wWyhBqzDmhzaeAquPtncfTTStI6mQ9fDy4YoCrF+RDRpJwbyw9IlulMfL6n5KOzburO4EsRHi3n/93z38Ts+Dd56jxL1DrSkyrvPY4FAwa7EFaAwJnBenfbbRSABLRsTIMah5eaQbpDeEJ9H4C51MtEOn5TVDYpANmDsa55yIAfX7PUbbjHEYay6hvSVojxBQ/hiQDMzftRFeBQd8fUy8JUVh7TtpsbsNJitT0vRYtcQQQVmJGAL9cahMZNjC/tlAbqN1D8Od2liwDBM26TiHb5qUQsNdLJeQ6/VktiBru/vapTk/S2DtPTSFa6gCUhEmmAUB+9BbNdKBb2mNvJnM5M2NpPe+xhDxqGblmclvEle7IdW4OsWR+ZiVs4sDUXYuvlRhHkHxx97tAnJD0VRJUkmb4xb/dtIVNPEJhj/D8x0LunLSvih2OFo9ejY957CKbppzKjaVrSSdSvtfMh2flYLTKWIIiMmkuC7YU32BxSgInM1IMri1Ne+Z+j90BWtka2YaZqMOUvvtVcy/FHj8vYK+xN2epxKASwZMq6vUecHKDM3JXzb2NrEMunwzqbQR4WWr1+us5nH/5ZiXZ/iMtIbhC26ENlYQJCjCLOzDJZR7kLZDYrXeD2mJna4Tc+wyAQAjoogNTXOqMUuTEUTszbxqop1IznKvn9kcVl2npYb/JIOAioejHUEdhimnhj1MKfiG44ZN7GCw1QgVAD6dQdjXJy6WMGfY50G96fzP8VDoBs0eutAzVKdedcT6GCmkBribe9ZwfzJVNkkkSx5mfgAW/lKG+kk0s9gBLCL3kqDyECjwqnV5jLyBvVEhNinbtJ81VqHVVmdBTFTaFg8iJDHBgFypwMC+KsDrra+KqX") }
