package com.taocrypt.micmask

import java.io.File
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 明文代码（.da 微码等）的加密容器。
 *
 * 密文格式："DX1" + 16 字节 IV + AES-256-CTR 密文 + 16 字节 HMAC-SHA256 校验。
 * 没有 "DX1" 头的文件按原样返回（自己导入的 .da 仍然按明文解析）。
 */
object DaCrypt {
    private val MAGIC = byteArrayOf(0x44, 0x58, 0x31)   // "DX1"
    private const val KEY_SRC = "6vQq2Xk9Rt4Wz8Nb1Fm5Hs3Jy7Lc0PdA"
    private val KEY: ByteArray by lazy { MessageDigest.getInstance("SHA-256").digest(KEY_SRC.toByteArray(Charsets.UTF_8)) }
    private val MAC_KEY: ByteArray by lazy { MessageDigest.getInstance("SHA-256").digest((KEY_SRC + "|mac").toByteArray(Charsets.UTF_8)) }
    private const val HDR = 3 + 16 + 16

    fun hasMagic(b: ByteArray): Boolean =
        b.size >= HDR && b[0] == MAGIC[0] && b[1] == MAGIC[1] && b[2] == MAGIC[2]

    fun hasMagic(f: File): Boolean = runCatching {
        f.inputStream().use { s ->
            val h = ByteArray(3)
            s.read(h) == 3 && h[0] == MAGIC[0] && h[1] == MAGIC[1] && h[2] == MAGIC[2]
        }
    }.getOrDefault(false)

    /** AES-256-CTR（手动按 16 字节大端计数器递增，跨平台一致） */
    private fun ctr(iv: ByteArray, input: ByteArray): ByteArray {
        val aes = Cipher.getInstance("AES/ECB/NoPadding")
        aes.init(Cipher.ENCRYPT_MODE, SecretKeySpec(KEY, "AES"))
        val c = iv.copyOf()
        val out = ByteArray(input.size)
        var off = 0
        while (off < input.size) {
            val ks = aes.doFinal(c)
            val n = minOf(16, input.size - off)
            for (i in 0 until n) out[off + i] = (input[off + i].toInt() xor ks[i].toInt()).toByte()
            for (i in 15 downTo 0) { c[i] = (c[i] + 1).toByte(); if (c[i] != 0.toByte()) break }
            off += n
        }
        return out
    }

    /** 解密；不是加密文件（无 DX1 头 / 校验失败）就原样返回 */
    fun dec(b: ByteArray): ByteArray {
        if (!hasMagic(b)) return b
        return runCatching {
            val iv = b.copyOfRange(3, 19)
            val ct = b.copyOfRange(19, b.size - 16)
            val tag = b.copyOfRange(b.size - 16, b.size)
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(MAC_KEY, "HmacSHA256"))
            mac.update(iv); mac.update(ct)
            val calc = mac.doFinal()
            if (!MessageDigest.isEqual(tag, calc.copyOf(16))) return b
            ctr(iv, ct)
        }.getOrDefault(b)
    }

    fun decText(b: ByteArray): String = String(dec(b), Charsets.UTF_8)

    fun decText64(s: String): String = decText(android.util.Base64.decode(s, android.util.Base64.DEFAULT))
}
