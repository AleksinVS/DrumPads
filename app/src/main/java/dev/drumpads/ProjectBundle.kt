package dev.drumpads

import java.io.*
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.CheckedOutputStream

/** No device settings, credentials or file paths are part of a portable project. */
internal data class EditorState(
    val count: Int, val kit: Int, val levels: List<Level>, val bpm: Int,
    val loop: LoopSpec, val notes: LongArray, val editing: String? = null
)

internal data class PortableProject(val song: Song, val editor: EditorState)

/**
 * The .drumpads stream contains a versioned song, editor, pad-numbered original
 * WAV files and a CRC32. Lengths are bounded before any allocation or copy.
 * Files are never named by data read from the archive.
 */
internal object ProjectBundle {
    private const val MAGIC = 0x4452554d50414453L // DRUMPADS
    private const val VERSION = 1
    private const val PADS = 25
    private const val MAX_SONG = 32 * 1024 * 1024
    private const val MAX_WAVE = 16 * 1024 * 1024

    private class SizeCounter : OutputStream() {
        var size = 0
        override fun write(b: Int) { add(1) }
        override fun write(b: ByteArray, off: Int, len: Int) { add(len) }
        private fun add(len: Int) {
            require(len <= MAX_SONG - size) { "Данные композиции превышают 32 МБ" }
            size += len
        }
    }

    private class SongInput(val stream: InputStream, var left: Int) : InputStream() {
        override fun read(): Int {
            if (left == 0) return -1
            val b = stream.read()
            if (b < 0) throw EOFException()
            left--
            return b
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (left == 0) return -1
            val n = stream.read(b, off, minOf(left, len))
            if (n < 0) throw EOFException()
            left -= n
            return n
        }
    }

    private fun copy(input: InputStream, output: OutputStream, bytes: Int) {
        require(bytes in 1..MAX_WAVE)
        var left = bytes
        val buf = ByteArray(32768)
        while (left > 0) {
            val n = input.read(buf, 0, minOf(left, buf.size))
            if (n <= 0) throw EOFException()
            output.write(buf, 0, n)
            left -= n
        }
    }

    fun write(output: OutputStream, song: Song, editor: EditorState, samples: File) {
        val crc = CRC32()
        val out = DataOutputStream(CheckedOutputStream(output.buffered(), crc))
        out.writeLong(MAGIC)
        out.writeInt(VERSION)
        // Count using the actual encoder. No entire-project byte array is needed.
        val counter = SizeCounter()
        SongFile.write(counter, song)
        out.writeInt(counter.size)
        SongFile.write(out, song)
        require(editor.levels.size == PADS)
        out.writeInt(editor.count)
        out.writeInt(editor.kit)
        editor.levels.forEach {
            out.writeFloat(it.gain)
            out.writeFloat(it.pan)
            out.writeFloat(it.pitch)
        }
        out.writeInt(editor.bpm)
        out.writeInt(editor.loop.bars)
        out.writeInt(editor.loop.numerator)
        out.writeInt(editor.loop.denominator)
        out.writeInt(editor.notes.size)
        editor.notes.forEach { out.writeLong(it) }
        out.writeUTF(editor.editing.orEmpty())
        val pads = (0 until PADS).filter { File(samples, "pad-$it.wav").isFile }
        out.writeInt(pads.size)
        for (pad in pads) {
            val file = File(samples, "pad-$pad.wav")
            val size = file.length()
            require(size in 1..MAX_WAVE.toLong())
            out.writeInt(pad)
            out.writeInt(size.toInt())
            file.inputStream().use {
                copy(it, out, size.toInt())
                check(it.read() == -1)
            }
        }
        out.writeLong(crc.value)
        out.flush()
    }

    /** Caller owns the stream. The destination must be a fresh, private directory. */
    fun read(input: InputStream, samples: File): PortableProject {
        require(!samples.exists() && samples.mkdirs())
        try {
            val crc = CRC32()
            val src = DataInputStream(CheckedInputStream(input.buffered(), crc))
            require(src.readLong() == MAGIC) { "Выберите файл проекта .drumpads" }
            require(src.readInt() == VERSION) { "Версия файла не поддерживается" }
            val length = src.readInt()
            require(length in 1..MAX_SONG)
            val section = SongInput(src, length)
            val song = SongFile.readPortable(section)
            require(section.left == 0)
            val count = src.readInt()
            val kit = src.readInt()
            require(count in 1..PADS && kit in 0..2)
            val levels = List(PADS) {
                val value = Level(src.readFloat(), src.readFloat(), src.readFloat())
                require(value.gain in 0f..2f && value.pan in -1f..1f && value.pitch in -24f..24f)
                value
            }
            val bpm = src.readInt()
            val loop = LoopSpec(src.readInt(), src.readInt(), src.readInt())
            val size = src.readInt()
            require(bpm in 50..220 && size in 0..2048)
            var last = 0L
            val notes = LongArray(size) {
                val note = src.readLong()
                val tick = note ushr 5
                require(tick >= last && tick < loop.ticks && (note and 31L) < PADS)
                last = tick
                note
            }
            val editing = src.readUTF().ifEmpty { null }
            require(editing == null || song.patterns.any { it.id == editing })
            val total = src.readInt()
            require(total in 0..PADS)
            repeat(total) {
                val pad = src.readInt()
                require(pad in 0 until PADS)
                val file = File(samples, "pad-$pad.wav")
                require(file.createNewFile())
                file.outputStream().use { copy(src, it, src.readInt()) }
                file.inputStream().use { Wave.read(it) }
            }
            val checksum = crc.value
            require(src.readLong() == checksum && src.read() == -1) { "Контрольная сумма проекта не совпала" }
            return PortableProject(song, EditorState(count, kit, levels, bpm, loop, notes, editing))
        } catch (e: Exception) {
            discard(samples)
            throw e
        }
    }

    fun discard(directory: File) {
        for (pad in 0 until PADS) File(directory, "pad-$pad.wav").delete()
        directory.delete()
    }
}
