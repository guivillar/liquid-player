package app.liquidplayer.audioengine

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

class PcmHasherTest {

    private fun md5(b: ByteArray) = MessageDigest.getInstance("MD5").digest(b).joinToString("") { "%02x".format(it) }

    /** Amostras 24 bits → float (como o FFmpeg entrega: s32 / 2^31) → de volta a 3 bytes LE. */
    @Test fun floatDe24BitsVoltaAoInteiroExato() {
        val samples = intArrayOf(0, 1, -1, 8_388_607, -8_388_608, 123_456, -654_321)
        val floats = ByteBuffer.allocate(samples.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { floats.putFloat(((it.toLong() shl 8).toDouble() / 2147483648.0).toFloat()) }
        floats.flip()
        val expected = ByteArray(samples.size * 3)
        samples.forEachIndexed { i, s -> for (k in 0..2) expected[i * 3 + k] = (s shr (8 * k)).toByte() }

        val h = PcmHasher(24)
        h.updateFloat(floats)
        assertEquals(0, h.inexact)
        assertEquals(0, h.clipped)
        assertEquals(md5(expected), h.hex())
    }

    @Test fun pcm16DiretoDa16Bits() {
        val pcm = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putShort(1).putShort(-1).putShort(32767).putShort(-32768)
        pcm.flip()
        val bytes = ByteArray(8).also { pcm.duplicate().get(it) }
        val h = PcmHasher(16)
        h.updatePcm16(pcm)
        assertEquals(4, h.samples)
        assertEquals(md5(bytes), h.hex())
    }

    @Test fun float16BitsDoFfmpeg() {
        val samples = shortArrayOf(0, 1, -1, 32767, -32768, 1234)
        val floats = ByteBuffer.allocate(samples.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { floats.putFloat(it / 32768f) }
        floats.flip()
        val expected = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).also { b -> samples.forEach { b.putShort(it) } }.array()
        val h = PcmHasher(16)
        h.updateFloat(floats)
        assertEquals(0, h.inexact)
        assertEquals(md5(expected), h.hex())
    }
}
