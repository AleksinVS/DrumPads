package dev.drumpads

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun ClipSheet(
    book: SongBook, beat: Beat, original: Clip?, back: () -> Unit, done: () -> Unit
) {
    val song = book.song
    val isFirst = original == null && song.tracks.all { it.clips.isEmpty() } && song.markers.isEmpty()
    val track = song.tracks[book.row]
    val start = original?.start ?: book.bar
    var mode by remember { mutableStateOf(original?.mode ?: if (isFirst) RepeatMode.End else RepeatMode.Once) }
    var length by remember { mutableIntStateOf(original?.length ?: 2) }
    var useTempo by remember { mutableStateOf(isFirst) }
    val templateMeter = Meter(beat.bpm, beat.loop.numerator, beat.loop.denominator)
    val existing = song.meterAt(start)
    val meter = if (useTempo) templateMeter else existing
    val next = track.clips.firstOrNull { it.start > start }
    val clip = Clip(start, beat.id, mode, length, original?.offset ?: 0)
    val proposed = song.withBeat(beat)
    val end = proposed.endOf(track, clip)
    val clash = original == null && track.clips.any { it.start == start }
    val previous = song.clipAt(track, start)
    val modes = RepeatMode.values().filter { option ->
        when (option) {
            RepeatMode.End -> next == null
            RepeatMode.Next -> next != null || mode == option
            else -> true
        }
    }
    Sheet(if (original == null) "Новый клип" else "Повтор клипа", back) {
        Text(beat.title, color = mint)
        Note("${beat.loop.bars} такт. · ${beat.loop.signature} · ${beat.bpm} BPM")
        if (isFirst && templateMeter != existing) {
            Row {
                Checkbox(useTempo, { useTempo = it })
                Text("Взять темп и размер паттерна для проекта", Modifier.weight(1f))
            }
        }
        if (meter.signature != beat.loop.signature) {
            Note("Размер проекта — ${meter.signature}. Каждый такт паттерна впишется в один такт проекта.")
        }
        for (option in modes) {
            Choice(option.label, option == mode, Modifier.fillMaxWidth()) { mode = option }
        }
        if (mode == RepeatMode.Times || mode == RepeatMode.Range) {
            NumberRow(if (mode == RepeatMode.Times) "Повторов" else "Тактов", length, 1..Song.MAX_BARS) { length = it }
            val scale = maxOf(32, song.bars, length)
            Slider(length.toFloat(), { length = it.roundToInt() }, valueRange = 1f..scale.toFloat())
        }
        Text("${track.name} · такты ${start + 1}–$end", color = mint)
        if (clash) Note("В этом такте уже начинается клип. Сначала переместите его или выберите другое место.")
        else if (previous != null && previous != original) Note("Предыдущий клип на этой дорожке закончится перед новым.")
        if (next != null && end == next.start) Note("С такта ${next.start + 1} вступит следующий клип.")
        Choice(if (original == null) "Вставить клип" else "Применить", true, Modifier.fillMaxWidth(), !clash) {
            val result = proposed.place(book.row, clip, original)
            book.update(if (isFirst && useTempo) result.copy(meter = templateMeter) else result)
            book.bar = start
            done()
        }
    }
}
