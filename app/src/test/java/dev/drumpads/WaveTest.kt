package dev.drumpads

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN

class WaveTest {
    // Independent source including an odd-length padded JUNK chunk.
    private fun wav(
        bits: Int, data: ByteArray, channels: Int = 1, code: Int = 1, rate: Int = 8000,
        extended: Boolean = false
    ): ByteArray {
        val stride = channels * (bits / 8)
        val header = 56 + if (extended) 24 else 0
        val b = ByteBuffer.allocate(header + data.size + (data.size and 1)).order(LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(b.capacity() - 8)
        b.put("WAVEJUNK".toByteArray()).putInt(3).putInt(0)
        b.put("fmt ".toByteArray()).putInt(if (extended) 40 else 16)
        b.putShort((if (extended) 0xfffe else code).toShort()).putShort(channels.toShort())
        b.putInt(rate).putInt(rate * stride).putShort(stride.toShort()).putShort(bits.toShort())
        if (extended) {
            b.putShort(22).putShort(bits.toShort()).putInt(0).putInt(code)
            b.putInt(0x00100000).putInt(0xaa000080.toInt()).putInt(0x719b3800)
        }
        b.put("data".toByteArray()).putInt(data.size).put(data)
        return b.array()
    }

    @Test fun readsPcmWithCorrectByteOrderAndSignedness() {
        fun check(bytes: ByteArray, vararg expected: Float) {
            val sample = Wave.read(bytes.inputStream())
            assertEquals(8000, sample.rate)
            assertArrayEquals(expected, sample.mono, 1e-7f)
        }
        check(wav(8, byteArrayOf(0, -128, -1)), -1f, 0f, 127f / 128)
        check(wav(16, byteArrayOf(0, -128, 0, 64)), -1f, .5f)
        check(wav(24, byteArrayOf(0, 0, -128, 1, 0, 64)), -1f, .5f + 1f / 8388608)
        check(wav(32, byteArrayOf(0, 0, 0, -64, 0, 0, 0, 64), extended = true), -.5f, .5f)
        val raw = ByteBuffer.allocate(16).order(LITTLE_ENDIAN)
            .putFloat(.5f).putFloat(-.25f).putFloat(-1f).putFloat(-1f)
        check(wav(32, raw.array(), channels = 2, code = 3), .125f, -1f)
    }

    @Test fun rejectsTruncatedUnsupportedAndOversizedInputBeforeDecoding() {
        val small = wav(8, byteArrayOf(1, 2))
        val invalidLength = small.copyOf()
        ByteBuffer.wrap(invalidLength).order(LITTLE_ENDIAN).putInt(16, -1)
        val nan = ByteBuffer.allocate(4).order(LITTLE_ENDIAN).putFloat(Float.NaN).array()
        val limit = 8 * 8000
        assertEquals(limit, Wave.read(wav(8, ByteArray(limit)).inputStream()).mono.size)
        for (bad in listOf(
            byteArrayOf(), small.copyOf(57), invalidLength, wav(8, ByteArray(limit + 1)),
            wav(16, ByteArray(3)), wav(8, ByteArray(3), channels = 3),
            wav(16, ByteArray(2), code = 7), wav(32, nan, code = 3),
            wav(8, ByteArray(1), rate = 7999), wav(8, ByteArray(1), rate = 96001)
        )) assertThrows(IOException::class.java) { Wave.read(bad.inputStream()) }
    }

    @Test fun streamsStereo16InBlocksAndClipsSafely() {
        val target = ByteArrayOutputStream()
        val blocks = mutableListOf<Int>()
        var storage: FloatArray? = null
        Wave.write(target, 44100, 8195) { pcm, count ->
            if (storage == null) storage = pcm
            assertSame(storage, pcm)
            assertEquals(8192, pcm.size)
            blocks += count
            pcm.fill(.5f)
            if (count == 3) {
                pcm[0] = -2f
                pcm[1] = 2f
                pcm[2] = Float.NaN
                pcm[3] = -.5f
            }
        }
        assertEquals(listOf(4096, 4096, 3), blocks)
        val bytes = target.toByteArray()
        assertEquals(44 + 8195 * 4, bytes.size)
        val view = ByteBuffer.wrap(bytes).order(LITTLE_ENDIAN)
        assertEquals(bytes.size - 8, view.getInt(4))
        assertEquals(Short.MIN_VALUE, view.getShort(bytes.size - 12))
        assertEquals(Short.MAX_VALUE, view.getShort(bytes.size - 10))
        val sample = Wave.read(bytes.inputStream())
        assertEquals(44100, sample.rate)
        assertEquals(8195, sample.mono.size)
        assertEquals(.5f, sample.mono[8191], 0f)
        assertEquals(-.25f, sample.mono[8193], 0f)
        assertEquals(.5f, sample.mono.last(), 0f)
    }
}
