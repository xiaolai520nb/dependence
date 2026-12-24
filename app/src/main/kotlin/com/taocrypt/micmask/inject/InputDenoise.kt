package com.taocrypt.micmask.inject

import com.audx.android.Audx

/**
 * 输入降噪：RNNoise（audx-android 预编译库），48 kHz 单声道，每帧 480 样本（10 ms）。
 *
 * 用在实时麦克风链最前面：说话 → 输入降噪 → fx / KX 效果链。
 * 加载失败（没有对应 ABI 的 so、ABI 不对等）时 process 返回 false，调用方保持原声。
 */
class InputDenoise(private val sr: Int = 48000) {
    private var audx: Audx? = null
    @Volatile var failReason: String? = null
        private set

    private val inFrame = ShortArray(Audx.FRAME_SIZE)
    private val outFrame = ShortArray(Audx.FRAME_SIZE)
    @Volatile var lastVad: Float = 0f
        private set
    private val cb: (Float) -> Unit = { v -> lastVad = v }

    private fun ensure(): Audx? {
        audx?.let { return it }
        if (failReason != null) return null
        return runCatching {
            val a = Audx.Builder().inputRate(sr).resampleQuality(Audx.AUDX_RESAMPLER_QUALITY_VOIP).build()
            // Audx 会把第 1 帧输出清 0（frameCount <= 1），先喂一帧静音把它过掉，免得开头 10 ms 变静音
            runCatching { a.process(ShortArray(Audx.FRAME_SIZE), ShortArray(Audx.FRAME_SIZE)) { } }
            audx = a
            a
        }.onFailure {
            failReason = it.javaClass.simpleName + ": " + (it.message ?: "")
            runCatching { audx?.close() }; audx = null
        }.getOrNull()
    }

    /** 预加载（Binder 线程里调用） */
    fun prepare(): Boolean = ensure() != null

    /**
     * 处理一帧（n 必须 = 480，48k 下 10 ms）。
     * 成功：把降噪后的样本写进 dst 并返回 true；失败返回 false（调用方保留原声）。
     */
    fun process(src: ShortArray, dst: ShortArray, n: Int): Boolean {
        if (n != Audx.FRAME_SIZE) return false
        val a = ensure() ?: return false
        return runCatching {
            System.arraycopy(src, 0, inFrame, 0, n)
            a.process(inFrame, outFrame, cb)
            System.arraycopy(outFrame, 0, dst, 0, n)
            true
        }.onFailure {
            failReason = it.javaClass.simpleName + ": " + (it.message ?: "")
            runCatching { audx?.close() }; audx = null
        }.getOrDefault(false)
    }
}
