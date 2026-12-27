package dev.drumpads

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SongEngineTest {
    @Test
    fun songRendererUsesStereoFrameOffsetsAndKeepsTrackLevelsAcrossReset() {
        val id = SongNative.create()
        assertNotEquals(0L, id)
        try {
            assertTrue(SongNative.sample(id, 24, 48000, floatArrayOf(.25f, .5f)))
            SongNative.mix(id, 15, .5f, 0f, 0f, 0f)
            SongNative.hit(id, 15, 24, 1, 1f, 1f, 0f)
            val out = FloatArray(8192) { -1f }
            SongNative.render(id, out, 2047, 1)
            SongNative.hit(id, 0, 24, 2, 1f, -1f, 0f)
            SongNative.render(id, out, 2048, 3)
            val expected = FloatArray(out.size) { -1f }
            floatArrayOf(0f, .125f, .25f, .25f, .5f, 0f, 0f, 0f).copyInto(expected, 4094)
            assertArrayEquals(expected, out, 0f)

            SongNative.hit(id, 0, 24, 1, 1f, -1f, 0f)
            SongNative.reset(id)
            SongNative.hit(id, 15, 24, 2, 1f, 1f, 0f)
            SongNative.render(id, out, 4095, 1)
            assertEquals(0f, out[8190], 0f)
            assertEquals(.125f, out[8191], 0f)
        } finally {
            SongNative.close(id)
        }
    }

    private fun editor(): Long {
        val levels = FloatArray(75) { if (it % 3 == 0) 1f else 0f }
        levels[3] = .5f
        levels[4] = -1f
        return Native.create(true, 120, 1, 4, 4, 0, false, levels, longArrayOf(0))
            .also { assertNotEquals(0L, it) }
    }

    @Test
    fun previewSwitchesAndLoopsWithoutReplacingTheRecordedTake() {
        val id = editor()
        try {
            assertTrue(Native.sample(id, 1, 48000, floatArrayOf(.5f)))
            assertTrue(Native.sample(id, 2, 48000, floatArrayOf(.25f)))
            assertEquals(96000, Native.start(id))
            assertTrue(Native.send(id, Cmd.Click.ordinal, 1, 0f, 0f, 0f))
            assertTrue(Native.template(id, 120, 1, 1, 16, longArrayOf(1), true))
            val block = FloatArray(12002)
            Native.render(id, block, 6001)
            assertEquals(.25f, block[0], 0f)
            assertEquals(.25f, block[12000], 0f)
            assertTrue((1 until 12000).all { block[it] == 0f }) // No metronome bleed.
            val status = IntArray(6)
            assertArrayEquals(longArrayOf(0), Native.poll(id, status))
            assertEquals(16, status[0])

            assertTrue(Native.template(id, 128, 3, 5, 8, longArrayOf(2), true))
            Native.render(id, block, 2)
            assertTrue(block[0] > 0 && block[0] == block[1])
            assertNull(Native.poll(id, status))
            assertTrue(Native.send(id, Cmd.StopPreview.ordinal, 0, 0f, 0f, 0f))
            Native.render(id, block, 6001)
            assertTrue(block.all { it == 0f })
            assertNull(Native.poll(id, status))
            assertEquals(0, status[0])
            assertTrue(Native.template(id, 90, 2, 7, 8, longArrayOf(1), true))
            Native.render(id, block, 2)
        } finally {
            assertArrayEquals(longArrayOf(0), Native.close(id))
        }
    }

    @Test
    fun applyingTemplatePublishesSameCountReplacementAndStopsPlayback() {
        val id = editor()
        val replacement = longArrayOf(1)
        try {
            assertTrue(Native.sample(id, 1, 48000, floatArrayOf(.5f)))
            Native.start(id)
            val block = FloatArray(16)
            Native.render(id, block, 8)
            val status = IntArray(6)
            assertArrayEquals(longArrayOf(0), Native.poll(id, status))
            assertTrue(Native.template(id, 90, 1, 5, 8, replacement, true))
            assertTrue(Native.template(id, 90, 1, 5, 8, replacement, false))
            Native.render(id, block, 8)
            assertArrayEquals(replacement, Native.poll(id, status))
            assertEquals(0, status[0])
            assertTrue(block.all { it == 0f })
            assertEquals(80000, Native.start(id)) // 5 eighths at 90 quarter notes/minute.
            Native.render(id, block, 8)
            assertEquals(.25f, block[0], 0f)
        } finally {
            assertArrayEquals(replacement, Native.close(id))
        }
    }
}
