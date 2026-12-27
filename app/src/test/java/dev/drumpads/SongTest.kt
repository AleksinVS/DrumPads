package dev.drumpads

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.EOFException

class SongTest {
    private fun note(tick: Long, pad: Int) = (tick shl 5) or pad.toLong()

    // The source bar is audible in the pad number. This exposes phase errors
    // even when a clip is cut exactly on a project bar boundary.
    private val source = Beat(
        "Три такта", LoopSpec(3, 4, 4),
        longArrayOf(note(0, 3), note(4_000_000, 4), note(8_000_000, 5)), 115, 2
    )
    private val base = Song(bars = 18, patterns = listOf(source))

    @Test fun splitKeepsMaterialBeyondTemporaryEnd() {
        val clip = Clip(0, source.id, RepeatMode.Range, 16)
        val short = base.place(0, clip).copy(bars = 8)
        val restored = short.split(0, clip, 4).copy(bars = 18)
        assertEquals(16, restored.endOf(restored.tracks.first(), restored.tracks.first().clips.last()))
        assertEquals(3, SongClock(restored).strikes(15).single().pad)
    }

    @Test fun repeatLengthsAndClipEndsAreExclusive() {
        fun check(mode: RepeatMode, length: Int, end: Int) {
            val clip = Clip(2, source.id, mode, length)
            val song = base.place(0, clip)
            val lane = song.tracks.first()
            val clock = SongClock(song)
            assertEquals(end, song.endOf(lane, clip))
            assertNull(song.clipAt(lane, 1))
            for (bar in 2 until end) {
                assertEquals(clip, song.clipAt(lane, bar))
                assertEquals(3 + (bar - 2) % 3, clock.strikes(bar).single().pad)
            }
            assertNull(song.clipAt(lane, end))
        }
        check(RepeatMode.Once, 1, 5)
        check(RepeatMode.Times, 3, 11)
        check(RepeatMode.Next, 1, 18)
        check(RepeatMode.End, 1, 18)
        check(RepeatMode.Range, 7, 9) // Two full repeats plus one bar
        check(RepeatMode.Range, 1, 3) // Shorter than the source
        check(RepeatMode.Times, 10, 18)
    }

    @Test fun nextClipTakesOverAndRemovingItRestoresTheRepeat() {
        val first = Clip(0, source.id, RepeatMode.End)
        val next = Clip(7, source.id, RepeatMode.Once)
        val song = base.place(0, first).place(0, next)
        val lane = song.tracks.first()
        val untilNext = first.copy(mode = RepeatMode.Next)
        assertEquals(listOf(untilNext, next), lane.clips)
        assertEquals(7, song.endOf(lane, untilNext))
        assertEquals(untilNext, song.clipAt(lane, 6))
        assertEquals(next, song.clipAt(lane, 7))
        assertNull(song.clipAt(lane, 10))
        val restored = song.without(0, next)
        assertEquals(untilNext, restored.clipAt(restored.tracks.first(), 17))
        assertThrows(IllegalArgumentException::class.java) { song.place(0, next) }
        assertThrows(IllegalArgumentException::class.java) { song.place(0, next.copy(start = -1)) }
        assertThrows(IllegalArgumentException::class.java) { song.place(0, next.copy(start = song.bars)) }
    }

    @Test fun projectEndCanMoveWithoutDiscardingLaterClipsOrAutomation() {
        val first = Clip(1, source.id, RepeatMode.Next)
        val last = Clip(11, source.id, RepeatMode.End)
        val lane = Track("Линия", listOf(first, last), points = listOf(GainPoint(15, .3f)))
        val song = base.withTrack(0, lane)
        val short = song.copy(bars = 6)
        assertEquals(6, short.endOf(lane, first))
        assertNull(short.clipAt(lane, 6))
        assertNull(short.clipAt(lane, 11))
        val longer = short.copy(bars = 29)
        assertEquals(lane, longer.tracks.first())
        assertEquals(11, longer.endOf(lane, first))
        assertEquals(last, longer.clipAt(lane, 28))
        assertEquals(29, longer.endOf(lane, last))
        assertEquals(.3f, longer.tracks.first().gainAt(15f), 1e-6f)
    }

    @Test fun editsPropagateOnlyToClipsWithTheSamePatternId() {
        val a = Clip(1, source.id)
        val b = Clip(5, source.id)
        val linked = base.place(0, a).place(1, b)
            .withBeat(source.copy(notes = longArrayOf(note(0, 12))))
        assertEquals(1, linked.patterns.size)
        assertEquals(12, SongClock(linked).strikes(1).single().pad)
        assertEquals(12, SongClock(linked).strikes(5).single().pad)

        val detached = linked.unlink(1, b)
        val copyClip = detached.tracks[1].clips.single()
        val copy = detached.pattern(copyClip)
        assertNotEquals(source.id, copy.id)
        assertArrayEquals(linked.pattern(a).notes, copy.notes)
        val edited = detached.withBeat(copy.copy(notes = longArrayOf(note(0, 24))))
        val clock = SongClock(edited)
        assertEquals(12, clock.strikes(1).single().pad)
        assertEquals(24, clock.strikes(5).single().pad)
        assertEquals(2, edited.patterns.size)
    }

    @Test fun splittingMidRepeatPreservesAbsoluteFramesAndSourcePhase() {
        for (mode in RepeatMode.values()) {
            val clip = Clip(2, source.id, mode, length = 8, offset = 2)
            val song = base.place(0, clip)
            val cut = song.split(0, clip, 4)
            val (left, right) = cut.tracks.first().clips
            assertEquals(RepeatMode.Range, left.mode)
            assertEquals(2, left.length)
            assertEquals(4, right.start)
            assertEquals(1, right.offset)
            val end = song.endOf(song.tracks.first(), clip)
            assertEquals(end, cut.endOf(cut.tracks.first(), right))
            val before = SongClock(song)
            val after = SongClock(cut)
            for (bar in 0 until song.bars) assertEquals(before.strikes(bar), after.strikes(bar))
            assertThrows(IllegalArgumentException::class.java) { song.split(0, clip, 2) }
            assertThrows(IllegalArgumentException::class.java) { song.split(0, clip, end) }
        }
    }

    @Test fun gainPointsInterpolateLinearlyAndMultiplyTheFader() {
        val lane = Track("Уровень", gain = 1.6f,
            points = listOf(GainPoint(2, .25f), GainPoint(6, .75f)))
        assertEquals(1.6f, lane.gainAt(0f), 1e-6f)
        assertEquals(1f, lane.gainAt(1f), 1e-6f)
        assertEquals(.4f, lane.gainAt(2f), 1e-6f)
        assertEquals(.7f, lane.gainAt(3.5f), 1e-6f)
        assertEquals(1.2f, lane.gainAt(6f), 1e-6f)
        assertEquals(1.2f, lane.gainAt(12f), 1e-6f)
        assertEquals(0f, lane.copy(gain = 0f).gainAt(4f), 0f)
        val fade = lane.copy(points = listOf(GainPoint(0, 0f), GainPoint(1, 1f)))
        assertEquals(0f, fade.gainAt(0f), 0f)
        assertEquals(.8f, fade.gainAt(.5f), 1e-6f)
    }

    @Test fun markersChangeBothTempoAndMeterOnTheExactBoundary() {
        val beat = Beat("Граница", LoopSpec(1),
            longArrayOf(note(0, 0), note(2_000_000, 1), note(3_999_999, 2)), 91, 1)
        val waltz = Meter(96, 3, 4)
        val uneven = Meter(150, 7, 8)
        val song = Song(bars = 5, patterns = listOf(beat), markers = listOf(
            Marker(1, "Вальс", waltz), Marker(2, "Без изменений"), Marker(3, "Семь", uneven)
        )).place(1, Clip(0, beat.id, RepeatMode.End))
        assertEquals(song.meter, song.meterAt(0))
        assertEquals(waltz, song.meterAt(2))
        assertEquals(uneven, song.meterAt(3))
        val clock = SongClock(song)
        val frames = longArrayOf(0, 96_000, 186_000, 276_000, 343_200, 410_400)
        assertArrayEquals(frames, clock.frames)
        for (bar in 0 until song.bars) {
            val start = frames[bar]
            val end = frames[bar + 1]
            val half = (start + end) / 2
            assertEquals(bar.toFloat(), clock.position(start), 0f)
            assertEquals(bar + .5f, clock.position(half), 1e-6f)
            assertEquals(listOf(
                SongClock.Strike(start, 1, 0, 1),
                SongClock.Strike(half, 1, 1, 1),
                SongClock.Strike(end - 1, 1, 2, 1)
            ), clock.strikes(bar))
        }
        assertEquals(5f, clock.position(frames.last()), 0f)
    }

    @Test fun muteAndSoloDoNotChangeTheClockOrOtherTrackTiming() {
        val clip = Clip(0, source.id, RepeatMode.End)
        val song = base.place(0, clip).place(1, clip.copy(offset = 2))
        val before = SongClock(song)
        val after = SongClock(song.withTrack(0, song.tracks[0].copy(mute = true))
            .withTrack(1, song.tracks[1].copy(solo = true)))
        assertArrayEquals(before.frames, after.frames)
        for (bar in 0 until song.bars) {
            assertEquals(before.strikes(bar).single { it.track == 1 },
                after.strikes(bar).single { it.track == 1 })
        }
    }

    @Test fun longCompositionUsesWideFrameIndicesWithoutDrift() {
        val clock = SongClock(base.copy(bars = Song.MAX_BARS, meter = Meter(53, 16, 2))
            .place(0, Clip(0, source.id, RepeatMode.End)))
        // 32 quarters per bar. Exact integer arithmetic gives the nearest frame
        // independently of the clock's floating-point accumulation.
        for (bar in 0..Song.MAX_BARS) {
            val expected = (bar * 32L * 60 * 48_000 + 26) / 53
            assertEquals(expected, clock.frames[bar])
            assertEquals(bar.toFloat(), clock.position(expected), 0f)
        }
        val last = Song.MAX_BARS - 1
        assertTrue(clock.frames[last] > Int.MAX_VALUE.toLong())
        assertEquals(clock.frames[last], clock.strikes(last).single().frame)
    }

    @Test fun projectRoundTripPreservesAllFieldsAndSharedReferences() {
        val extended = Beat("Длинный цикл", LoopSpec(32, 7, 8),
            longArrayOf(note(0, 0), note(111_999_999, 24)), 173, 1)
        val project = Song(
            name = "Тест · проект", bars = 103, meter = Meter(116, 5, 4),
            tracks = listOf(
                Track("Слой 1", listOf(
                    Clip(0, source.id), Clip(4, source.id, RepeatMode.Times, 2, 1),
                    Clip(15, extended.id, RepeatMode.Next, 1, 25),
                    Clip(55, source.id, RepeatMode.Range, 9, 2)
                ), mute = true, gain = 1.8f, pan = -.85f, echo = .2f, room = .44f,
                    points = listOf(GainPoint(0, .8f), GainPoint(39, .03f))),
                Track("Слой 2", listOf(Clip(1, extended.id, RepeatMode.End)), solo = true)
            ),
            patterns = listOf(source, extended),
            markers = listOf(Marker(0, "Начало"), Marker(44, "Переход", Meter(83, 6, 8))),
            region = Region(4, 61)
        )
        val output = ByteArrayOutputStream()
        SongFile.write(output, project)
        val saved = output.toByteArray()
        val read = SongFile.read(saved.inputStream())
        assertEquals(project.copy(patterns = emptyList()), read.copy(patterns = emptyList()))
        assertEquals(project.patterns.size, read.patterns.size)
        project.patterns.zip(read.patterns).forEach { (expected, actual) ->
            assertArrayEquals(expected.notes, actual.notes)
            assertEquals(expected.copy(notes = actual.notes), actual)
        }
        val firstLane = read.tracks[0].clips
        assertEquals(read.pattern(firstLane[2]).id, read.pattern(read.tracks[1].clips.single()).id)
        assertThrows(EOFException::class.java) {
            SongFile.read(saved.copyOf(saved.size - 1).inputStream())
        }
        assertThrows(IllegalArgumentException::class.java) {
            SongFile.read(byteArrayOf(0, 0, 0, 0).inputStream())
        }
    }
}
