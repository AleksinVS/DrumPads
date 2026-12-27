package dev.drumpads

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SongRenderTest {
    private val levels = List(25) { Level() }

    @Test
    fun fullWavMatchesLiveBlocksAcrossMeterChangeAndEffects() {
        val kick = Beat("A", LoopSpec(1), longArrayOf(0, 64_000_000L), 120, 0)
        val percussion = Beat("B", LoopSpec(1), longArrayOf(11, 32_000_001L), 120, 1)
        val song = Song(bars = 3, patterns = listOf(kick, percussion),
            tracks = listOf(
                Track("A", listOf(Clip(0, kick.id, RepeatMode.End)), echo = .2f),
                Track("B", listOf(Clip(1, percussion.id, RepeatMode.End)), room = .3f,
                    points = listOf(GainPoint(2, 0f)))),
            markers = listOf(Marker(2, "B", Meter(90, 6, 8))))
        val clock = SongClock(song)
        assertEquals(288000L, clock.frames.last())
        val full = Region(0, song.bars)
        val file = ByteArrayOutputStream()
        SongRenderer(clock, levels, full).use { r ->
            Wave.write(file, 48000, r.frames.toInt(), r::render)
        }
        assertEquals(44 + 4 * 288000, file.size())
        val expected = file.toByteArray()
        val actual = ByteArrayOutputStream()
        SongRenderer(clock, levels, full).use { r ->
            Wave.write(actual, 48000, r.frames.toInt()) { buffer, frames ->
                var offset = 0
                val scratch = FloatArray(2048)
                while (offset < frames) {
                    val n = minOf(1024, frames - offset)
                    r.render(scratch, n)
                    scratch.copyInto(buffer, offset * 2, 0, n * 2)
                    offset += n
                }
            }
        }
        assertTrue(expected.drop(44).any { it.toInt() != 0 })
        assertArrayEquals(expected, actual.toByteArray())
    }

    @Test
    fun soloMuteAndRepeatingRegionUseCorrectSourceBars() {
        val beat = Beat("Second", LoopSpec(2), longArrayOf(128_000_000), 120, 0)
        val solo = Track("One", listOf(Clip(0, beat.id, RepeatMode.End)), solo = true)
        val song = Song(bars = 4, patterns = listOf(beat), tracks = listOf(solo, solo.copy(solo = false)))
        val out = FloatArray(2048)
        SongRenderer(SongClock(song), levels, Region(3, 4)).use { r ->
            assertEquals(96000L, r.frames)
            r.render(out, 1024)
            assertTrue(out.any { it != 0f })
            repeat(92) { r.render(out, 1024) }
            r.render(out, 768)
            r.tracks = listOf(solo.copy(mute = true), solo.copy(solo = false))
            r.render(out, 1024)
            assertTrue(out.all { it == 0f })
            r.tracks = song.tracks
            repeat(92) { r.render(out, 1024) }
            r.render(out, 768)
            r.render(out, 1024)
            assertTrue(out.any { it != 0f })
        }
    }
}
