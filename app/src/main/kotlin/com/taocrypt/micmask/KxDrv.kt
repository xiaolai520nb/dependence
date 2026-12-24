package com.taocrypt.micmask

import android.content.Context

/**
 * kx_drv（凯撒 Kx插件/kx_drv）全量内容目录。
 *
 * App 的 assets/kx_drv 原样打包了 kx_drv 的 129 个文件（一个都没漏）：
 *   - 18 个 .kxl 插件库：ProFx.kxl / 3552调音台2.kxl / 11插件.kxl / ufx.kxl / kxfxpack.kxl /
 *     kxfxlib.kxl / kxfxadc.kxl / kxfxrouter.kxl / kxfxmixy42.kxl / kxfxmixy82.kxl /
 *     kxdynamica.kxl / kxfxloudness.kxl / kxefxreverb.kxl / kxefxtube.kxl / kxefx.kxl / kxm120.kxl /
 *     asynth.kxl / drumsynth.kxl / organ.kxl
 *   - 3 个 .kxs 皮肤：kxskin.kxs / kxTimeBalanceV2A.kxs / kxTimeBalanceV2B.kxs
 *   - 8 个 .dll：kxapi.dll / kxefx.dll / kxgui.dll / kXi.dll / kXSFi.dll / sfman32.dll / ufxrc.dll / cmax20.dll
 *   - kxmixer.exe
 *   - 98 个 .da 微码（da/ 子目录）
 *
 * 这里是 ProFx 12 个插件的插件表 + 参数（寄存器）表（读自 3552调音台2.kxl / 11插件.kxl / ProFx.kxl 的字符串表），
 * 以及 .da 微码寄存器表（control / static / const / temp / input / output / idelay / xdelay）的解析。
 */
object KxDrv {
    const val DIR = "kx_drv"
    const val DA_DIR = "kx_drv/da"

    /** ProFx 插件（.kxl 里的 12 个），params = 该插件窗口上的全部寄存器/参数名 */
    data class ProFxPlugin(val id: String, val guid: String, val title: String, val desc: String, val params: List<String>)

    val PROFX: List<ProFxPlugin> = listOf(
        ProFxPlugin("kxlt", "fc2acf07-5b4b-4c80-a157-1e6fd59909b6", "kxlt · Epilog Lite 输出选择器",
            "'Epilog Lite' v2.0 Output Selector (No ASIO)",
            listOf(
                "Digital Output Only",
                "Output pair %d（每对输出可选）",
                "输出选项: Headphones Out / Analog Front Out / SPDIF Out·Digital Front / Digital Center/LFE Out / Rear Out / Analog Center/LFE / Digital Rear / Side Out (I2S 2) / WinMM Recording",
                "输出选项 K2LT: AC97 Line / AC97 CD / AC97 Aux / AC97 Mic / AC97 Left Line·Right Mic / AC97 CD+UDA Line / AC97 Left Mic·Right Aux+UDA Line / AC97 Left Line·Right Mic+UDA Aux",
                "输出模式: kX Standard / Digital First / Analog First",
                "k1lt / k2lt（输出选择寄存器）",
            )),
        ProFxPlugin("ADC", "9a35a629-3467-4fbe-bab9-99fa62fc2a73", "ADC · AC97 Analog Inputs",
            "AC97 Analog Inputs (UDA on 10k2 only) v3.0",
            listOf(
                "Enable UDA codec", "+20dB Mic boost", "Enable LineIn", "Enable Mic", "Enable Aux", "Enable CD",
                "Line In Gain", "Mic Gain", "Aux Gain", "CD Gain",
                "Right Rec Source", "Left Rec Source", "Gang Rec Source", "Enable Rec Source",
                "Right Rec Gain", "Left Rec Gain",
                "Rec Source 选项: MoMix / StMix / Line / Aux / Vid / CD / Mic",
            )),
        ProFxPlugin("MX6", "f02fc662-a8b0-45fa-bde5-459c23549314", "MX6 · General Purpose Mixer",
            "General Purpose Mixer v2.0（6 通道调音台）",
            listOf(
                "Main Volume", "Recording Level", "Pre Fader Rec", "Swap Main/Record",
                "Enable", "Main", "Record",
                "Send 1 Ch 1..6", "Send 2 Ch 1..6", "Volume Ch 1..6",
            )),
        ProFxPlugin("Src", "6e302861-0df9-4b21-b91a-6631220da97d", "Src · Source Selector",
            "Source Selector v3.0 (No AC97. Use with ADC plugin!)",
            listOf(
                "Signal Source",
                "选项: A1/A2 | D1 | D2 | A3/A4 | AC97.2 / Line2 | Aux2 / Line3 | FXBus %d/%d | Aux2 In | Unknown 10k1 In | Line2/Mic2 In | Coaxial/Optical SPDIF In | ZVideo I2S In | CD SPDIF In",
            )),
        ProFxPlugin("MX8", "1175058b-a0df-4960-bdfb-0d4d2b3fd750", "MX8 · 8 Chn Mixer",
            "8 Chn. General Purpose Mixer v2.0（8 通道调音台）",
            listOf("Main Volume", "Recording Level", "Pre Fader Rec", "Swap Main/Record", "Enable", "Main", "Record",
                "Send 1 Ch 1..8", "Send 2 Ch 1..8", "Volume Ch 1..8")),
        ProFxPlugin("NoiseGate", "bb4e4095-a4a6-4b8a-a03f-66c4aa1b0cb0", "NoiseGate · 噪声门",
            "Noise Gate",
            listOf("ON Threshold(dB)", "OFF Delta(dB)", "Hold Time(sec)", "Attack(sec)", "Release(sec)")),
        ProFxPlugin("NoiseGateST", "825a404c-e821-4a69-8e55-a6b3dba6efef", "NoiseGateST · 立体声噪声门",
            "Stereo Noise Gate",
            listOf("ON Threshold(dB)", "OFF Delta(dB)", "Hold Time(sec)", "Attack(sec)", "Release(sec)")),
        ProFxPlugin("ASIO", "49b4ecb9-e43e-4789-9ee5-c68a970237e3", "ASIO · ASIO Recording Inputs",
            "ASIO Recording Inputs v1.1",
            listOf("asio0 .. asio15（16 路 ASIO 录音输入）", "ASIO5.1")),
        ProFxPlugin("Peak", "a8dfc119-04d8-42b2-be34-74996f9e979c", "Peak · Tiny peak meter",
            "Tiny peak meter（峰值表，无参数）",
            listOf("peakl", "peakr")),
        ProFxPlugin("Peak4", "eb100f07-d2b5-4d2c-bae7-6862c42af3e7", "Peak4 · 8 Chn Peak Meter Bridge",
            "8 Chn. Peak Meter Bridge", listOf("8 通道峰值表（peakl / peakr / peak2l / peak2r ...）")),
        ProFxPlugin("Peak6", "28cf63be-bc47-4fe4-9979-63b5eb4facd6", "Peak6 · 12 Chn Peak Meter Bridge",
            "12 Chn. Peak Meter Bridge", listOf("12 通道峰值表")),
        ProFxPlugin("Peak8", "7f2818b0-e411-46fa-bef7-8ac76005ad04", "Peak8 · 16 Chn Peak Meter Bridge",
            "16 Chn. Peak Meter Bridge", listOf("16 通道峰值表")),
    )

    /** 其余 .kxl 插件库（名字 → 文件） */
    val OTHER_KXL: List<Pair<String, String>> = listOf(
        "ufx" to "ufx.kxl", "kxfxpack" to "kxfxpack.kxl", "kxfxlib" to "kxfxlib.kxl",
        "kxfxadc" to "kxfxadc.kxl", "kxfxrouter" to "kxfxrouter.kxl",
        "kxfxmixy42" to "kxfxmixy42.kxl", "kxfxmixy82" to "kxfxmixy82.kxl",
        "kxdynamica" to "kxdynamica.kxl", "kxfxloudness" to "kxfxloudness.kxl",
        "kxefxreverb" to "kxefxreverb.kxl", "kxefxtube" to "kxefxtube.kxl",
        "kxm120" to "kxm120.kxl", "asynth" to "asynth.kxl", "drumsynth" to "drumsynth.kxl", "organ" to "organ.kxl",
        "ProFx(3552调音台2/11插件 同款)" to "3552调音台2.kxl", "11插件" to "11插件.kxl", "ProFx" to "ProFx.kxl",
    )

    /** .da 微码里的寄存器行 */
    data class DaReg(val kind: String, val name: String, val init: String, val note: String)

    /** assets/kx_drv/da 下 98 个 .da 文件名（sorted） */
    fun daFiles(ctx: Context): List<String> =
        runCatching { ctx.assets.list(DA_DIR)?.filter { it.endsWith(".da", true) }?.sorted().orEmpty() }.getOrDefault(emptyList())

    /** 读某个 .da 的原文 */
    fun daText(ctx: Context, name: String): String =
        runCatching { DaCrypt.decText(ctx.assets.open("$DA_DIR/$name").use { it.readBytes() }) }.getOrDefault("")

    /** assets/kx_drv 根目录文件列表 */
    fun rootFiles(ctx: Context): List<String> =
        runCatching { ctx.assets.list(DIR)?.sorted().orEmpty() }.getOrDefault(emptyList())

    /**
     * 解析 .da 里的寄存器表：
     *   control xxx[=init];   static xxx[=init];   const xxx[=init];
     *   temp a,b;  input in0;  output out0;  idelay write itr800d at 0x0;  xdelay read buf at 300
     * 一份声明里可以有逗号分隔的多个名字（init 跟随在带 = 的那个名字上，如 "xsin, xcos=0.5, t1"）。
     */
    fun daRegisters(text: String): List<DaReg> {
        val out = ArrayList<DaReg>()
        for (raw in text.split('\n')) {
            val s = raw.trim()
            if (s.isEmpty()) continue
            val semi = s.indexOf(';')
            val stmt = (if (semi >= 0) s.substring(0, semi) else s).trim()
            val note = (if (semi >= 0) s.substring(semi + 1) else "").trim().trimStart('/').trim()
            if (stmt.isEmpty()) continue
            val toks = stmt.split(Regex("\\s+"))
            val head = toks[0].lowercase()
            when (head) {
                "control", "static", "const", "temp", "input", "output" -> {
                    val rest = stmt.substring(toks[0].length).trim()
                    for (part in rest.split(',')) {
                        val p = part.trim()
                        if (p.isEmpty()) continue
                        val eq = p.indexOf('=')
                        val nm = (if (eq >= 0) p.substring(0, eq) else p).trim().split(Regex("\\s+")).firstOrNull().orEmpty()
                        val iv = if (eq >= 0) p.substring(eq + 1).trim() else ""
                        if (nm.isNotEmpty()) out.add(DaReg(head, nm, iv, note))
                    }
                }
                "idelay", "xdelay" -> {
                    // idelay write/read name at N
                    if (toks.size >= 4) out.add(DaReg(head, toks[2], toks.last(), note))
                }
            }
        }
        return out
    }

    /** assets/kx_drv/da 里每个 .da 自带的 guid（小写）→ .da 原文（第一次用时读一遍，缓存） */
    @Volatile private var daGuidCache: Map<String, String>? = null
    fun daByGuid(ctx: Context): Map<String, String> {
        daGuidCache?.let { if (it.isNotEmpty()) return it }
        val out = HashMap<String, String>()
        for (f in daFiles(ctx)) {
            val t = daText(ctx, f)
            val g = Regex("guid\\s*\"([0-9a-fA-F-]+)\"").find(t)?.groupValues?.get(1)?.lowercase() ?: continue
            if (g.isNotEmpty() && !out.containsKey(g)) out[g] = t
        }
        daGuidCache = out
        return out
    }

    /** 这条 .kx 里出现的未知 GUID → 匹配到的 .da 原文（只送需要的那些，经 Parcel 交注入进程） */
    fun daForKx(ctx: Context, kxText: String): Map<String, String> {
        if (kxText.isEmpty()) return emptyMap()
        val all = daByGuid(ctx)
        if (all.isEmpty()) return emptyMap()
        val want = Regex("guid=([0-9a-fA-F-]+)").findAll(kxText).map { it.groupValues[1].lowercase() }.toSet()
        val m = HashMap<String, String>()
        for (g in want) {
            if (com.taocrypt.micmask.inject.KxScript.Type.of(g) != com.taocrypt.micmask.inject.KxScript.Type.UNKNOWN) continue
            all[g]?.let { m[g] = it }
        }
        return m
    }
}
