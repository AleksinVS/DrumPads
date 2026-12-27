package dev.drumpads

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AtomicFile
import androidx.compose.runtime.*
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executors

internal object SongNative {
    init { System.loadLibrary("drumpads") }
    external fun create(): Long
    external fun sample(id: Long, pad: Int, rate: Int, data: FloatArray): Boolean
    external fun hit(id: Long, track: Int, pad: Int, kit: Int, gain: Float, pan: Float, pitch: Float)
    external fun mix(id: Long, track: Int, gain: Float, pan: Float, echo: Float, room: Float)
    external fun render(id: Long, output: FloatArray, offset: Int, frames: Int)
    external fun reset(id: Long)
    external fun close(id: Long)
}

/** All positions are absolute stereo frames at 48 kHz. Only the worker calls JNI. */
internal class SongRenderer(
    val clock: SongClock, private val levels: List<Level>, val region: Region
) : Closeable {
    private val id = SongNative.create().also { check(it != 0L) }
    private var frame = clock.frames[region.start]
    private var bar = region.start
    private var events = emptyList<SongClock.Strike>()
    private var next = 0
    private var mixedUntil = -1L
    val frames = clock.frames[region.end] - clock.frames[region.start]
    @Volatile var tracks = clock.song.tracks

    fun loadSamples(directory: File) {
        for (pad in levels.indices) {
            val file = AtomicFile(File(directory, "pad-$pad.wav"))
            if (!file.baseFile.exists()) continue
            val sample = file.openRead().use { Wave.read(it) }
            check(SongNative.sample(id, pad, sample.rate, sample.mono))
        }
    }

    private fun mix() {
        val current = tracks
        val solo = current.any { it.solo }
        val position = clock.position(frame)
        current.forEachIndexed { index, track ->
            val volume = if (track.mute || (solo && !track.solo)) 0f else track.gainAt(position)
            SongNative.mix(id, index, volume, track.pan, track.echo, track.room)
        }
        mixedUntil = frame + 256
    }

    fun render(output: FloatArray, count: Int) {
        var offset = 0
        while (offset < count) {
            if (frame == clock.frames[region.end]) {
                bar = region.start
                frame = clock.frames[bar]
            } else if (frame == clock.frames[bar + 1]) {
                bar++
            }
            if (frame == clock.frames[bar]) {
                events = clock.strikes(bar)
                next = 0
                mixedUntil = frame
            }
            if (frame >= mixedUntil) mix()
            while (next < events.size && events[next].frame == frame) {
                val hit = events[next++]
                val level = levels[hit.pad]
                SongNative.hit(id, hit.track, hit.pad, hit.kit, level.gain, level.pan, level.pitch)
            }
            val boundary = minOf(clock.frames[bar + 1], events.getOrNull(next)?.frame ?: Long.MAX_VALUE, mixedUntil)
            val n = minOf(count - offset, (boundary - frame).toInt())
            check(n > 0)
            SongNative.render(id, output, offset, n)
            frame += n
            offset += n
        }
    }

    override fun close() = SongNative.close(id)
}

internal class SongAudio(private val context: Context, private val message: (String) -> Unit) {
    var sampleDirectory = context.filesDir
    private val main = Handler(Looper.getMainLooper())
    private val audio = Executors.newSingleThreadExecutor()
    @Volatile private var generation = 0
    @Volatile private var active: SongRenderer? = null
    var playing by mutableStateOf(false)
        private set
    var head by mutableStateOf<Float?>(null)
        private set
    var exporting by mutableStateOf(false)
        private set

    fun stop() {
        ++generation
        playing = false
        head = null
    }
    fun mix(tracks: List<Track>) { active?.tracks = tracks }

    fun play(song: Song, levels: List<Level>, start: Int) {
        if (exporting) return
        val samples = sampleDirectory
        stop()
        playing = true
        val token = generation
        val region = song.region ?: Region(start.coerceIn(0, song.bars - 1), song.bars)
        head = region.start.toFloat()
        audio.execute {
            try {
                if (token != generation) return@execute
                SongRenderer(SongClock(song), levels, region).use { renderer ->
                    active = renderer
                    renderer.loadSamples(samples)
                    if (token == generation) stream(renderer, token, song.region != null)
                }
            } catch (e: Exception) {
                main.post { if (token == generation) message("Ошибка воспроизведения. " + e.message.orEmpty()) }
            } finally {
                active = null
                main.post { if (token == generation) stop() }
            }
        }
    }

    private fun stream(renderer: SongRenderer, token: Int, repeat: Boolean) {
        val mask = AudioFormat.CHANNEL_OUT_STEREO
        val pcm = AudioFormat.ENCODING_PCM_FLOAT
        val buffer = maxOf(16384, AudioTrack.getMinBufferSize(48000, mask, pcm))
        val track = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(pcm).setSampleRate(48000).setChannelMask(mask).build())
            .setBufferSizeInBytes(buffer).setTransferMode(AudioTrack.MODE_STREAM).build()
        try {
            val block = FloatArray(2048)
            var remaining = renderer.frames
            var last = 0L
            val begin = renderer.clock.frames[renderer.region.start]
            track.play()
            while (token == generation && (repeat || remaining > 0L)) {
                val count = if (repeat) 1024 else minOf(remaining, 1024L).toInt()
                renderer.render(block, count)
                var wrote = 0
                while (wrote < count * 2 && token == generation) {
                    val result = track.write(block, wrote, count * 2 - wrote, AudioTrack.WRITE_BLOCKING)
                    check(result > 0) { "Не удалось передать звук" }
                    wrote += result
                }
                remaining -= count
                val now = SystemClock.uptimeMillis()
                if (now - last >= 30L) {
                    val read = track.playbackHeadPosition.toLong() and 0xffffffffL
                    val position = renderer.clock.position(begin + read % renderer.frames)
                    main.post { if (generation == token) head = position }
                    last = now
                }
            }
            val deadline = SystemClock.uptimeMillis() + 1500
            while (generation == token && SystemClock.uptimeMillis() < deadline &&
                (track.playbackHeadPosition.toLong() and 0xffffffffL) < renderer.frames) SystemClock.sleep(10)
            track.pause()
            track.flush()
        } finally {
            track.release()
        }
    }

    fun export(song: Song, levels: List<Level>, uri: Uri) {
        if (exporting) return
        val samples = sampleDirectory
        stop()
        exporting = true
        audio.execute {
            try {
                val clock = SongClock(song)
                require(clock.frames.last() <= (0xffffffffL - 36) / 4) {
                    "WAV больше 4 ГБ. Уменьшите число тактов."
                }
                SongRenderer(clock, levels, Region(0, song.bars)).use { renderer ->
                    renderer.loadSamples(samples)
                    val stream = context.contentResolver.openOutputStream(uri, "wt") ?: error("Нет доступа к WAV")
                    stream.buffered().use { Wave.write(it, 48000, renderer.frames.toInt(), renderer::render) }
                }
                main.post { message("Композиция сохранена в WAV") }
            } catch (e: Exception) {
                main.post { message("Ошибка экспорта. " + e.message.orEmpty()) }
            } finally {
                main.post { exporting = false }
            }
        }
    }
    fun dispose() { stop(); audio.shutdown() }
}
