package dev.drumpads

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream

/** Versioned private project file. IDs keep links intact after edits and renaming. */
internal object SongFile {
    private const val VERSION = 1

    private fun DataOutputStream.meter(value: Meter) {
        writeInt(value.bpm)
        writeInt(value.numerator)
        writeInt(value.denominator)
    }

    private fun <T> DataOutputStream.list(items: List<T>, item: DataOutputStream.(T) -> Unit) {
        writeInt(items.size)
        items.forEach { item(it) }
    }

    fun write(output: OutputStream, song: Song) = with(DataOutputStream(output.buffered())) {
        writeInt(VERSION)
        writeUTF(song.id)
        writeUTF(song.name)
        writeInt(song.bars)
        meter(song.meter)
        writeBoolean(song.region != null)
        song.region?.let { writeInt(it.start); writeInt(it.end) }
        list(song.patterns) { beat ->
            writeUTF(beat.id)
            writeUTF(beat.title)
            writeInt(beat.loop.bars)
            meter(Meter(beat.bpm, beat.loop.numerator, beat.loop.denominator))
            writeInt(beat.kit)
            writeInt(beat.notes.size)
            beat.notes.forEach { writeLong(it) }
        }
        list(song.tracks) { track ->
            writeUTF(track.name)
            writeBoolean(track.mute)
            writeBoolean(track.solo)
            writeFloat(track.gain)
            writeFloat(track.pan)
            writeFloat(track.echo)
            writeFloat(track.room)
            list(track.points) { writeInt(it.bar); writeFloat(it.value) }
            list(track.clips) { clip ->
                writeInt(clip.start)
                writeUTF(clip.patternId)
                writeUTF(clip.mode.name)
                writeInt(clip.length)
                writeInt(clip.offset)
            }
        }
        list(song.markers) { marker ->
            writeInt(marker.bar)
            writeUTF(marker.name)
            writeBoolean(marker.meter != null)
            marker.meter?.let { meter(it) }
        }
        flush()
    }

    fun read(input: InputStream): Song = Reader(input.buffered(), false).song()

    /** Same v1 layout, with strict validation before external data reaches the editor. */
    fun readPortable(input: InputStream): Song = Reader(input.buffered(), true).song()

    private class Reader(private val source: BufferedInputStream, private val portable: Boolean) :
        DataInputStream(source) {
        private val patternIds = HashSet<String>()

        // Bound cumulative variable-sized allocations even when called without the archive reader.
        private var payloadLeft = 32 * 1024 * 1024

        private fun reserve(bytes: Int) {
            require(bytes <= payloadLeft)
            payloadLeft -= bytes
        }

        private fun text(copies: Boolean = false): String {
            if (!portable) return readUTF()
            // writeUTF prefixes a modified UTF-8 byte count. readUTF alone accepts
            // overlong encodings and lone UTF-16 surrogates on some runtimes.
            source.mark(2)
            val bytes = readUnsignedShort()
            require(bytes > 0 && (copies || bytes <= 64 * 3))
            reserve(bytes)
            source.reset()
            val value = readUTF()
            require(value.isNotBlank())
            var expected = 0
            value.forEachIndexed { index, c ->
                require(!c.isISOControl())
                if (c.isHighSurrogate()) require(value.getOrNull(index + 1)?.isLowSurrogate() == true)
                if (c.isLowSurrogate()) require(value.getOrNull(index - 1)?.isHighSurrogate() == true)
                expected += when (c.code) {
                    in 1..127 -> 1
                    in 128..2047 -> 2
                    else -> 3
                }
            }
            require(expected == bytes)
            // The library appends this suffix on every copy, including copies of copies.
            var length = value.length
            val suffix = " · копия"
            while (copies && length > 64 && value.startsWith(suffix, length - suffix.length)) {
                length -= suffix.length
            }
            require(length <= 64)
            return value
        }

        private fun id() = text().also { key ->
            if (portable) require(key.all {
                it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_'
            })
        }

        private fun flag() = readUnsignedByte().also { if (portable) require(it <= 1) } != 0

        private fun meter() = Meter(readInt(), readInt(), readInt()).also {
            if (portable) require(it.bpm in 50..220 && it.numerator in LoopSpec.BEAT_RANGE &&
                it.denominator in LoopSpec.DENOMINATORS)
        }

        private fun <T> list(limit: Int, item: () -> T): List<T> {
            val count = readInt()
            require(count in 0..limit)
            return List(count) { item() }
        }

        private fun <T> timeline(item: (Int) -> T): List<T> {
            var last = -1
            return list(Song.MAX_BARS) {
                val bar = readInt()
                // Shortening the project hides later entries without deleting them.
                if (portable) require(bar > last && bar < Song.MAX_BARS)
                last = bar
                item(bar)
            }
        }

        private fun beat(): Beat {
            val key = id()
            if (portable) require(patternIds.add(key))
            val title = text(copies = true)
            val length = readInt()
            val m = meter()
            val spec = LoopSpec(length, m.numerator, m.denominator)
            val kit = readInt()
            val count = readInt()
            require(count in 0..2048)
            if (portable) {
                require(kit in kits.indices && count > 0)
                reserve(count * Long.SIZE_BYTES)
            }
            var last = 0L
            val notes = LongArray(count) {
                val note = readLong()
                if (portable) {
                    val tick = note ushr 5
                    require(tick >= last && tick < spec.ticks && (note and 31).toInt() in names.indices)
                    last = tick // Simultaneous hits, even on the same pad, are valid.
                }
                note
            }
            return Beat(title, spec, notes, m.bpm, kit, key)
        }

        private fun level(low: Float = 0f, high: Float = 1f) = readFloat().also {
            if (portable) require(it.isFinite() && it in low..high)
        }

        private fun track(): Track {
            val title = text()
            val mute = flag()
            val solo = flag()
            val gain = level(high = 2f)
            val pan = level(low = -1f)
            val echo = level()
            val room = level()
            val points = timeline { GainPoint(it, level()) }
            val clips = timeline { start ->
                val key = id()
                val mode = RepeatMode.valueOf(text())
                val length = readInt()
                val offset = readInt()
                if (portable) {
                    require(key in patternIds && length in 1..Song.MAX_BARS)
                    // A linked pattern can be shortened after a split. Its old
                    // offset is retained and SongClock wraps it to the new length.
                    require(offset in 0 until LoopSpec.BAR_RANGE.last)
                }
                Clip(start, key, mode, length, offset)
            }
            if (portable) require(clips.all { it.mode != RepeatMode.End || it === clips.last() })
            return Track(title, clips, mute, solo, gain, pan, echo, room, points)
        }

        fun song(): Song {
            require(readInt() == VERSION)
            val id = id()
            val name = text()
            val bars = readInt()
            require(bars in 1..Song.MAX_BARS)
            val meter = meter()
            val region = if (flag()) Region(readInt(), readInt()) else null
            if (portable && region != null) {
                require(region.start in 0 until bars && region.end in (region.start + 1)..bars)
            }
            val patterns = list(100_000, ::beat)
            if (portable) require(id !in patternIds)
            val tracks = list(Song.MAX_TRACKS, ::track)
            require(tracks.isNotEmpty())
            val markers = timeline { Marker(it, text(), if (flag()) meter() else null) }
            if (portable) require(read() == -1)
            return Song(name, bars, meter, tracks, patterns, markers, region, id)
        }
    }
}
