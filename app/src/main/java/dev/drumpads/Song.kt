package dev.drumpads

import java.util.UUID
import kotlin.math.roundToLong

internal fun newId() = UUID.randomUUID().toString()

// Keep names portable, including pasted text and emoji at the length limit.
internal fun String.projectLabel(limit: Int = 64) = take(limit)
    .dropLastWhile { it.isHighSurrogate() }
    .map { if (it.isISOControl()) ' ' else it }.joinToString("")

internal data class Beat(
    val title: String, val loop: LoopSpec, val notes: LongArray, val bpm: Int, val kit: Int,
    val id: String = newId()
) {
    fun asTemplate() = BeatTemplate("", title, bpm, loop, notes)
}

internal enum class RepeatMode(val label: String) {
    Once("Один раз"), Times("Несколько раз"), Next("До следующего клипа"),
    End("До конца композиции"), Range("Задать длину")
}

internal data class Clip(
    val start: Int, val patternId: String, val mode: RepeatMode = RepeatMode.Once,
    val length: Int = 1, val offset: Int = 0
)

internal data class GainPoint(val bar: Int, val value: Float)
internal data class Track(
    val name: String, val clips: List<Clip> = emptyList(),
    val mute: Boolean = false, val solo: Boolean = false,
    val gain: Float = 1f, val pan: Float = 0f, val echo: Float = 0f, val room: Float = 0f,
    val points: List<GainPoint> = emptyList()
) {
    // Points are multipliers of the fader. The implicit first point is unity.
    fun gainAt(position: Float): Float {
        var from = 0
        var value = 1f
        for (point in points) {
            if (point.bar > position) {
                val t = (position - from) / (point.bar - from)
                return gain * (value + t * (point.value - value))
            }
            from = point.bar
            value = point.value
        }
        return gain * value
    }
}

internal data class Meter(val bpm: Int, val numerator: Int, val denominator: Int) {
    val signature get() = "$numerator/$denominator"
    val quarterNotes get() = numerator * 4.0 / denominator
}

internal data class Marker(val bar: Int, val name: String, val meter: Meter? = null)
internal data class Region(val start: Int, val end: Int)

internal data class Song(
    val name: String = "Новая композиция", val bars: Int = 32,
    val meter: Meter = Meter(120, 4, 4),
    val tracks: List<Track> = listOf(Track("Основа"), Track("Ритм"), Track("Сбивки")),
    val patterns: List<Beat> = emptyList(), val markers: List<Marker> = emptyList(),
    val region: Region? = null, val id: String = newId()
) {
    companion object {
        const val MAX_TRACKS = 16
        const val MAX_BARS = 2048
    }
    fun pattern(clip: Clip) = patterns.first { it.id == clip.patternId }
    fun meterAt(bar: Int) = markers.lastOrNull { it.bar <= bar && it.meter != null }?.meter ?: meter

    // A later clip takes over this lane. Shortening a project only moves its end
    // marker. Clips, source notes and automation past the marker are retained.
    private fun lengthOf(clip: Clip) = when (clip.mode) {
            RepeatMode.Once -> pattern(clip).loop.bars
            RepeatMode.Times -> pattern(clip).loop.bars * clip.length
            RepeatMode.Range -> clip.length
            RepeatMode.Next, RepeatMode.End -> MAX_BARS
        }

    fun endOf(track: Track, clip: Clip): Int {
        val boundary = track.clips.firstOrNull { it.start > clip.start }?.start ?: bars
        return minOf(bars, boundary, clip.start + lengthOf(clip))
    }

    fun clipAt(track: Track, bar: Int): Clip? = track.clips.lastOrNull { it.start <= bar }
        ?.takeIf { endOf(track, it) > bar }

    fun withTrack(index: Int, track: Track) =
        copy(tracks = tracks.mapIndexed { i, old -> if (i == index) track else old })

    fun withBeat(beat: Beat): Song {
        val existing = patterns.any { it.id == beat.id }
        return copy(patterns = if (existing) patterns.map { if (it.id == beat.id) beat else it } else patterns + beat)
    }

    fun place(index: Int, clip: Clip, old: Clip? = null): Song {
        val track = tracks[index]
        require(clip.start in 0 until bars && clip.length in 1..MAX_BARS)
        val rest = track.clips.filterNot { it == old }
        require(rest.none { it.start == clip.start })
        val clips = (rest + clip).sortedBy { it.start }.mapIndexed { i, item ->
            if (item.mode == RepeatMode.End && i < rest.size) item.copy(mode = RepeatMode.Next) else item
        }
        return withTrack(index, track.copy(clips = clips))
    }

    fun without(index: Int, clip: Clip) =
        withTrack(index, tracks[index].copy(clips = tracks[index].clips - clip))

    fun split(index: Int, clip: Clip, at: Int): Song {
        val end = endOf(tracks[index], clip)
        require(at in (clip.start + 1) until end)
        val left = clip.copy(mode = RepeatMode.Range, length = at - clip.start)
        val right = clip.copy(start = at, offset = (clip.offset + at - clip.start) % pattern(clip).loop.bars,
            mode = when (clip.mode) {
                RepeatMode.Next, RepeatMode.End -> clip.mode
                else -> RepeatMode.Range
            }, length = (lengthOf(clip) - (at - clip.start)).coerceAtMost(MAX_BARS))
        return place(index, left, clip).place(index, right)
    }

    fun unlink(index: Int, clip: Clip): Song {
        val source = pattern(clip)
        val copy = source.copy(id = newId(), title = source.title + " · копия", notes = source.notes.copyOf())
        return withBeat(copy).place(index, clip.copy(patternId = copy.id), clip)
    }
}

// One clock for live playback and WAV. Round cumulative time, never individual
// beat lengths. The song stores references only. Expand just the current bar.
internal class SongClock(val song: Song) {
    val frames = LongArray(song.bars + 1)
    init {
        var time = 0.0
        for (bar in 0 until song.bars) {
            val meter = song.meterAt(bar)
            time += 60.0 * 48000 * meter.quarterNotes / meter.bpm
            frames[bar + 1] = time.roundToLong()
        }
    }

    fun position(frame: Long): Float {
        val index = frames.binarySearch(frame)
        if (index >= 0) return index.toFloat()
        val bar = (-index - 2).coerceIn(0, song.bars - 1)
        return bar + (frame - frames[bar]).toFloat() / (frames[bar + 1] - frames[bar])
    }

    data class Strike(val frame: Long, val track: Int, val pad: Int, val kit: Int)
    fun strikes(bar: Int): List<Strike> {
        val list = ArrayList<Strike>()
        val span = frames[bar + 1] - frames[bar]
        song.tracks.forEachIndexed { index, track ->
            val clip = song.clipAt(track, bar) ?: return@forEachIndexed
            val pattern = song.pattern(clip)
            val sourceBar = (bar - clip.start + clip.offset) % pattern.loop.bars
            val sourceDuration = pattern.loop.ticks / pattern.loop.bars
            val first = sourceBar * sourceDuration
            for (note in pattern.notes) {
                val relative = (note ushr 5) - first
                if (relative < 0L) continue
                if (relative >= sourceDuration) break
                // Each source bar fits one project bar, also across meter changes.
                val offset = ((relative * span + sourceDuration / 2) / sourceDuration).coerceAtMost(span - 1)
                list.add(Strike(frames[bar] + offset, index, (note and 31).toInt(), pattern.kit))
            }
        }
        list.sortBy { it.frame }
        return list
    }
}
