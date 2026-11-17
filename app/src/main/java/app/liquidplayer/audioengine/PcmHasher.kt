package app.liquidplayer.audioengine

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.roundToLong

/**
 * Calcula o MD5 do áudio decodificado num formato canônico: amostras inteiras com sinal, na
 * profundidade de bits do arquivo, little-endian, intercaladas. É exatamente o conteúdo do bloco
 * "data" de um WAV gerado no Mac com `afconvert -d LEI16|LEI24`, de modo que os dois MD5 só
 * coincidem se a decodificação for bit a bit idêntica à do decodificador da Apple.
 *
 * Aceita PCM em float (o FFmpeg entrega float para não truncar 24 bits) ou em inteiros de 16 bits.
 */
class PcmHasher(private val bitsPerSample: Int) {
    private val md5 = MessageDigest.getInstance("MD5")
    private val bytesPerSample = (bitsPerSample + 7) / 8
    private val scale = (1L shl (bitsPerSample - 1)).toDouble()
    private val max = (1L shl (bitsPerSample - 1)) - 1
    private val min = -(1L shl (bitsPerSample - 1))
    private val out = ByteArray(64 * 1024)

    /** Amostras (por canal) processadas. */
    var samples = 0L
        private set

    /** Amostras que precisaram ser limitadas ao intervalo (indicaria saída não exata). */
    var clipped = 0L
        private set

    /** Amostras float que não voltaram a um inteiro exato (indicaria perda de precisão). */
    var inexact = 0L
        private set

    fun updateFloat(data: ByteBuffer) {
        val buf = data.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        var n = 0
        while (buf.remaining() >= 4) {
            val f = buf.float.toDouble() * scale
            var v = f.roundToLong()
            if (kotlin.math.abs(f - v) > 1e-3) inexact++
            if (v > max) { v = max; clipped++ } else if (v < min) { v = min; clipped++ }
            n = put(v, n)
            samples++
        }
        flush(n)
    }

    fun updatePcm16(data: ByteBuffer) {
        val buf = data.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        var n = 0
        while (buf.remaining() >= 2) {
            // Saída de 16 bits para um arquivo de 24 bits já perdeu resolução: o MD5 não vai bater.
            val v = buf.short.toLong() shl (bitsPerSample - 16).coerceAtLeast(0)
            n = put(v, n)
            samples++
        }
        flush(n)
    }

    private fun put(v: Long, at: Int): Int {
        var n = at
        if (n + bytesPerSample > out.size) { md5.update(out, 0, n); n = 0 }
        for (i in 0 until bytesPerSample) out[n++] = (v shr (8 * i)).toByte()
        return n
    }

    private fun flush(n: Int) { if (n > 0) md5.update(out, 0, n) }

    fun hex(): String = md5.digest().joinToString("") { "%02x".format(it) }
}
