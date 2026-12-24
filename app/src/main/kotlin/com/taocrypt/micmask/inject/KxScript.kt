package com.taocrypt.micmask.inject

/**
 * KX（客所思/创新5.1 声卡驱动）.kx 脚本解析器。
 *
 * .kx 是 KX 驱动的明文 DSP 效果脚本，描述了一个由插件组成的信号流图：
 *   - [pgm_N] 段定义插件实例：guid（插件类型）、p0..pN（参数）、conn_4000..（连接）
 *   - 连接格式 conn_4000=N 0x8000 表示：本插件输出端口 4000 接到 pgm_N 的输入端口 0x8000
 *
 * 这里只做解析与结构化，不做 DSP 计算。DSP 由 [KxDsp] 引擎执行。
 */
object KxScript {

    /** 插件 GUID → 插件类型（按 kx-audio-driver 源码里的真实 GUID 对照：src/da_*.cpp） */
    enum class Type(val guid: String) {
        K1LT("fc2acf07-5b4b-4c80-a157-1e6fd59909b6"),
        HARMONICSGEN("251a33a7-412d-4ee4-a8b6-c6503c1bd23b"),
        GAINX("E063BF42-054C-4485-B11D-68BCA792AEA8"),
        TIMBRE("80100004-0ADF-11D6-BFBC-D4F706E10C52"),
        EQP1("8010000D-0ADF-11D7-BFBC-D4F706E10C52"),
        EQP5("8010000F-0ADF-11D7-BFBC-D4F706E10C52"),
        APSEXP("141a09a2-3d0b-11d6-a4c7-8fae6d701847"),
        APSCOMP("441a09a2-3d0b-11d6-a4c7-8fae6d701845"),
        PITCH("441a09a7-3d0b-11d6-a4c7-8fae6d701845"),
        SRC("6e302861-0df9-4b21-b91a-6631220da97d"),
        ADC("9a35a629-3467-4fbe-bab9-99fa62fc2a73"),
        MX6("f02fc662-a8b0-45fa-bde5-459c23549314"),
        EQ_HIGHPASS("b9c879c8-e95e-4463-a470-41348f475d59"),
        NOISEGATE2TS("7065d870-c198-4304-84ae-d9aecdbd857b"),
        ASIO("49b4ecb9-e43e-4789-9ee5-c68a970237e3"),
        DYNAMICA("7c0403d2-aa58-41e8-b977-8deff222844e"),
        // .kx 里出现过的其它插件（暂直通，先认出来）
        AMP("d7e58d27-eb7f-4cde-84fc-a4a238fc1025"),          // kxfx_pack da_amp (gainHQ)
        GAIN("79b68b0b-cd7e-4856-ba97-31189a6ae8e9"),          // kxfx_pack da_gain
        REVERB("80100009-0adf-11d6-bfbc-d4f706e10c52"),        // kxfx_ufx rev2 (Reverb R)
        DELAYB("bc7d0aa0-118a-11d8-b0d0-94d55a284910"),        // kxfxlib da_delay_b (Delay B)
        FLANGER("99651dbe-9d73-45f1-97e4-07c1a9459839"),       // kxfx_pack APS Flanger
        APSCOMPSC("a3dd55eb-490d-44da-9f8d-067fa18a1ea2"),     // kxfx_pack APS Compressor+ (sidechain)
        STMIX("34131ae6-3e2d-416f-acd9-7d1bf4e77860"),         // kxfx_pack da_stmix Stereo Mix + Gain
        X4("f0edcc1f-040b-4a94-990b-19dfb753a248"),             // kxfxlib da_x4 (×4)
        CHORUS("995d7333-2ca7-4c92-b636-3cf889c10f50"),         // kxfxlib da_chorus
        DELAYA("80100006-0999-11d6-bfbc-d4f706e10c52"),        // kxfxlib da_delay_a
        EFXREVERB("4b430233-0573-4ea4-8dff-a196ad09f906"),     // kxfx_efx_reverb EFX ReverbStation
        AUTOWAH("441a09a0-3d0b-11d6-a4c7-8fae6d701845"),       // kxfx_pack APS AutoWah
        MX8("1175058b-a0df-4960-bdfb-0d4d2b3fd750"),            // ProFx MX8（8 通道调音台，fxlib 同一个 mx6.da 结构）
        // 第二批：从 .kx 里抓到的其余 GUID（kx-audio-driver / kx_drv 里对上了）
        EXCITER("b6f810e8-3ce2-474d-94e4-94ba90f91b55"),        // kx_drv/da/Exciter.da（Simple Aural Exciter）
        APSFUZZ("0fc51a60-4cdc-11d6-a4c7-bc36166a1e45"),        // kxfx_pack apsfuzz（APS Fuzz）
        APSEXPPLUS("141a09a2-3d0b-11d6-a4c7-8fae6d701846"),     // kxfx_pack apsexp_plus（APS Expander +）
        SPUTNIK("84b75746-50a1-47df-b100-17ab91bd4606"),        // kxfx_pack da_Sputnik（Unusual vibrato）
        NOISEGATEST("825a404c-e821-4a69-8e55-a6b3dba6efef"),    // ProFx NoiseGateST（Stereo Noise Gate）
        EQ_BANDPASS("6dc235cf-4155-4885-b010-5a91ef76a249"),    // kxfx_pack EQ_Bandpass
        EQG10("80100005-0adf-11d6-bfbc-d4f706e10c52"),          // kxfx_ufx eqg10（10 段图形均衡）
        INFO("6189318b-be5c-4566-adbf-6afa80b8acf3"),            // Info：纯说明文字（无音频效果）
        FXBUS("2b8b7fa8-98b9-4f6e-81a0-400d3ba39c6f"),           // kxfxlib da_fxbus（FXBus 32 路总线，只做路由）
        STEREO_EXT("5c0d8a23-f93c-4e3c-93bf-f6026b95dbfa"),     // kx_drv/da/Stereo extension（立体声扩展）
        HQ_INTEGRATOR("16f28b7b-6748-4029-a640-fc3f8cfeaa72"),  // kx_drv/da/HQ Integrator
        MX4("c2ec13cf-36f9-41e8-b8b1-b4fe8b1ed3cd"),            // kx_drv/da/ProFxMX4（调音台4）
        SOUNDGEN("82ed3514-615a-4aac-aee0-0ddaefa024e1"),       // kxfx_pack/da_soundgen（3D Sound Gen）
        HQ4X2("44d5cf12-e043-40c1-aebb-1b04c9d4dac0"),          // kx_drv/da/HQ 4x2
        FEEDBACK_DESTROYER("d78d06ad-8c71-419b-8ff7-3c00b1b4860f"), // kx_drv/da/feedback12（Feedback Destroyer 1.2）
        UNKNOWN("");

        companion object {
            private val BY_GUID = values().associateBy { it.guid.lowercase() }
            fun of(guid: String): Type {
                val g = guid.lowercase()
                BY_GUID[g]?.let { return it }
                // EQ P1/P5 有两版 GUID（11D6 = 旧版 ufx 的，11D7 = 新版），都是同一插件
                return when (g) {
                    "8010000d-0adf-11d6-bfbc-d4f706e10c52" -> EQP1
                    "8010000f-0adf-11d6-bfbc-d4f706e10c52" -> EQP5
                    else -> UNKNOWN
                }
            }
        }
    }

    /** 一个插件实例 */
    data class Plugin(
        val id: Int,
        val type: Type,
        val params: IntArray,
        /** 输出端口 → (目标插件 id, 目标输入端口) */
        val conns: Map<Int, Pair<Int, Int>>,
        /** .kx 里原始 guid 字符串（UNKNOWN 时用来显示是什么） */
        val guidOriginal: String = "",
    ) {
        fun param(i: Int): Int = if (i in params.indices) params[i] else 0
    }

    /** 解析后的 KX 脚本 */
    data class Script(
        val plugins: Map<Int, Plugin>,
        /** 拓扑排序后的处理顺序（从输入到输出） */
        val order: List<Int>,
        /** 有对应 .da 微码的 guid（小写）：这些未知插件用 DaneDsp 直接跑 .da */
        val daGuids: Set<String> = emptySet(),
    ) {
        /** 这个插件不认识 GUID，但 assets/kx_drv/da 里有同 guid 的 .da（运行时由 DaneDsp 执行） */
        fun hasDa(p: Plugin): Boolean = p.type == Type.UNKNOWN && p.guidOriginal.lowercase() in daGuids
        val active: List<Plugin> get() = order.mapNotNull { plugins[it] }.filter { it.type != Type.UNKNOWN || hasDa(it) }
        fun withDa(guids: Set<String>): Script = copy(daGuids = guids.map { it.lowercase() }.toSet())
    }

    /** 解析 .kx 文本 */
    fun parse(text: String): Script {
        val plugins = LinkedHashMap<Int, Plugin>()
        val sections = text.split(Regex("\\r?\\n(?=\\[)"))
        var order = mutableListOf<Int>()

        for (sec in sections) {
            val m = Regex("\\[pgm_(\\d+)\\]").find(sec) ?: continue
            val id = m.groupValues[1].toInt()

            val guid = Regex("guid=([0-9a-fA-F-]+)").find(sec)?.groupValues?.get(1) ?: ""
            val type = Type.of(guid)

            // 参数 p0..pN（值是 0x 开头的十六进制，如 p1=0xfffffffb）
            val paramRe = Regex("p(\\d+)=(-?0[xX][0-9a-fA-F]+|-?[0-9a-fA-F]+)").findAll(sec)
            val maxIdx = paramRe.map { it.groupValues[1].toInt() }.maxOrNull() ?: -1
            val params = IntArray(if (maxIdx < 0) 0 else maxIdx + 1)
            paramRe.forEach { r ->
                val idx = r.groupValues[1].toInt()
                val s0 = r.groupValues[2]
                val neg = s0.startsWith("-")
                val v = s0.trimStart('-').removePrefix("0x").removePrefix("0X")
                val raw = v.toLong(16).toInt()
                params[idx] = if (neg) -raw else raw
            }

            // 连接 conn_4000=N 0x8000
            val conns = LinkedHashMap<Int, Pair<Int, Int>>()
            Regex("conn_([0-9a-fA-F]+)=(\\d+)\\s+0x([0-9a-fA-F]+)").findAll(sec).forEach { r ->
                val port = r.groupValues[1].toInt(16)
                val target = r.groupValues[2].toInt()
                val inPort = r.groupValues[3].toInt(16)
                conns[port] = target to inPort
            }

            plugins[id] = Plugin(id, type, params, conns, guid)
            order.add(id)
        }

        // 拓扑排序：从 INPPUT 开始 BFS
        order = topoSort(plugins).toMutableList()
        return Script(plugins, order)
    }

    /**
     * 连接语义（kxapi.h kxconnections）：conn_<this_num>=<pgm_id> 0x<num>
     *   本插件的输入寄存器 this_num ← 源插件 pgm_id 的输出寄存器 num
     * 所以「pgm_id 要先于本插件处理」。按有向图（源 → 汇）拓扑排序，环/孤立的最后追加。
     */
    private fun topoSort(plugins: Map<Int, Plugin>): List<Int> {
        val indeg = HashMap<Int, Int>()
        val out = HashMap<Int, ArrayList<Int>>()
        for (p in plugins.values) {
            if (!indeg.containsKey(p.id)) indeg[p.id] = 0
            for ((_, v) in p.conns) {
                val src = v.first
                if (src == p.id || !plugins.containsKey(src)) continue
                indeg[p.id] = (indeg[p.id] ?: 0) + 1
                out.getOrPut(src) { ArrayList() }.add(p.id)
            }
        }
        val queue = ArrayDeque<Int>()
        plugins.keys.filter { (indeg[it] ?: 0) == 0 }.sorted().forEach { queue.add(it) }
        val result = ArrayList<Int>()
        val visited = HashSet<Int>()
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (!visited.add(cur)) continue
            result.add(cur)
            for (t in out[cur] ?: emptyList()) {
                val d = (indeg[t] ?: 1) - 1
                indeg[t] = d
                if (d <= 0) queue.add(t)
            }
        }
        plugins.keys.filter { it !in visited }.sorted().forEach { result.add(it) }
        return result
    }

    /**
     * 已认出、但还没做 DSP（直通）的其它 GUID（从 kx-audio-driver 源码名对应的）。
     * 它们不再算「不认识」；弹窗里归到「认识但还没实现（直通）」。
     */
    val ALIAS_NAME: Map<String, String> = mapOf(
        "4b430233-0573-4ea4-8dff-a196ad09f906" to "混响(EFX ReverbStation)",
        "6189318b-be5c-4566-adbf-6afa80b8acf3" to "Info(无效果)",
        "2b8b7fa8-98b9-4f6e-81a0-400d3ba39c6f" to "总线(FXBus)",
        "34131ae6-3e2d-416f-acd9-7d1bf4e77860" to "立体声混合(Stereo Mix)",
        "b7480492-9a02-4b5a-9b9f-c3339db9ed9e" to "kxm210 VCO",
        "fcda57ed-63e1-42ac-a4e7-37f2a6571f6d" to "kxm400 ADSR",
        "f0edcc1f-040b-4a94-990b-19dfb753a248" to "x4 增益",
        "20eb582e-dae6-4ba3-920f-558669eef931" to "kxm600 VCA",
        "005b7557-4136-424e-bfc5-f1ab428c7322" to "kxm120 键盘",
        "e8d8bb0e-05d1-42c3-9d94-764f3cc7cc3d" to "kxm700 LFO",
        "1db3a172-2a7c-4670-a935-41c8cc68e5fc" to "kxm500 Moog低通",
        "7d40a4ff-38a9-4df1-ab35-97f0817b9c4c" to "kxm220 噪声源",
        "4bfd4d33-ce27-43e1-ad76-57781caebf71" to "kxm300 4通道混合",
        "24dac7b1-ca6c-4cf4-b0d8-68c98360aba4" to "kxm900 unison",
        "bac982f3-c431-4e74-9345-c9c5a320fec4" to "kxm330 2通道混合",
        "ba3eb715-c31b-4910-93b8-e8f0f832fcf6" to "kxm510 状态变量滤波",
        "43808ddf-0283-44b0-b45f-a15ffdda8293" to "microdelay[x]",
        "995d7333-2ca7-4c92-b636-3cf889c10f50" to "合唱(Chorus)",
        "80100006-0999-11d6-bfbc-d4f706e10c52" to "延迟(Delay A)",
        "441a09a8-3d0b-11d6-a4c7-8fae6d701845" to "APS Everb 混响",
        "4016dea0-8e53-11d8-bad1-c15710887410" to "Booble Gum",
        "82ed3514-615a-4aac-aee0-0ddaefa024e1" to "3D Sound Gen",
        "e4c6b77f-ee7a-4df0-92ea-cac787dd223c" to "b2b",
        "441a09a0-3d0b-11d6-a4c7-8fae6d701845" to "APS AutoWah",
        "c27ce4a1-2717-48c1-af56-e6c0737b3361" to "UFX t",
        "5c0d8a23-f93c-4e3c-93bf-f6026b95dbfa" to "立体声扩展(Stereo extension)",
        "c2ec13cf-36f9-41e8-b8b1-b4fe8b1ed3cd" to "调音台4(MX4)",
        "44d5cf12-e043-40c1-aebb-1b04c9d4dac0" to "HQ 4x2",
        "5b2b541c-2b42-4e74-9297-5688a124172f" to "HQ 6x2",
        "96b2359f-c539-4072-bb8f-7d2d7f9d849d" to "kx 未知插件(96b2359f)",
        "9812dce7-5738-48aa-b700-927caec84053" to "kx 未知插件(9812dce7)",
        "32a03c8a-5c04-487e-9cc4-e8c5a25f0ef4" to "kx 未知插件(32a03c8a)",
        "7013b431-afe1-40b3-aa3f-b49ab0877fbe" to "kx 未知插件(7013b431)",
        "6b74d1e4-f8b0-4c40-b867-c82bf42ab8c5" to "kx 未知插件(6b74d1e4)",
        "dd2f9fda-75db-44a2-8da2-6b183d421bb1" to "xsumm 求和",
        "d78d06ad-8c71-419b-8ff7-3c00b1b4860f" to "kx 未知插件(d78d06ad)",
        "d54d398d-a8df-4ec0-8c64-e706e0a1c466" to "kx 未知插件(d54d398d)",
        "cb8abf40-a6b2-417f-aaa5-3402466e40e8" to "Peak 峰值表",
        "af5be2bc-1d4f-4b9c-8606-4a670e30497c" to "kx 未知插件(af5be2bc)",
        "aa81bfd5-5400-47c0-bfca-cf0dc5ae41a6" to "kx 未知插件(aa81bfd5)",
        "a539e24a-4f08-46b6-9d86-70b81401ebcf" to "kx 未知插件(a539e24a)",
        "89b8f385-1c9e-46cb-9b6f-7bcd6e913917" to "CLEAX4Reverb",
        "85e09152-d489-4dee-8d60-6a509dc70901" to "p16v 输出",
        "79a62c31-0d1b-46b4-8700-a3ff13b3c2c1" to "kxm820 环形调制",
        "631d8de5-11bc-4c3d-a0d2-f079977fd184" to "prolog",
        "358a7157-e550-409e-89c7-b5c2c3a707e1" to "kxm170 乘法器",
        "313149fa-24fb-4f08-9c22-eb38b651ba58" to "xrouting 路由",
        "2c150c53-53f5-4115-ad20-6e524bb90c0a" to "kxm560 高通",
        "16f28b7b-6748-4029-a640-fc3f8cfeaa72" to "kx 未知插件(16f28b7b)",
        "0c37979a-ac18-4898-900d-5c6d33557421" to "Surrounder+",
        "02522ae9-a39e-4548-b2d8-9623364767cc" to "kx 未知插件(02522ae9)",
        "f001167c-6784-4178-bd1b-737e91f8e855" to "kxm910 相位器",
        "fa7c5e74-1b53-4ac3-b54f-93559e0018bf" to "FXMix2 混合",
        "5b2b541c-2b42-4e74-9297-5688a124172f" to "HQ 6x2",
        "c3cbd3ac-b3bc-4022-b18d-5b157b305838" to "Dolby Pro-Logic 解码",
    )

    fun aliasName(guid: String): String? = ALIAS_NAME[guid.lowercase()]

    /** 插件类型的中文名（弹窗显示用） */
    fun typeLabel(t: Type): String = when (t) {
        Type.K1LT -> "输出(K1LT)"; Type.HARMONICSGEN -> "泛音生成(HarmonicsGen)"; Type.GAINX -> "增益(GainX)"
        Type.TIMBRE -> "音色(Timbre)"; Type.EQP1 -> "单段均衡(EQ P1)"; Type.EQP5 -> "五段均衡(EQ P5)"
        Type.APSEXP -> "扩展器(APS Expander)"; Type.APSCOMP -> "压缩器(APS Comp)"; Type.PITCH -> "变调(Pitch)"
        Type.SRC -> "输入源选择(SRC)"; Type.ADC -> "输入(ADC)"; Type.MX6 -> "调音台(MX6)"
        Type.EQ_HIGHPASS -> "高通(EQ Highpass)"; Type.NOISEGATE2TS -> "噪声门(NoiseGate2Ts)"
        Type.ASIO -> "ASIO"; Type.DYNAMICA -> "动态处理(Dynamica)"
        Type.AMP -> "放大(AMP)"; Type.GAIN -> "增益(Gain)"; Type.REVERB -> "混响(Reverb)"
        Type.DELAYB -> "延迟(Delay B)"; Type.FLANGER -> "镶边(APS Flanger)"
        Type.APSCOMPSC -> "压缩器+(APS Comp+)"; Type.EXCITER -> "激励器(Exciter)"
        Type.APSFUZZ -> "失真(APS Fuzz)"; Type.APSEXPPLUS -> "扩展器+(APS Expander+)"
        Type.SPUTNIK -> "颤音(Sputnik)"; Type.NOISEGATEST -> "立体声噪声门(NoiseGateST)"
        Type.EQ_BANDPASS -> "带通(EQ Bandpass)"; Type.EQG10 -> "10段均衡(EQ G10)"
        Type.STMIX -> "立体声混合(StMix)"; Type.X4 -> "4倍放大(x4)"; Type.CHORUS -> "合唱(Chorus)"
        Type.MX8 -> "调音台8(MX8)"
        Type.DELAYA -> "延迟(Delay A)"; Type.EFXREVERB -> "混响(EFX Reverb)"; Type.AUTOWAH -> "自动哇音(AutoWah)"
        Type.INFO -> "信息(Info 无效果)"; Type.FXBUS -> "总线(FXBus)"
        Type.STEREO_EXT -> "立体声扩展(Stereo extension)"; Type.HQ_INTEGRATOR -> "HQ Integrator"
        Type.MX4 -> "调音台4(MX4)"; Type.SOUNDGEN -> "3D Sound Gen"; Type.HQ4X2 -> "HQ 4x2"
        Type.FEEDBACK_DESTROYER -> "反馈消除(Feedback Destroyer)"
        Type.UNKNOWN -> "未知插件"
    }

    /** 从文件读取并解析 .kx */
    fun loadFromFile(path: String): Script? =
        runCatching { java.io.File(path).readText(Charsets.UTF_8) }
            .getOrNull()?.let { parse(it) }
}
