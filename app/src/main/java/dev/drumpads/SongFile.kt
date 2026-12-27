package dev.drumpads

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

    private fun DataInputStream.meter() = Meter(readInt(), readInt(), readInt())
    private fun <T> DataOutputStream.list(items: List<T>, item: DataOutputStream.(T) -> Unit) {
        writeInt(items.size)
        items.forEach { item(it) }
    }
    private fun <T> DataInputStream.list(limit: Int, item: DataInputStream.() -> T): List<T> {
        val count = readInt()
        require(count in 0..limit)
        return List(count) { item() }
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

    fun read(input: InputStream): Song = with(DataInputStream(input.buffered())) {
        require(readInt() == VERSION)
        val id = readUTF()
        val name = readUTF()
        val bars = readInt()
        require(bars in 1..Song.MAX_BARS)
        val meter = meter()
        val region = if (readBoolean()) Region(readInt(), readInt()) else null
        val patterns = list(100_000) {
            val key = readUTF()
            val title = readUTF()
            val length = readInt()
            val m = meter()
            val kit = readInt()
            val count = readInt()
            require(count in 0..2048)
            Beat(title, LoopSpec(length, m.numerator, m.denominator), LongArray(count) { readLong() }, m.bpm, kit, key)
        }
        val tracks = list(Song.MAX_TRACKS) {
            val title = readUTF()
            val mute = readBoolean()
            val solo = readBoolean()
            val gain = readFloat()
            val pan = readFloat()
            val echo = readFloat()
            val room = readFloat()
            val points = list(Song.MAX_BARS) { GainPoint(readInt(), readFloat()) }
            val clips = list(Song.MAX_BARS) { Clip(readInt(), readUTF(), RepeatMode.valueOf(readUTF()), readInt(), readInt()) }
            Track(title, clips, mute, solo, gain, pan, echo, room, points)
        }
        val markers = list(Song.MAX_BARS) {
            Marker(readInt(), readUTF(), if (readBoolean()) meter() else null)
        }
        require(tracks.isNotEmpty())
        Song(name, bars, meter, tracks, patterns, markers, region, id)
    }
}
