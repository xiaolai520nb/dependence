package com.taocrypt.micmask

import android.os.Process
import com.taocrypt.micmask.platform.ShellRunner
import java.util.concurrent.atomic.AtomicLong

/**
 * App 内「系统 Logcat」来源：和 LogFox 看的是同一份 Android logcat。
 *
 * - 优先用调用方注入的 [ShellRunner]（通常由 LogPage 传入 MicInjector.shellRunner，走后端同一套 Shizuku/Root shell）抓
 *   main + system + crash 三个缓冲最近 [TAIL] 行（含注入进程、系统音频、音频策略、蓝牙、崩溃、native/ART 日志）；
 * - 没有 shell 权限时退回本进程 `logcat --pid=本进程`（至少能看到本进程的 native / 系统日志）。
 * - 每 [PERIOD_MS] 毫秒刷新一次，内容没变不推进 version，避免界面空刷。
 * - 解析成 [L.Entry] 给日志页复用同一套级别/分类/搜索/展开/复制。
 */
object LogcatFeed {
    private const val TAIL = 3000
    private const val PERIOD_MS = 1500L

    private val lock = Any()
    @Volatile private var list: List<L.Entry> = emptyList()
    @Volatile private var ver = 0L
    @Volatile private var running = false
    private var thread: Thread? = null
    private var lastHash = 0
    @Volatile private var shell: ShellRunner? = null
    private val seqNext = AtomicLong(0L)
    private val hdr = Regex("^(\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d{3})\\s+(\\d+)\\s+(\\d+)\\s+([VDIWEFA])\\s+(.*)$")

    fun version(): Long = ver

    fun entries(): List<L.Entry> = synchronized(lock) { list }

    fun clear() { synchronized(lock) { list = emptyList(); ver++ }; lastHash = 0 }

    @Synchronized
    fun start(shell: ShellRunner? = null) {
        if (shell != null) this.shell = shell
        if (running) return
        running = true
        thread = Thread({
            while (running) {
                val t0 = System.nanoTime()
                runCatching {
                    val raw = capture()
                    if (raw.isNotEmpty()) {
                        val h = raw.hashCode()
                        if (h != lastHash) {
                            val es = parse(raw)
                            synchronized(lock) { list = es; ver++ }
                            lastHash = h
                        }
                    }
                }
                val cost = (System.nanoTime() - t0) / 1_000_000L
                val sleep = PERIOD_MS - cost
                if (sleep > 0 && running) runCatching { Thread.sleep(sleep) }
            }
        }, "logcat-feed").apply { isDaemon = true; priority = Thread.MIN_PRIORITY; start() }
    }

    @Synchronized
    fun stop() {
        running = false
        thread?.interrupt()
        thread = null
    }

    /** 抓一份 logcat 文本（失败返回空串） */
    private fun capture(): String {
        val sh = shell
        if (sh != null && runCatching { sh.available() }.getOrDefault(false)) {
            val out = runCatching {
                sh.exec("logcat -d -b main -b system -b crash -v threadtime -t $TAIL 2>&1")
            }.getOrDefault("")
            if (out.isNotBlank() && !out.startsWith("ERR") && out.contains("------")) return out
        }
        return runCatching {
            val c = arrayListOf("logcat", "-d", "-b", "main", "-b", "system", "-b", "crash", "-v", "threadtime",
                "-t", TAIL.toString(), "--pid=${Process.myPid()}")
            val p = ProcessBuilder(c).redirectErrorStream(true).start()
            val s = p.inputStream.bufferedReader().use { it.readText() }
            p.waitFor()
            s
        }.getOrDefault("")
    }

    private fun catOfTag(tag: String): String = when {
        tag.startsWith("MicMaskInjector") || tag.startsWith("MicMaskZyg") || tag == "MicMaskHB" -> "注入"
        tag == "MicMask" || tag.startsWith("MicMask") -> "系统"
        tag.contains("Audio", true) || tag.contains("audio", true) || tag.contains("sound", true) -> "音频"
        tag == "AndroidRuntime" || tag == "libc" || tag == "DEBUG" || tag == "tombstone" || tag == "crash_dump" ||
            tag.startsWith("Activity") || tag.startsWith("Window") || tag.contains("Bluetooth", true) ||
            tag.startsWith("Bt") || tag.contains("bt_", true) -> "系统"
        else -> "其他"
    }

    private fun mapLevel(c: Char): Char = when (c) {
        'V' -> 'D'
        'F', 'A' -> 'E'
        'D', 'I', 'W', 'E' -> c
        else -> 'I'
    }

    private fun parse(raw: String): List<L.Entry> {
        val out = ArrayList<L.Entry>(512)
        var t = ""; var th = ""; var cat = "其他"; var lv = 'I'
        val msg = StringBuilder()
        var have = false
        fun flush() {
            if (!have) return
            out.add(L.Entry(seqNext.incrementAndGet(), t, lv, cat, th, msg.toString()))
            have = false
            msg.setLength(0)
        }
        for (line in raw.lineSequence()) {
            val m = hdr.matchEntire(line)
            if (m != null) {
                flush()
                val (tm, pid, tid, lev, body) = m.destructured
                val tag = body.substringBefore(':').trim().takeIf { it.isNotEmpty() && it.length <= 64 } ?: "logcat"
                t = tm; th = "$pid/$tid"; lv = mapLevel(lev[0]); cat = catOfTag(tag)
                msg.append(body)
                have = true
            } else if (have && line.isNotBlank() && !line.startsWith("--------- ")) {
                msg.append('\n').append(line)
            }
        }
        flush()
        return out
    }
}
