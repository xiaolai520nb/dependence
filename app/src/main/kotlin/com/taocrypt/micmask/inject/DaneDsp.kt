package com.taocrypt.micmask.inject

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * Dane（.da）微码解释器 —— kX 驱动 / EMU10K1(10k1·10k2) 的 Dane 源码直接执行。
 *
 * 语法/语义对照 kX Audio Driver 的 Dane 编译器：
 *   kxapi/parser.cpp、kxapi/gendic.cpp、kxapi/danestd.cpp、h/dane/langdef.h、h/dane/parser.h、
 *   h/interface/dspnames.h（opcode 表）、www/help/dane.htm（skip 条件码）
 *
 * 支持：input / output / static / control / const / temp / idelay / xdelay / intr
 * 指令：macs macsn macw macwn macints macintw acc3 macmv andxor tstneg limit limitn(limitl)
 *       log exp interp skip
 * 数值：0x 十六进制、i(整数) s(秒) ms(毫秒) fs(分数采样) db(kX musical 分贝)、小数→Q31 定点
 *
 * 一个 .da 充当一个插件：input[0] → 指令流 → output[0]（单声道 48k，-1..1）。
 * 延时线：idelay/xdelay 以 "at N" 作为相对写指针的回溯距离（N 采样前）；
 *         &reg 地址寄存器（动态读地址）按绝对下标处理。
 * 已知近似：LOG/EXP 用 ln/exp 近似；skip 条件码按 dane.htm 的常用位表实现。
 */
class DaneDsp(private val sr: Int = 48000) {

    class Ins(val op: Int, val r: Int, val a: Int, val x: Int, val y: Int,
              val rAddr: Boolean = false, val aAddr: Boolean = false,
              val xAddr: Boolean = false, val yAddr: Boolean = false)

    class Prog(
        val name: String,
        val gprNames: Array<String>,
        val gprInit: IntArray,
        val gprKind: IntArray,     // 0=temp 1=static 2=control 3=input 4=output 5=idelay 6=xdelay
        val code: List<Ins>,
        val inSlots: IntArray,
        val outSlots: IntArray,
        val delayAt: IntArray,     // 每个槽位的 "at N"（仅 5/6 有效）
        val itramSize: Int,
        val xtramSize: Int,
    )

    companion object {
        const val MACS = 0; const val MACSN = 1; const val MACW = 2; const val MACWN = 3
        const val MACINTS = 4; const val MACINTW = 5; const val ACC3 = 6; const val MACMV = 7
        const val ANDXOR = 8; const val TSTNEG = 9; const val LIMIT = 10; const val LIMITN = 11
        const val LOG = 12; const val EXP = 13; const val INTERP = 14; const val SKIP = 15

        private val OPNAMES = arrayOf("macs","macsn","macw","macwn","macints","macintw","acc3","macmv",
            "andxor","tstneg","limit","limitn","log","exp","interp","skip")
        // kX 的 OPVALFMT_DT：每行 4 个操作数（R,A,X,Y）的数字解析格式
        //   0=_32UNK（默认：|v|<=1 当分数、否则整数）  1=_32INT 强制整数  2=_32REAL 强制分数
        private val OPFMT = arrayOf(
            intArrayOf(1,0,2,2), intArrayOf(1,0,2,2), intArrayOf(1,0,2,2), intArrayOf(1,0,2,2), // macs macsn macw macwn
            intArrayOf(1,0,0,1), intArrayOf(1,0,0,1),                                            // macints macintw
            intArrayOf(1,2,2,2), intArrayOf(1,0,2,2),                                            // acc3 macmv
            intArrayOf(1,1,1,1), intArrayOf(1,2,2,2), intArrayOf(1,2,2,2), intArrayOf(1,2,2,2),   // andxor tstneg limit limitn
            intArrayOf(1,0,1,0), intArrayOf(1,0,1,0), intArrayOf(1,0,2,0), intArrayOf(1,0,0,1),   // log exp interp skip
        )

        fun parse(text: String, nameHint: String = ""): Prog? = Parser(text, nameHint).run()
    }

    // =====================================================================
    // 解析器
    // =====================================================================
    private class Parser(val src: String, val nameHint: String) {
        var pos = 0
        val sym = HashMap<String, Int>()
        val gprName = ArrayList<String>()
        val gprInit = ArrayList<Int>()
        val gprKind = ArrayList<Int>()
        val delayAt = ArrayList<Int>()
        val code = ArrayList<Ins>()
        val inputs = ArrayList<Int>()
        val outputs = ArrayList<Int>()
        var itramSize = 0
        var xtramSize = 0
        var name = ""

        /** forceInt=true 时按整数解析（itramsize / xtramsize / idelay at N 这些字段 kX 用 _32INT） */
        fun parseNum(s0: String, forceInt: Boolean = false): Int {
            var s = s0.trim()
            if (s.isEmpty()) return 0
            if (s.startsWith("0x", true) || s.startsWith("0X")) {
                var t = s.substring(2)
                if (t.endsWith("i", true)) t = t.dropLast(1)
                return runCatching { java.lang.Long.parseLong(t, 16).toInt() }.getOrDefault(0)
            }
            var t = s
            var suf = ""
            val m = Regex("^([-+]?[0-9]*\\.?[0-9]+)([a-zA-Z]*)$").find(t)
            if (m != null) { t = m.groupValues[1]; suf = m.groupValues[2].lowercase() }
            val d0 = t.toDoubleOrNull() ?: return 0
            var d = d0
            when (suf) {
                "i" -> return d.toInt()
                "s" -> { d *= 48000.0; return d.toInt() }
                "ms" -> { d *= 48.0; return d.toInt() }
                "fs" -> { d *= 4096.0; return d.toInt() }
                "db" -> { d = Math.pow(10.0, d * (if (abs(d) < 20) .050171665943997 else .05)) }
            }
            if (!forceInt && abs(d) <= 1.0) {
                var q = (d * 2147483647.0).toLong()
                if (d < 0) q -= 1
                return q.toInt()
            }
            return (d + Math.signum(d) * 0.5).toInt()
        }

        /** _32REAL：强制按 Q31 分数解析（|v|>1 会被饱和到 ±1，与 kX _strtodspword 一致） */
        fun parseReal(s0: String): Int {
            var s = s0.trim()
            if (s.isEmpty()) return 0
            if (s.startsWith("0x", true) || s.startsWith("0X")) return parseNum(s, true)
            var t = s
            var suf = ""
            val m = Regex("^([-+]?[0-9]*\\.?[0-9]+)([a-zA-Z]*)$").find(t)
            if (m != null) { t = m.groupValues[1]; suf = m.groupValues[2].lowercase() }
            val d0 = t.toDoubleOrNull() ?: return 0
            var d = d0
            when (suf) {
                "i" -> return d.toInt()
                "s" -> return (d * 48000.0).toInt()
                "ms" -> return (d * 48.0).toInt()
                "fs" -> return (d * 4096.0).toInt()
            }
            if (abs(d) > 1.0) d = Math.signum(d)
            var q = (d * 2147483647.0).toLong()
            if (d < 0) q -= 1
            return q.toInt()
        }

        fun newSlot(nm: String, kind: Int, init: Int, at: Int = 0): Int {
            val i = gprName.size
            gprName.add(nm); gprKind.add(kind); gprInit.add(init); delayAt.add(at)
            sym[nm.lowercase()] = i          // kX 符号查找不区分大小写（imregbyname 用 stricmp）
            return i
        }

        fun readString(s: String): String? {
            val a = s.indexOf('"'); if (a < 0) return null
            val b = s.indexOf('"', a + 1); if (b < 0) return null
            return s.substring(a + 1, b)
        }

        fun run(): Prog? {
            val lines = src.replace("\r", "").split("\n")
            for (raw in lines) {
                val line = stripComment(raw).trim()
                if (line.isEmpty()) continue
                val toks = line.split(Regex("\\s+"))
                val head = toks[0].lowercase()
                if (head == "end") break

                when (head) {
                    "name" -> name = readString(line) ?: ""
                    "copyright", "engine", "created", "comment", "guid" -> {}
                    "itramsize" -> itramSize = parseNum(toks.getOrElse(1) { "0" }, true)
                    "xtramsize" -> xtramSize = parseNum(toks.getOrElse(1) { "0" }, true)
                    "input" -> {
                        line.substring(5).replace(",", " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
                            .forEach { nm -> inputs.add(newSlot(nm, 3, 0)) }
                    }
                    "output" -> {
                        line.substring(6).replace(",", " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
                            .forEach { nm -> outputs.add(newSlot(nm, 4, 0)) }
                    }
                    "temp" -> {
                        line.substring(4).replace(",", " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
                            .forEach { nm -> newSlot(nm, 0, 0) }
                    }
                    "static", "control", "const" -> {
                        val kind = if (head == "const") 1 else if (head == "control") 2 else 1
                        parseDeclList(line.substring(head.length).trim()) { nm, v -> newSlot(nm, kind, v) }
                    }
                    "idelay", "xdelay" -> {
                        // idelay write name at N / idelay read name at N / idelay add name at N
                        val parts = line.split(Regex("\\s+"))
                        if (parts.size >= 5) {
                            val nm = parts[2]
                            val at = parseNum(parts[parts.size - 1], true)   // at N 是整数样本数
                            newSlot(nm, if (head == "idelay") 5 else 6, 0, at)
                        }
                    }
                    else -> {
                        val op = OPNAMES.indexOf(head)
                        if (op < 0) {
                            // limitl 是 kX 里 limitn 的别名
                            if (head == "limitl") {
                                val parts = splitOperands(line.substring(toks[0].length).trim())
                                if (parts.size >= 4) addIns(LIMITN, parts)
                            }
                            continue
                        }
                        val parts = splitOperands(line.substring(toks[0].length).trim())
                        if (parts.size >= 4) addIns(op, parts)
                    }
                }
            }
            if (gprName.isEmpty()) return null
            return Prog(
                name.ifEmpty { nameHint }, gprName.toTypedArray(), gprInit.toIntArray(), gprKind.toIntArray(),
                code, inputs.toIntArray(), outputs.toIntArray(), delayAt.toIntArray(),
                itramSize, xtramSize,
            )
        }

        private fun addIns(op: Int, parts: List<String>) {
            val fm = OPFMT[op]
            val pr = regRef(parts[0], fm[0]); val pa = regRef(parts[1], fm[1])
            val px = regRef(parts[2], fm[2]); val py = regRef(parts[3], fm[3])
            code.add(Ins(op, pr.first, pa.first, px.first, py.first,
                pr.second, pa.second, px.second, py.second))
        }

        private fun parseDeclList(body: String, f: (String, Int) -> Unit) {
            body.split(",").forEach { part ->
                val t = part.trim()
                if (t.isEmpty()) return@forEach
                val eq = t.indexOf('=')
                if (eq >= 0) {
                    val nm = t.substring(0, eq).trim()
                    val v = t.substring(eq + 1).trim()
                    if (nm.isNotEmpty()) f(nm, parseNum(v))
                } else {
                    val nm = t.split(Regex("\\s+"))[0]
                    if (nm.isNotEmpty()) f(nm, 0)
                }
            }
        }

        private fun splitOperands(s: String): List<String> =
            s.split(",").map { it.trim() }.filter { it.isNotEmpty() }

        private fun regRef(tok0: String, fmt: Int = 0): Pair<Int, Boolean> {
            var t = tok0.trim()
            var addr = false
            if (t.startsWith("&")) { addr = true; t = t.substring(1).trim() }
            val low = t.lowercase()
            val specialName = when (low) {
                "ccr" -> "__ccr"; "accum" -> "__accum"; "noise1" -> "__noise1"
                "noise2" -> "__noise2"; "irq" -> "__irq"; "dbac" -> "__dbac"
                else -> null
            }
            if (specialName != null) {
                val s = sym[specialName] ?: newSlot(specialName, 9, 0)
                return s to addr
            }
            if (t.isNotEmpty() && (t[0].isDigit() || t[0] == '-' || t[0] == '.')) {
                val v = when (fmt) {
                    1 -> parseNum(t, true)     // _32INT
                    2 -> parseReal(t)          // _32REAL
                    else -> parseNum(t)        // _32UNK
                }
                val key = "=C$v"
                val s = sym[key] ?: newSlot(key, 8, v)
                return s to false
            }
            val s = sym[t.lowercase()]
            if (s != null) return s to addr
            return newSlot(t, 0, 0) to addr
        }

        private fun stripComment(line: String): String {
            var inStr = false
            val sb = StringBuilder()
            for (c in line) {
                if (c == '"') inStr = !inStr
                else if (c == ';' && !inStr) break
                sb.append(c)
            }
            return sb.toString()
        }
    }

    // =====================================================================
    // 执行
    // =====================================================================
    private var prog: Prog? = null
    private var gpr = IntArray(0)
    private var tempIdx = IntArray(0)
    private var addrReg = IntArray(0)      // 延时线地址寄存器（单位 = 样本 << 11，与 EMU10K1 一致）
    private var itram = IntArray(0)
    private var xtram = IntArray(0)
    private var iptr = 0L                  // 采样计数器（每采样 +1，延时线环形回绕）
    private var ccr = 0
    private var ccrSat = false
    private var accum = 0L

    fun load(p: Prog) {
        prog = p
        gpr = IntArray(p.gprNames.size)
        for (i in p.gprNames.indices) gpr[i] = p.gprInit[i]
        val temps = ArrayList<Int>()
        for (i in p.gprKind.indices) if (p.gprKind[i] == 0) temps.add(i)
        tempIdx = temps.toIntArray()
        addrReg = IntArray(p.gprNames.size)
        for (i in p.gprKind.indices) if (p.gprKind[i] == 5 || p.gprKind[i] == 6) addrReg[i] = p.delayAt[i] shl 11
        if (p.itramSize > 0) itram = IntArray(p.itramSize)
        if (p.xtramSize > 0) xtram = IntArray(p.xtramSize)
        iptr = 0L; ccr = 0; accum = 0
    }

    /** 延时线偏移（样本）：地址寄存器 >> 11；负数按 0 */
    private fun delayOff(slot: Int): Int {
        val a = addrReg[slot] shr 11
        return if (a < 0) 0 else a
    }

    private fun delayRead(kind: Int, slot: Int): Int {
        val buf = if (kind == 5) itram else xtram
        if (buf.isEmpty()) return 0
        var p = ((iptr - delayOff(slot)) % buf.size).toInt()
        if (p < 0) p += buf.size
        return buf[p]
    }

    private fun delayWrite(kind: Int, slot: Int, v: Int) {
        val buf = if (kind == 5) itram else xtram
        if (buf.isEmpty()) return
        var p = ((iptr - delayOff(slot)) % buf.size).toInt()
        if (p < 0) p += buf.size
        buf[p] = v
    }

    private fun rd(ins: Ins, slot: Int, addr: Boolean): Int {
        if (slot < 0 || slot >= gpr.size) return 0
        val k = prog!!.gprKind[slot]
        if (k == 5 || k == 6) return if (addr) addrReg[slot] else delayRead(k, slot)
        if (k == 9) return specialRead(slot)
        return gpr[slot]
    }

    private fun wr(insR: Ins, slot: Int, addr: Boolean, v: Int) {
        if (slot < 0 || slot >= gpr.size) return
        val k = prog!!.gprKind[slot]
        if (k == 5 || k == 6) { if (addr) addrReg[slot] = v else delayWrite(k, slot, v); return }
        if (k == 2) return       // control 只读
        if (k == 9) { specialWrite(slot, v); return }
        gpr[slot] = v
        ccr = v
    }

    private fun specialRead(slot: Int): Int = when (prog!!.gprNames[slot]) {
        "__ccr" -> ccr
        "__accum" -> accum.toInt()
        "__dbac" -> (-iptr).toInt()
        else -> 0
    }

    private fun specialWrite(slot: Int, v: Int) {
        when (prog!!.gprNames[slot]) {
            "__ccr" -> ccr = v
            "__accum" -> accum = v.toLong()
        }
    }

    private fun sat(q: Long): Int = when {
        q > 2147483647L -> { ccrSat = true; 2147483647 }
        q < -2147483648L -> { ccrSat = true; -2147483648 }
        else -> q.toInt()
    }

    fun process(x: FloatArray, n: Int) {
        val p = prog ?: return
        for (i in 0 until n) {
            // temp 寄存器每采样清一次（temp 只在当前采样周期有效）
            for (k in tempIdx.indices) gpr[tempIdx[k]] = 0
            val s = (x[i] * 2147483647f).toInt()
            p.inSlots.forEach { slot -> if (slot >= 0) gpr[slot] = s }
            runCode()
            val v = if (p.outSlots.isNotEmpty()) gpr[p.outSlots[0]] else 0
            x[i] = (v.toFloat() / 2147483647f).coerceIn(-1f, 1f)
            iptr++
        }
    }

    // 条件码（dane.htm）：0x8=0 0x4=<0 0x100=!=0 0x180=>0 0x80=>=0 0x10=饱和 0x1008=<=0
    private fun cond(test: Int): Boolean = when (test) {
        0x7fffffff -> true                   // 恒跳
        0x8 -> ccr == 0
        0x4 -> ccr < 0
        0x100 -> ccr != 0
        0x180 -> ccr > 0
        0x80 -> ccr >= 0
        0x10 -> ccrSat
        0x1008 -> ccr <= 0
        0x200 -> !ccrSat                     // Pitch.da 用：not saturated
        else -> false
    }

    private fun runCode() {
        val p = prog ?: return
        val cs = p.code
        var ip = 0
        var steps = 0
        while (ip < cs.size && steps < 8192) {
            val ins = cs[ip]; steps++
            ccrSat = false
            when (ins.op) {
                MACS -> wr(ins, ins.r, ins.rAddr, sat(rd(ins, ins.a, ins.aAddr).toLong() + ((rd(ins, ins.x, ins.xAddr).toLong() * rd(ins, ins.y, ins.yAddr)) shr 31)))
                MACSN -> wr(ins, ins.r, ins.rAddr, sat(rd(ins, ins.a, ins.aAddr).toLong() - ((rd(ins, ins.x, ins.xAddr).toLong() * rd(ins, ins.y, ins.yAddr)) shr 31)))
                MACW -> wr(ins, ins.r, ins.rAddr, (rd(ins, ins.a, ins.aAddr).toLong() + ((rd(ins, ins.x, ins.xAddr).toLong() * rd(ins, ins.y, ins.yAddr)) shr 31)).toInt())
                MACWN -> wr(ins, ins.r, ins.rAddr, (rd(ins, ins.a, ins.aAddr).toLong() - ((rd(ins, ins.x, ins.xAddr).toLong() * rd(ins, ins.y, ins.yAddr)) shr 31)).toInt())
                MACINTS -> wr(ins, ins.r, ins.rAddr, sat(rd(ins, ins.a, ins.aAddr).toLong() + rd(ins, ins.x, ins.xAddr).toLong() * rd(ins, ins.y, ins.yAddr)))
                MACINTW -> wr(ins, ins.r, ins.rAddr, (rd(ins, ins.a, ins.aAddr).toLong() + rd(ins, ins.x, ins.xAddr).toLong() * rd(ins, ins.y, ins.yAddr)).toInt())
                ACC3 -> wr(ins, ins.r, ins.rAddr, sat(rd(ins, ins.a, ins.aAddr).toLong() + rd(ins, ins.x, ins.xAddr) + rd(ins, ins.y, ins.yAddr)))
                MACMV -> { accum += (rd(ins, ins.x, ins.xAddr).toLong() * rd(ins, ins.y, ins.yAddr)) shr 31
                    wr(ins, ins.r, ins.rAddr, rd(ins, ins.a, ins.aAddr)) }
                ANDXOR -> wr(ins, ins.r, ins.rAddr, (rd(ins, ins.a, ins.aAddr) and rd(ins, ins.x, ins.xAddr)) xor rd(ins, ins.y, ins.yAddr))
                TSTNEG -> { val a = rd(ins, ins.a, ins.aAddr); val xv = rd(ins, ins.x, ins.xAddr); val yv = rd(ins, ins.y, ins.yAddr)
                    wr(ins, ins.r, ins.rAddr, if (a >= yv) xv else xv.inv()) }
                LIMIT -> { val a = rd(ins, ins.a, ins.aAddr); val xv = rd(ins, ins.x, ins.xAddr); val yv = rd(ins, ins.y, ins.yAddr)
                    wr(ins, ins.r, ins.rAddr, if (a >= yv) xv else yv) }
                LIMITN -> { val a = rd(ins, ins.a, ins.aAddr); val xv = rd(ins, ins.x, ins.xAddr); val yv = rd(ins, ins.y, ins.yAddr)
                    wr(ins, ins.r, ins.rAddr, if (a < yv) xv else yv) }
                INTERP -> { val a = rd(ins, ins.a, ins.aAddr); val xv = rd(ins, ins.x, ins.xAddr); val yv = rd(ins, ins.y, ins.yAddr)
                    wr(ins, ins.r, ins.rAddr, sat(a + ((xv.toLong() * (yv - a)) shr 31))) }
                LOG -> { val a = rd(ins, ins.a, ins.aAddr); val res = rd(ins, ins.x, ins.xAddr).coerceIn(1, 31); val sg = rd(ins, ins.y, ins.yAddr)
                    wr(ins, ins.r, ins.rAddr, doLog(a, res, sg)) }
                EXP -> { val a = rd(ins, ins.a, ins.aAddr); val res = rd(ins, ins.x, ins.xAddr).coerceIn(1, 31); val sg = rd(ins, ins.y, ins.yAddr)
                    wr(ins, ins.r, ins.rAddr, doExp(a, res, sg)) }
                SKIP -> {
                    val cnt = rd(ins, ins.y, ins.yAddr).coerceIn(0, 1024)
                    if (cond(rd(ins, ins.x, ins.xAddr))) ip += cnt
                }
            }
            ip++
        }
    }

    private fun doLog(a: Int, res: Int, sg: Int): Int {
        val d = a.toDouble() / 2147483647.0
        val lnb = 22.18 * res / 31.0
        val y = ln(abs(d) + 1e-12) / lnb + 1.0
        val r = y.coerceIn(-1.0, 1.0) * 2147483647.0
        val s = when (sg) { 1 -> abs(r); 2 -> -abs(r); 3 -> -r; else -> r * (if (d < 0) -1 else 1) }
        return s.toInt()
    }

    private fun doExp(a: Int, res: Int, sg: Int): Int {
        val d = a.toDouble() / 2147483647.0
        val lnb = 22.18 * res / 31.0
        val y = exp((d - 1.0) * lnb)
        val r = y.coerceIn(-1.0, 1.0) * 2147483647.0
        val s = when (sg) { 1 -> abs(r); 2 -> -abs(r); 3 -> -r; else -> r }
        return s.toInt()
    }
}

/**
 * 多个 .da 微码插件串联（按列表顺序依次 process，每个插件可带干湿比 mix 0..1）。
 * 注入进程的音频线程调用；set() 替换整条链（@Volatile 引用整体换，读侧拿局部引用不会被打断）。
 */
class DaneChain {
    class Slot(val name: String, val dsp: DaneDsp, val mix: Float) {
        private var dry = FloatArray(0)
        fun process(x: FloatArray, n: Int) {
            if (mix >= 0.999f) { dsp.process(x, n); return }
            if (mix <= 0.001f) return
            if (dry.size < n) dry = FloatArray(n)
            System.arraycopy(x, 0, dry, 0, n)
            dsp.process(x, n)
            val w = mix; val d = 1f - w
            for (i in 0 until n) x[i] = dry[i] * d + x[i] * w
        }
    }

    @Volatile private var slots: List<Slot> = emptyList()
    val size: Int get() = slots.size
    val names: List<String> get() = slots.map { it.name }

    fun set(list: List<Slot>) { slots = list }
    fun clear() { slots = emptyList() }

    fun process(x: FloatArray, n: Int) {
        val s = slots
        if (s.isEmpty()) return
        for (slot in s) runCatching { slot.process(x, n) }
    }
}
