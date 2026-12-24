package com.taocrypt.micmask

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

/**
 * 外放播放音效素材（48k mono s16le）。
 * 只用于不走注入进程的纯外放场景（无 Shizuku 外放模式、悬浮窗长按外放）；
 * 送麦时的「送麦时外放」由注入进程和送麦在同一个 10ms 混音帧里写入（InjectorService.mixSfx），两路天然对齐。
 *
 * 延迟 / 卡顿修复：
 *  - 以前 AudioTrack 缓冲区开 300 ms、一次写 50 ms，线程把缓冲灌满 → 出声固定晚约 300 ms；
 *    而且切歌时旧线程还活着、新线程不启动 → 直接没声 / 断音。
 *  - 现在缓冲区只取 AudioTrack 最小缓冲（LOW_LATENCY），每 10 ms 阻塞写一块，AudioTrack 的阻塞写
 *    天然按实时节奏推进，排队量 ≈ 最小缓冲（几十毫秒）。
 *  - 每次播放独立 Session + 独立线程 + 独立轨道：切歌时先取消并释放旧会话，新会话一定会有自己的线程。
 */
object SpeakerSfx {
    private const val SR = 48000
    private const val HOP = SR / 100          // 10 ms

    private class Session(
        val ch: FileChannel, val n: Int, val gain: Float, val loop: Boolean,
        val dsp: com.taocrypt.micmask.inject.KxDsp?, val delayMs: Int,
    ) {
        @Volatile var cancelled = false
        @Volatile var track: AudioTrack? = null
        fun cancel() {
            cancelled = true
            val t = track ?: return
            runCatching { t.pause() }
            runCatching { t.flush() }
            runCatching { t.stop() }
        }
    }

    @Volatile private var cur: Session? = null

    /**
     * 外放播放语音包素材。返回采样数（失败 -1）。
     * [kxText] 非空 = 这段素材也过一遍 KX 链（独立实例）；[delayMs] = 起播前先补多少毫秒静音。
     */
    fun playSfx(f: File, gain: Float, loop: Boolean, kxText: String? = null, delayMs: Int = 0): Int {
        stopSfx()
        val ch = try { FileChannel.open(f.toPath(), StandardOpenOption.READ) } catch (e: Throwable) { return -1 }
        val n = try { (ch.size() / 2).toInt() } catch (e: Throwable) { runCatching { ch.close() }; return -1 }
        if (n <= 0) { runCatching { ch.close() }; return -1 }
        val dsp = if (!kxText.isNullOrEmpty()) runCatching {
            val sc = com.taocrypt.micmask.inject.KxScript.parse(kxText)
            com.taocrypt.micmask.inject.KxDsp(SR, sc)
        }.getOrNull() else null
        val s = Session(ch, n, gain, loop, dsp, delayMs.coerceAtLeast(0))
        cur = s
        Thread({ playLoop(s) }, "speaker-sfx").apply { isDaemon = true; start() }
        L.i("外放播放 ${f.name} ${n * 1000L / SR}ms KX=${if (dsp != null) "开" else "关"}")
        return n
    }

    fun stopSfx() {
        val s = cur
        cur = null
        if (s != null) {
            s.cancel()
            runCatching { s.ch.close() }
        }
    }

    private fun newTrack(): AudioTrack {
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val fmt = AudioFormat.Builder().setSampleRate(SR)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
        val min = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val b = AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(fmt)
            .setBufferSizeInBytes(maxOf(min, HOP * 2 * 2))
        if (Build.VERSION.SDK_INT >= 26) b.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        return b.build()
    }

    private fun playLoop(s: Session) {
        val t = runCatching { newTrack() }.getOrNull()
        if (t == null) { finish(s); return }
        s.track = t
        if (s.cancelled) { finish(s); return }
        try {
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO) }
            t.play()
            L.i("外放轨道：缓冲 ${t.bufferSizeInFrames * 1000 / SR}ms（最小缓冲，低延迟）")
            val hop = HOP
            val pcm = ShortArray(hop)
            val raw = ByteArray(hop * 2)
            val f = FloatArray(hop)
            var d = s.delayMs
            while (d > 0 && !s.cancelled) {
                java.util.Arrays.fill(pcm, 0, hop, 0.toShort())
                var o = 0
                while (o < hop && !s.cancelled) {
                    val w = t.write(pcm, o, hop - o)
                    if (w < 0) { finish(s); return }
                    if (w == 0) break
                    o += w
                }
                d -= 10
            }
            val bb = ByteBuffer.wrap(raw)
            while (!s.cancelled) {
                bb.clear()
                var got = 0
                while (got < hop) {
                    val r = s.ch.read(bb)
                    if (r <= 0) break
                    got += r / 2
                }
                if (got <= 0) {
                    if (s.loop && s.n > 0) { runCatching { s.ch.position(0) }; continue }
                    break
                }
                for (i in 0 until got) {
                    val v = (raw[2 * i].toInt() and 0xff) or (raw[2 * i + 1].toInt() shl 8)
                    f[i] = v.toShort() / 32768f
                }
                for (i in got until hop) f[i] = 0f
                val dsp = s.dsp
                if (dsp != null) runCatching { dsp.process(f, hop) }
                for (i in 0 until hop) {
                    val y = (f[i] * s.gain).coerceIn(-1f, 1f)
                    pcm[i] = (y * 32767f).toInt().toShort()
                }
                var o = 0
                while (o < hop && !s.cancelled) {
                    val w = t.write(pcm, o, hop - o)
                    if (w < 0) { finish(s); return }
                    if (w == 0) break
                    o += w
                }
                if (got < hop) {
                    if (!s.loop) break
                    runCatching { s.ch.position(0) }
                }
            }
        } catch (e: Throwable) {
            if (!s.cancelled) L.e("外放语音包失败", e)
        } finally {
            finish(s)
        }
    }

    private fun finish(s: Session) {
        val t = s.track
        s.track = null
        if (t != null) { runCatching { t.stop() }; runCatching { t.release() } }
        runCatching { s.ch.close() }
        if (cur === s) cur = null
    }
}
