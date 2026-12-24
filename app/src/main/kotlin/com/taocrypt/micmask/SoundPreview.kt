package com.taocrypt.micmask

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.io.File

/**
 * 页面内试听（点音效卡片）：直接走扬声器/耳机（媒体通道），不进麦克风。
 * 卡顿 / 延迟修复：
 *  - 以前 AudioTrack 缓冲 400 ms 且一次写 50 ms → 出声固定晚 ~400 ms（点卡片半天才响）；现在缓冲只取
 *    最小缓冲（LOW_LATENCY），每 10 ms 阻塞写一块，由 AudioTrack 按实时节奏推进。
 *  - 每次试听独立会话/线程/轨道，再点别的素材先取消旧会话；不再出现旧线程和新轨道互相干扰。
 *  - 试听也叠加 KX（开着「外放叠加 KX 效果」时由调用方传 kxText）：10 ms hop 过独立 KxDsp。
 */
object SoundPreview {
    private const val SR = SoundBoard.SR
    private const val HOP = SR / 100

    private class Session(
        val bytes: ByteArray, val gain: Float,
        val dsp: com.taocrypt.micmask.inject.KxDsp?, val onEnd: () -> Unit,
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

    fun stop() {
        val s = cur
        cur = null
        if (s != null) s.cancel()
    }

    /** 返回时长 ms；onEnd 在播完（未被打断）时回调。[kxText] 非空 = 这段也过一遍 KX 链 */
    fun play(f: File, gain: Float, kxText: String? = null, onEnd: () -> Unit): Long {
        stop()
        val bytes = f.readBytes()
        val n = bytes.size / 2
        val dsp = if (!kxText.isNullOrEmpty()) runCatching {
            com.taocrypt.micmask.inject.KxDsp(SR, com.taocrypt.micmask.inject.KxScript.parse(kxText))
        }.getOrNull() else null
        val s = Session(bytes, gain, dsp, onEnd)
        cur = s
        Thread({ playLoop(s) }, "sfx-preview").apply { isDaemon = true; start() }
        return n * 1000L / SR
    }

    private fun playLoop(s: Session) {
        val t = runCatching {
            val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            val fmt = AudioFormat.Builder().setSampleRate(SR)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
            val min = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(fmt)
                .setBufferSizeInBytes(maxOf(min, HOP * 2 * 2))
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
        }.getOrNull()
        if (t == null) { finish(s); return }
        s.track = t
        if (s.cancelled) { finish(s); return }
        try {
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO) }
            t.play()
            val hop = HOP
            val bytes = s.bytes
            val buf = ShortArray(hop)
            val fb = FloatArray(hop)
            var off = 0
            while (off < bytes.size && !s.cancelled) {
                val cnt = minOf(hop, (bytes.size - off) / 2)
                if (cnt <= 0) break
                for (i in 0 until cnt) {
                    val lo = bytes[off + 2 * i].toInt() and 0xff
                    val hi = bytes[off + 2 * i + 1].toInt()
                    fb[i] = ((hi shl 8) or lo).toShort() / 32768f
                }
                for (i in cnt until hop) fb[i] = 0f
                val dsp = s.dsp
                if (dsp != null) runCatching { dsp.process(fb, hop) }
                for (i in 0 until hop) {
                    val y = (fb[i] * s.gain).coerceIn(-1f, 1f)
                    buf[i] = (y * 32767f).toInt().toShort()
                }
                var o = 0
                while (o < hop && !s.cancelled) {
                    val w = t.write(buf, o, hop - o)
                    if (w < 0) { finish(s); return }
                    if (w == 0) break
                    o += w
                }
                off += cnt * 2
            }
            if (!s.cancelled) {
                // 等最后一块放完（缓冲很小，60ms 足够）再回调
                runCatching { Thread.sleep(60) }
                if (!s.cancelled) {
                    if (cur === s) cur = null
                    runCatching { s.onEnd() }
                }
            }
        } catch (e: Throwable) {
            if (!s.cancelled) L.e("试听失败", e)
        } finally {
            finish(s)
        }
    }

    private fun finish(s: Session) {
        val t = s.track
        s.track = null
        if (t != null) { runCatching { t.stop() }; runCatching { t.release() } }
        if (cur === s) cur = null
    }
}
