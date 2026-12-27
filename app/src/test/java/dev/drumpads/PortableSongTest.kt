package dev.drumpads

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.UTFDataFormatException
import java.nio.ByteBuffer

class PortableSongTest {
    private val beat = Beat("Удары", LoopSpec(2, 7, 8), longArrayOf(24, 0, 0), 137, 2, "p1")
    private val clip = Clip(0, beat.id)
    private val track = Track("Основа", listOf(clip))
    private val song = Song("Проект", 4, patterns = listOf(beat), tracks = listOf(track), id = "s1")

    private fun encode(value: Song) =
        ByteArrayOutputStream().also { SongFile.write(it, value) }.toByteArray()

    private fun decode(bytes: ByteArray) = SongFile.readPortable(bytes.inputStream())

    private fun reject(bytes: ByteArray) {
        assertThrows(IllegalArgumentException::class.java) { decode(bytes) }
    }

    private fun reject(value: Song) = reject(encode(value))
    private fun reject(value: Beat) = reject(song.copy(patterns = listOf(value)))
    private fun reject(value: Track) = reject(song.copy(tracks = listOf(value)))

    @Test fun v1RoundTripKeepsSimultaneousHitsAndHiddenMaterial() {
        val longest = LoopSpec(32, 16, 2)
        val unused = Beat("Я".repeat(60) + " · копия · копия", longest,
            LongArray(2048) { ((longest.ticks - 1) shl 5) or 24L }, 220, 0)
        val lane = Track("🎶".repeat(32), listOf(
            clip,
            clip.copy(start = 1, mode = RepeatMode.Times, length = Song.MAX_BARS),
            clip.copy(start = 5, mode = RepeatMode.Range, offset = 31),
            clip.copy(start = 7, mode = RepeatMode.Next),
            clip.copy(start = Song.MAX_BARS - 1, mode = RepeatMode.End)
        ), mute = true, solo = true, gain = 2f, pan = -1f, echo = 1f, room = 1f,
            points = listOf(GainPoint(0, 1f), GainPoint(Song.MAX_BARS - 1, 0f)))
        val original = song.copy(name = "Ритм 🥁", meter = Meter(50, 1, 16),
            region = Region(0, song.bars), patterns = listOf(beat, unused),
            tracks = List(Song.MAX_TRACKS) { lane },
            markers = listOf(Marker(0, "Старт"), Marker(Song.MAX_BARS - 1, "Финал", Meter(220, 16, 2))))
        val bytes = encode(original)
        assertArrayEquals(bytes, encode(decode(bytes)))
        val empty = encode(Song())
        assertArrayEquals(empty, encode(decode(empty)))
    }

    @Test fun libraryCanBeLargerThanTheTimeline() {
        val beats = List(Song.MAX_BARS + 1) { beat.copy(id = "beat_$it") }
        val original = song.copy(patterns = beats, tracks = listOf(
            track.copy(clips = listOf(clip.copy(patternId = beats.last().id, mode = RepeatMode.Next)))))
        val result = decode(encode(original))
        assertEquals(beats.size, result.patterns.size)
        assertEquals(beats.last().id, result.pattern(result.tracks.single().clips.single()).id)
    }

    @Test fun checksMeterRegionAndCountsBeforePlayback() {
        for (meter in listOf(Meter(49, 4, 4), Meter(221, 4, 4), Meter(120, 0, 4),
            Meter(120, 17, 4), Meter(120, 4, 0), Meter(120, 4, 3))) {
            reject(song.copy(meter = meter))
            reject(song.copy(markers = listOf(Marker(1, "Такт", meter))))
        }
        for (region in listOf(Region(-1, 4), Region(2, 2), Region(3, 1), Region(0, 5))) {
            reject(song.copy(region = region))
        }
        reject(song.copy(bars = 0))
        reject(song.copy(bars = Song.MAX_BARS + 1))
        reject(song.copy(tracks = emptyList()))
        reject(song.copy(tracks = List(Song.MAX_TRACKS + 1) { track }))
    }

    @Test fun rejectsUnsafePatternsAndMissingOrAmbiguousLinks() {
        reject(song.copy(id = beat.id))
        reject(song.copy(patterns = listOf(beat, beat.copy(title = "Дубликат"))))
        reject(song.copy(patterns = emptyList()))
        reject(beat.copy(id = ""))
        reject(beat.copy(bpm = 221))
        reject(beat.copy(kit = -1))
        reject(beat.copy(kit = 3))
        for (notes in listOf(longArrayOf(), LongArray(2049), longArrayOf(-1), longArrayOf(25),
            longArrayOf(64, 32), longArrayOf(beat.loop.ticks shl 5))) {
            reject(beat.copy(notes = notes))
        }
        reject(track.copy(clips = listOf(clip.copy(start = 10, patternId = "unknown"))))
    }

    @Test fun validatesRepeatRulesPositionsAndSorting() {
        for (bad in listOf(clip.copy(start = -1), clip.copy(start = Song.MAX_BARS),
            clip.copy(offset = -1), clip.copy(offset = 32), clip.copy(length = 0),
            clip.copy(length = Song.MAX_BARS + 1))) {
            reject(track.copy(clips = listOf(bad)))
        }
        reject(track.copy(clips = listOf(clip.copy(mode = RepeatMode.End), clip.copy(start = 1))))
        for (bars in listOf(listOf(1, 1), listOf(2, 1), listOf(-1), listOf(Song.MAX_BARS))) {
            reject(track.copy(clips = bars.map { clip.copy(start = it) }))
            reject(track.copy(points = bars.map { GainPoint(it, .5f) }))
            reject(song.copy(markers = bars.map { Marker(it, "Смена") }))
        }
        val bytes = encode(song)
        bytes[bytes.toString(Charsets.ISO_8859_1).indexOf("Once")] = 'X'.code.toByte()
        reject(bytes)
    }

    @Test fun rejectsInvalidMixerAndAutomationValues() {
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -2f, 3f)) {
            reject(track.copy(gain = bad))
            reject(track.copy(pan = bad))
            reject(track.copy(echo = bad))
            reject(track.copy(room = bad))
            reject(track.copy(points = listOf(GainPoint(0, bad))))
        }
        reject(track.copy(gain = -.01f))
        reject(track.copy(pan = 1.01f))
        reject(track.copy(echo = 1.01f))
        reject(track.copy(room = -.01f))
        reject(track.copy(points = listOf(GainPoint(1, 1.01f))))
    }

    @Test fun namesStayPortableWhenPastedOrShortenedForACopy() {
        val prefix = "Ж".repeat(59)
        val title = prefix + "🥁abc"
        assertEquals(title, title.projectLabel())
        assertEquals(prefix, title.projectLabel(60))
        val copy = title.projectLabel(60) + " (2)"
        assertEquals(copy, decode(encode(song.copy(name = copy))).name)
        assertEquals("до после", "до\nпосле".projectLabel())
    }

    @Test fun validatesTextAndModifiedUtfEncoding() {
        reject(song.copy(id = "../other"))
        reject(song.copy(name = " "))
        reject(song.copy(name = "A\u0000B"))
        reject(song.copy(name = "A\uD800"))
        reject(beat.copy(title = "\uDC00B"))
        reject(track.copy(name = "A".repeat(65)))
        reject(song.copy(markers = listOf(Marker(1, ""))))
        // Replace a two-byte character with an overlong ASCII encoding and a broken continuation.
        val bytes = encode(song.copy(name = "Я"))
        val first = 4 + 2 + song.id.length + 2
        bytes[first] = 0xC1.toByte()
        bytes[first + 1] = 0x81.toByte()
        reject(bytes)
        bytes[first + 1] = 0
        assertThrows(UTFDataFormatException::class.java) { decode(bytes) }
    }

    @Test fun rejectsNonCanonicalFlagsExcessiveCountsAndIncompleteFiles() {
        val bytes = encode(song)
        val header = DataInputStream(bytes.inputStream())
        header.readInt()
        header.readUTF()
        header.readUTF()
        repeat(4) { header.readInt() } // Project length and meter.
        val regionFlag = bytes.size - header.available()
        val badFlag = encode(song.copy(region = Region(0, 4))).also { it[regionFlag] = 2 }
        assertEquals(Region(0, 4), SongFile.read(badFlag.inputStream()).region)
        reject(badFlag)
        for (size in listOf(-1, 100_001, Int.MAX_VALUE)) {
            reject(bytes.clone().also { ByteBuffer.wrap(it).putInt(regionFlag + 1, size) })
        }
        reject(bytes + 0.toByte())
        assertThrows(EOFException::class.java) { decode(bytes.copyOf(bytes.size - 1)) }
    }
}
