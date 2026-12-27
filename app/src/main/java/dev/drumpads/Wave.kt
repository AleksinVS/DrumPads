package dev.drumpads

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN
import kotlin.math.roundToInt

/** Bounded, streaming RIFF/WAVE I/O. Call off the audio thread. Callers own the streams. */
object Wave {
    data class Sample(val rate: Int, val mono: FloatArray)

    private const val BLOCK = 4096
    private const val MAX_FILE_SIZE = 16 * 1024 * 1024
    private data class Format(
        val rate: Int, val channels: Int, val stride: Int, val bits: Int, val floating: Boolean
    )

    private fun valid(condition: Boolean, message: String = "Повреждён WAV-файл") {
        if (!condition) throw IOException(message)
    }

    private fun DataInputStream.tag() = String(ByteArray(4).also { readFully(it) }, Charsets.US_ASCII)
    private fun DataInputStream.leInt() = Integer.reverseBytes(readInt())
    private fun ByteBuffer.u16() = short.toInt() and 0xffff

    private fun readFormat(bytes: ByteArray, size: Int): Format {
        valid(size >= 16)
        val fmt = ByteBuffer.wrap(bytes).order(LITTLE_ENDIAN)
        var codec = fmt.u16()
        val channels = fmt.u16()
        val rate = fmt.int
        val bytesPerSecond = fmt.int
        val stride = fmt.u16()
        val bits = fmt.u16()
        if (codec == 0xfffe) { // WAVE_FORMAT_EXTENSIBLE with a PCM or IEEE float subtype
            valid(size >= 40 && fmt.u16() in 22..(size - 18))
            valid(fmt.u16() in 1..bits)
            fmt.int // Channel mask
            codec = fmt.int
            val suffix = byteArrayOf(0, 0, 16, 0, -128, 0, 0, -86, 0, 56, -101, 113)
            valid(suffix.all { fmt.get() == it })
        }
        valid(channels in 1..2, "Поддерживается только моно или стерео")
        valid(rate in 8000..96000, "Частота WAV должна быть от 8 до 96 кГц")
        valid(
            (codec == 1 && bits in intArrayOf(8, 16, 24, 32)) || (codec == 3 && bits == 32),
            "Нужен WAV в формате PCM 8, 16, 24, 32 бит или Float32"
        )
        valid(stride == channels * (bits / 8) && bytesPerSecond == rate * stride)
        return Format(rate, channels, stride, bits, codec == 3)
    }

    private fun ByteBuffer.value(fmt: Format): Float = when {
        fmt.floating -> float.also { valid(it.isFinite()) }.coerceIn(-1f, 1f)
        fmt.bits == 8 -> ((get().toInt() and 255) - 128) / 128f
        fmt.bits == 16 -> short / 32768f
        fmt.bits == 24 -> (u16() or (get().toInt() shl 16)) / 8388608f
        else -> int / 2147483648f
    }

    private fun decode(source: DataInputStream, size: Int, fmt: Format): Sample {
        valid(size > 0 && size % fmt.stride == 0)
        val frames = size / fmt.stride
        valid(frames <= fmt.rate * 8, "Длительность сэмпла должна быть не больше 8 секунд")
        val result = FloatArray(frames)
        val buffer = ByteBuffer.allocate(BLOCK * fmt.stride).order(LITTLE_ENDIAN)
        for (start in result.indices step BLOCK) {
            val count = minOf(BLOCK, frames - start)
            source.readFully(buffer.array(), 0, count * fmt.stride)
            buffer.rewind()
            for (i in start until start + count) {
                val left = buffer.value(fmt)
                result[i] = if (fmt.channels == 2) (left + buffer.value(fmt)) * .5f else left
            }
        }
        return Sample(fmt.rate, result)
    }

    fun read(input: InputStream): Sample {
        try {
            val source = DataInputStream(input.buffered())
            valid(source.tag() == "RIFF", "Выберите WAV-файл")
            val size = source.leInt()
            valid(size in 4..MAX_FILE_SIZE && source.tag() == "WAVE")
            var remaining = size - 4
            var format: Format? = null
            val scratch = ByteArray(4096)
            // Bound both the advertised sizes and the number of tiny metadata chunks.
            repeat(256) {
                valid(remaining >= 8)
                val tag = source.tag()
                val length = source.leInt()
                remaining -= 8
                valid(length in 0..remaining)
                if (tag == "data") {
                    return decode(source, length, format ?: throw IOException("Не найден формат WAV"))
                }
                var skip = length + (length and 1)
                valid(skip <= remaining)
                remaining -= skip
                if (tag == "fmt ") {
                    valid(format == null)
                    val bytes = minOf(40, length)
                    source.readFully(scratch, 0, bytes)
                    format = readFormat(scratch, length)
                    skip -= bytes
                }
                while (skip > 0) {
                    val block = minOf(skip, scratch.size)
                    source.readFully(scratch, 0, block)
                    skip -= block
                }
            }
            throw IOException("Слишком много секций WAV")
        } catch (e: EOFException) {
            throw IOException("Неполный WAV-файл", e)
        }
    }

    /** Fills interleaved stereo frames and writes a little-endian 16-bit PCM file. */
    fun write(output: OutputStream, rate: Int, frames: Int, fill: (FloatArray, Int) -> Unit) {
        require(rate in 8000..192000 && frames >= 0 && frames * 4L + 36 <= 0xffffffffL)
        val bytes = ByteBuffer.allocate(BLOCK * 4).order(LITTLE_ENDIAN)
        fun tag(s: String) = bytes.put(s.toByteArray(Charsets.US_ASCII))
        tag("RIFF")
        bytes.putInt(36 + frames * 4)
        tag("WAVE")
        tag("fmt ")
        bytes.putInt(16).putShort(1).putShort(2).putInt(rate).putInt(rate * 4)
        bytes.putShort(4).putShort(16)
        tag("data")
        bytes.putInt(frames * 4)
        output.write(bytes.array(), 0, 44)
        val pcm = FloatArray(BLOCK * 2)
        for (start in 0 until frames step BLOCK) {
            val count = minOf(BLOCK, frames - start)
            fill(pcm, count)
            bytes.rewind()
            for (i in 0 until count * 2) {
                val x = if (pcm[i].isFinite()) pcm[i].coerceIn(-1f, 1f) else 0f
                bytes.putShort((x * 32768f).roundToInt().coerceAtMost(32767).toShort())
            }
            output.write(bytes.array(), 0, count * 4)
        }
    }
}
