package dev.drumpads

import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import kotlin.math.floor
import kotlin.math.roundToInt

private data class TimelineSize(
    val width: Float, val height: Float, val dp: Float, val font: Float,
    val bars: Int, val rows: Int, val markers: Boolean
) {
    val compact = height < 240 * dp
    val labels = minOf(103 * dp, width * .32f)
    val ruler = minOf((if (markers) 47 else 33) * dp, height * .38f)
    val row = (if (compact) 49 else 64) * dp
    val sheet = width - labels
    val visibleRows = (height - ruler) / row
}

// Offsets are measured in bars and rows. No giant scrollable layout is allocated
// even for the longest song at maximum zoom.
private class TimelineView(leftBar: Float = 0f, topTrack: Float = 0f, zoom: Float = 66f) {
    var left by mutableFloatStateOf(leftBar)
    var top by mutableFloatStateOf(topTrack)
    var barDp by mutableFloatStateOf(zoom)
    var follow = true
    var drag by mutableStateOf<ClipDrag?>(null)

    fun barWidth(s: TimelineSize) = barDp * s.dp
    fun barAt(s: TimelineSize, x: Float) = left + (x - s.labels) / barWidth(s)
    fun rowAt(s: TimelineSize, y: Float) = floor(top + (y - s.ruler) / s.row).toInt()

    fun clamp(s: TimelineSize) {
        left = left.coerceIn(0f, (s.bars - s.sheet / barWidth(s)).coerceAtLeast(0f))
        top = top.coerceIn(0f, (s.rows - s.visibleRows).coerceAtLeast(0f))
    }

    fun showBar(s: TimelineSize, bar: Int) {
        val visible = s.sheet / barWidth(s)
        if (bar < left || bar + 1 > left + visible + .001f) {
            left = bar - (visible - 1).coerceAtLeast(0f) * .25f
        }
        clamp(s)
    }

    fun transform(s: TimelineSize, center: Offset, pan: Offset, zoom: Float) {
        follow = false
        val anchor = center.x.coerceAtLeast(s.labels)
        val position = barAt(s, anchor)
        barDp = (barDp * zoom).coerceIn(28f, 160f)
        left = position - (anchor + pan.x - s.labels) / barWidth(s)
        top -= pan.y / s.row
        clamp(s)
    }

    companion object {
        val saver = listSaver<TimelineView, Float>(
            save = { listOf(it.left, it.top, it.barDp) },
            restore = { TimelineView(it[0], it[1], it[2]) }
        )
    }
}

private data class ClipDrag(
    val track: Int, val clip: Clip, val end: Int, val resize: Boolean,
    val anchor: Float, val x: Float, val moving: Boolean = false
) {
    fun target(song: Song, finger: Float): Int {
        val delta = (finger - anchor).roundToInt()
        if (!resize) return (clip.start + delta).coerceIn(0, song.bars - 1)
        val next = song.tracks[track].clips.firstOrNull { it.start > clip.start }
        return (end + delta).coerceIn(clip.start + 1, minOf(next?.start ?: song.bars, song.bars))
    }
}

@Composable
internal fun Timeline(
    song: Song, trackIndex: Int, bar: Int, playhead: Float?,
    onSelect: (Int, Int) -> Unit, onMixer: (Int) -> Unit, onEdit: (Int, Clip) -> Unit,
    onMove: (Int, Clip, Int) -> Unit, onResize: (Int, Clip, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val view = rememberSaveable(song.id, saver = TimelineView.saver) { TimelineView() }
    val currentTrack by rememberUpdatedState(trackIndex)
    val select by rememberUpdatedState(onSelect)
    val mixer by rememberUpdatedState(onMixer)
    val edit by rememberUpdatedState(onEdit)
    val move by rememberUpdatedState(onMove)
    val resize by rememberUpdatedState(onResize)
    val haptics = LocalHapticFeedback.current
    val painter = remember(song) { SongPainter(song) }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val s = TimelineSize(
            constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat(), density.density,
            density.density * density.fontScale.coerceIn(.9f, 1.25f), song.bars,
            song.tracks.size, song.markers.any { it.bar in 0 until song.bars }
        )
        LaunchedEffect(s, trackIndex, bar) {
            if (trackIndex < view.top || trackIndex + 1 > view.top + s.visibleRows) {
                view.top = trackIndex - (s.visibleRows - 1).coerceAtLeast(0f) / 2
            }
            view.showBar(s, bar)
        }
        LaunchedEffect(playhead?.toInt()) {
            if (playhead == null) view.follow = true
            else if (view.follow) view.showBar(s, playhead.toInt())
        }
        // Continue a long move even when the finger is stationary at the edge.
        LaunchedEffect(view.drag?.moving, s) {
            if (view.drag?.moving != true) return@LaunchedEffect
            val edge = minOf(26 * s.dp, s.sheet / 4).coerceAtLeast(1f)
            var last = withFrameNanos { it }
            while (view.drag != null) {
                val now = withFrameNanos { it }
                val x = view.drag?.x ?: break
                val speed = when {
                    x < s.labels + edge -> (x - s.labels - edge) / edge
                    x > s.width - edge -> (x - s.width + edge) / edge
                    else -> 0f
                }
                view.left += speed.coerceIn(-1f, 1f) * 5 * (now - last).coerceAtMost(50_000_000L) / 1e9f
                view.clamp(s)
                last = now
            }
        }
        val gestures = Modifier.pointerInput(song, s) {
            var lastTap = 0L
            var lastClip: Clip? = null
            var lastTrack = -1
            awaitEachGesture {
                val down = awaitFirstDown()
                val start = down.position
                val lane = if (start.y < s.ruler) -1 else view.rowAt(s, start.y)
                val at = view.barAt(s, start.x)
                val cell = floor(at).toInt()
                val track = song.tracks.getOrNull(lane)
                val clip = if (track != null && start.x >= s.labels && cell in 0 until song.bars)
                    song.clipAt(track, cell) else null
                val slop = viewConfiguration.touchSlop
                down.consume()
                var panning = false
                try {
                    // Resolve scrolling vs. long-press editing before claiming a clip.
                    val first = if (clip == null) awaitPointerEvent() else {
                        withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            var event: PointerEvent
                            do {
                                event = awaitPointerEvent()
                                val p = event.changes.first()
                            } while (event.changes.size == 1 && p.pressed && !p.isConsumed &&
                                (p.position - start).getDistance() <= slop)
                            event
                        }
                    }
                    if (first == null && clip != null && track != null) {
                        val end = song.endOf(track, clip)
                        val handle = minOf(17 * s.dp, (end - clip.start) * view.barWidth(s) * .4f)
                        val right = (end - at) * view.barWidth(s) <= handle
                        view.drag = ClipDrag(lane, clip, end, right, at, start.x)
                        view.follow = false
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                    var event = first ?: awaitPointerEvent()
                    while (event.changes.none { it.isConsumed }) {
                        val p = event.changes.first()
                        val drag = view.drag
                        if (event.changes.none { it.pressed }) {
                            val double = lastTrack == lane && lastClip == clip &&
                                down.uptimeMillis - lastTap in 0..viewConfiguration.doubleTapTimeoutMillis
                            lastClip = null
                            when {
                                drag != null -> {
                                    val target = drag.target(song, view.barAt(s, p.position.x))
                                    when {
                                        drag.resize && target != drag.end -> resize(lane, drag.clip, target)
                                        !drag.resize && target != drag.clip.start -> move(lane, drag.clip, target)
                                        else -> select(lane, cell)
                                    }
                                }
                                panning -> Unit
                                start.x < s.labels -> if (track != null) mixer(lane)
                                cell !in 0 until song.bars -> Unit
                                start.y < s.ruler -> select(currentTrack, cell)
                                track == null -> Unit
                                clip != null && double -> edit(lane, clip)
                                else -> {
                                    select(lane, cell)
                                    lastTrack = lane
                                    lastClip = clip
                                    lastTap = p.uptimeMillis
                                }
                            }
                            p.consume()
                            break
                        }
                        if (event.changes.size > 1) view.drag = null
                        if (drag != null && event.changes.size == 1) {
                            view.drag = drag.copy(x = p.position.x,
                                moving = drag.moving || (p.position - start).getDistance() > slop)
                        } else if (panning || event.changes.size > 1 || (p.position - start).getDistance() > slop) {
                            panning = true
                            val pivot = event.calculateCentroid(useCurrent = false)
                            if (pivot != Offset.Unspecified) {
                                view.transform(s, pivot, event.calculatePan(), event.calculateZoom())
                            }
                        }
                        event.changes.forEach { it.consume() }
                        event = awaitPointerEvent()
                    }
                } finally {
                    view.drag = null
                }
            }
        }
        Canvas(Modifier.fillMaxSize().clipToBounds().then(gestures).semantics {
            contentDescription = "Аранжировка"
            val track = song.tracks.getOrNull(trackIndex)
            stateDescription = "${track?.name.orEmpty()}, такт ${bar + 1} из ${song.bars}"
            customActions = buildList {
                if (bar > 0) add(CustomAccessibilityAction("Предыдущий такт") { select(trackIndex, bar - 1); true })
                if (bar + 1 < song.bars) add(CustomAccessibilityAction("Следующий такт") { select(trackIndex, bar + 1); true })
                if (trackIndex > 0) add(CustomAccessibilityAction("Предыдущая дорожка") { select(trackIndex - 1, bar); true })
                if (trackIndex + 1 < song.tracks.size) add(CustomAccessibilityAction("Следующая дорожка") { select(trackIndex + 1, bar); true })
                if (track != null) {
                    add(CustomAccessibilityAction("Микшер дорожки") { mixer(trackIndex); true })
                    song.clipAt(track, bar)?.let {
                        add(CustomAccessibilityAction("Изменить паттерн") { edit(trackIndex, it); true })
                    }
                }
            }
        }) {
            drawIntoCanvas { painter.draw(it.nativeCanvas, s, view, trackIndex, bar, playhead) }
        }
    }
}

private val laneColors = intArrayOf(
    0xffff865c.toInt(), 0xff8cd4c2.toInt(), 0xffaca3fa.toInt(), 0xfff8ce63.toInt(),
    0xff84bbff.toInt(), 0xfffa99b7.toInt()
)
private val ivory = 0xfff4f4ef.toInt()
private val steel = 0xffadb0b5.toInt()
private val clipInkColor = 0xff151719.toInt()
private val flag = 0xfff8ce63.toInt()

// Each miniature shows strike density in sixteen bins per source bar. This
// is only a preview; events keep their exact timestamps in the pattern.
private class ClipInk(beat: Beat) {
    val title = beat.title
    val activity = Array(beat.loop.bars) { IntArray(16) }
    init {
        val duration = beat.loop.ticks / beat.loop.bars
        for (note in beat.notes) {
            val tick = note ushr 5
            if (tick >= beat.loop.ticks) continue
            activity[(tick / duration).toInt()][((tick % duration) * 16 / duration).toInt()]++
        }
    }
}

private class SongPainter(val song: Song) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
    private val clips = song.patterns.associate { it.id to ClipInk(it) }
    private val marks = song.markers.filter { it.bar in 0 until song.bars }.sortedBy { it.bar }
    private val solo = song.tracks.any { it.solo }

    private fun AndroidCanvas.box(
        x: Float, y: Float, right: Float, bottom: Float, color: Int, radius: Float = 0f
    ) {
        paint.color = color
        if (radius > 0) drawRoundRect(x, y, right, bottom, radius, radius, paint)
        else drawRect(x, y, right, bottom, paint)
    }

    private fun AndroidCanvas.label(
        value: String, x: Float, y: Float, width: Float, size: Float, color: Int
    ) {
        if (width <= 0) return
        text.textSize = size
        text.color = color
        val fit = TextUtils.ellipsize(value, text, width, TextUtils.TruncateAt.END)
        drawText(fit, 0, fit.length, x, y - (text.ascent() + text.descent()) / 2, text)
    }

    fun draw(
        canvas: AndroidCanvas, s: TimelineSize, view: TimelineView,
        selected: Int, bar: Int, playhead: Float?
    ): Unit = with(canvas) {
        val dp = s.dp
        val unit = view.barWidth(s)
        val origin = s.labels - view.left * unit
        val first = view.left.toInt()
        val last = minOf(song.bars - 1, (view.left + s.sheet / unit).toInt())
        val drag = view.drag
        val target = drag?.target(song, view.barAt(s, drag.x))
        val focus = drag?.track ?: selected
        val cursor = if (drag == null) bar else if (drag.resize) drag.clip.start else target ?: bar
        val cursorX = origin + cursor * unit
        drawColor(0xff17191b.toInt())
        save()
        clipRect(s.labels, 0f, s.width, s.height)
        box(s.labels, 0f, s.width, s.ruler, 0xff222529.toInt())
        song.region?.let { r ->
            val start = origin + r.start * unit
            val end = origin + minOf(song.bars, r.end) * unit
            if (start < end) {
                box(start, 0f, end, s.height, 0x108cd4c2)
                box(start, 0f, end, 3 * dp, 0xff8cd4c2.toInt())
            }
        }
        box(cursorX, 0f, cursorX + unit, s.height, 0x15ffffff)
        for (i in first..last) {
            val x = origin + i * unit
            val strong = i % 4 == 0
            box(x, s.ruler - 5 * dp, x + dp, s.height, if (strong) 0x36ffffff else 0x14ffffff)
            if (unit >= 80 * dp) box(x + unit / 2, s.ruler, x + unit / 2 + dp, s.height, 0x0cffffff)
            val number = (i + 1).toString()
            val size = minOf(11 * s.font, (unit - 5 * dp) / (number.length * .62f))
            label(number, x + 3 * dp, s.ruler - 14 * dp, unit - 4 * dp, size,
                if (i == cursor) laneColors[0] else if (strong) ivory else steel)
        }
        val right = origin + song.bars * unit
        if (right < s.width) box(right, 0f, s.width, s.height, 0xff111315.toInt())
        for ((i, mark) in marks.withIndex()) {
            val x = origin + mark.bar * unit
            val end = minOf(s.width, origin + (marks.getOrNull(i + 1)?.bar ?: song.bars) * unit)
            if (x >= s.width || end <= s.labels) continue
            box(x, 4 * dp, x + 2 * dp, s.ruler, flag)
            box(x, s.ruler, x + dp, s.height, 0x55f8ce63)
            val title = mark.name + (mark.meter?.let { "  ${it.signature} · ${it.bpm}" } ?: "")
            label(title, x + 5 * dp, 13 * dp, end - x - 8 * dp, 10 * s.font, flag)
        }
        restore()
        box(0f, 0f, s.labels, s.ruler, 0xff222529.toInt())
        label("Дорожки", 8 * dp, s.ruler / 2, s.labels - 10 * dp, 12 * s.font, ivory)
        save()
        clipRect(0f, s.ruler, s.width, s.height)
        song.tracks.forEachIndexed { index, track ->
            val top = s.ruler + (index - view.top) * s.row
            val bottom = top + s.row
            if (bottom < s.ruler || top >= s.height) return@forEachIndexed
            val tint = laneColors[index % laneColors.size]
            val silent = track.mute || (solo && !track.solo)
            val active = index == focus
            val edit = drag?.takeIf { it.track == index }
            val conflict = edit != null && !edit.resize &&
                track.clips.any { it != edit.clip && it.start == target }
            val lane = if (edit != null && target != null && !conflict) {
                val changed = if (edit.resize) edit.clip.copy(
                    mode = RepeatMode.Range, length = target - edit.clip.start
                ) else edit.clip.copy(start = target)
                track.copy(clips = (track.clips - edit.clip + changed).sortedBy { it.start })
            } else track
            box(0f, top, s.width, top + dp, 0x19ffffff)
            box(0f, top + dp, s.labels, bottom, if (active) 0xff34383c.toInt() else 0xff222529.toInt())
            box(0f, top + dp, (if (active) 4 else 2) * dp, bottom, tint)
            val info = (index + 1).toString().padStart(2, '0') +
                (if (track.mute) "  M" else "") + (if (track.solo) "  S" else "")
            label(info, 9 * dp, top + s.row * .31f, s.labels - 27 * dp, 11 * s.font, tint)
            label(track.name, 9 * dp, top + s.row * .68f, s.labels - 13 * dp, 12 * s.font,
                if (silent) steel else ivory)
            // Two small faders indicate that the header opens the mixer.
            repeat(2) { i ->
                val y = top + s.row * .31f + (i * 5 - 2) * dp
                val x = s.labels - 18 * dp
                box(x, y, x + 12 * dp, y + dp, steel)
                box(x + (2 + 5 * i) * dp, y - dp, x + (5 + 5 * i) * dp, y + 2 * dp, steel)
            }
            save()
            clipRect(s.labels, top, s.width, bottom)
            var occupied = false
            // Only the last clip starting before this viewport can extend
            // into it. Skip the earlier ones on long arrangements.
            val search = lane.clips.binarySearchBy(first) { it.start }
            val from = if (search >= 0) search else (-search - 2).coerceAtLeast(0)
            for (indexInLane in from until lane.clips.size) {
                val clip = lane.clips[indexInLane]
                if (clip.start > last) break
                val end = song.endOf(lane, clip)
                if (end <= first) continue
                val picked = active && cursor in clip.start until end
                if (picked) occupied = true
                block(s, clip, end, top, first, last, origin, unit, tint, picked)
            }
            if (silent) box(s.labels, top, s.width, bottom, 0x70111315)
            if (active && (!occupied || conflict)) {
                val border = if (conflict) 0xffff626b.toInt() else tint
                box(cursorX + 2 * dp, top + 5 * dp, cursorX + unit - 2 * dp, bottom - 4 * dp, border, 7 * dp)
                box(cursorX + 4 * dp, top + 7 * dp, cursorX + unit - 4 * dp, bottom - 6 * dp, clipInkColor, 5 * dp)
            }
            restore()
        }
        restore()
        val x = origin + (playhead ?: cursor.toFloat()) * unit
        if (x in s.labels..s.width) {
            box(x, s.ruler - 4 * dp, x + 1.5f * dp, s.height, ivory)
            box(x - 2 * dp, s.ruler - 5 * dp, x + 4 * dp, s.ruler, ivory, dp)
        }
    }

    private fun AndroidCanvas.block(
        s: TimelineSize, clip: Clip, end: Int, top: Float, first: Int, last: Int,
        origin: Float, unit: Float, tint: Int, picked: Boolean
    ) {
        val info = clips[clip.patternId] ?: return
        val dp = s.dp
        val left = origin + clip.start * unit + 2 * dp
        val right = origin + end * unit - 2 * dp
        val y = top + 5 * dp
        val bottom = top + s.row - 4 * dp
        val accent = if (picked) tint else (tint and 0xffffff) or 0xc8000000.toInt()
        if (picked) box(left - 2 * dp, y - 2 * dp, right + 2 * dp, bottom + 2 * dp, ivory, 9 * dp)
        box(left, y, right, bottom, accent, 7 * dp)
        val titleX = maxOf(left, s.labels) + 6 * dp
        label(info.title, titleX, y + (bottom - y) * .32f,
            minOf(right - 10 * dp, s.width) - titleX, 12 * s.font, clipInkColor)
        for (i in maxOf(first, clip.start)..minOf(last, end - 1)) {
            val x = origin + i * unit
            val source = (i - clip.start + clip.offset) % info.activity.size
            if (source == 0 && i != clip.start) {
                box(x - dp, y, x + dp, y + 5 * dp, clipInkColor)
                box(x - dp, bottom - 7 * dp, x + dp, bottom, clipInkColor)
            }
            val levels = info.activity[source]
            val start = maxOf(left + 3 * dp, x + 2 * dp)
            val dx = (minOf(right - 6 * dp, x + unit - 2 * dp) - start) / levels.size
            for (bin in levels.indices) {
                if (levels[bin] == 0) continue
                val h = (4 + 2 * minOf(4, levels[bin])) * dp
                val a = start + bin * dx
                box(a, bottom - 5 * dp - h, a + dx * .72f, bottom - 5 * dp, 0x9e191b1d.toInt())
            }
        }
        box(right - 5 * dp, y + 8 * dp, right - 3 * dp, bottom - 8 * dp, 0x99191b1d.toInt(), dp)
    }
}
