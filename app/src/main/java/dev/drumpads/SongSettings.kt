package dev.drumpads

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

// Keep the draft as text so the user can erase it before entering a new
// four-digit position. Only validated, one-based values reach the UI actions.
@Composable
private fun BarInput(label: String, text: String, limit: Int, update: (String) -> Unit) {
    val number = text.toIntOrNull() ?: 0
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Choice("−", false, Modifier.width(46.dp).semantics { contentDescription = "Уменьшить — $label" },
            number > 1) { update((number - 1).coerceAtMost(limit).toString()) }
        OutlinedTextField(text, { input ->
            if (input.length <= 4 && input.all { it in '0'..'9' }) update(input)
        }, Modifier.weight(1f), label = { Text(label) }, singleLine = true,
            isError = number !in 1..limit, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        Choice("+", false, Modifier.width(46.dp).semantics { contentDescription = "Увеличить — $label" },
            number < limit) { update((number + 1).toString()) }
    }
}

@Composable
private fun MeterFields(meter: Meter, change: (Meter) -> Unit) {
    NumberRow("Темп, BPM", meter.bpm, 50..220) { change(meter.copy(bpm = it)) }
    Slider(meter.bpm.toFloat(), { change(meter.copy(bpm = it.roundToInt())) }, valueRange = 50f..220f,
        modifier = Modifier.semantics { contentDescription = "Темп в четвертях в минуту" })
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("Размер", fontWeight = FontWeight.SemiBold)
        Text(meter.signature, color = mint, fontWeight = FontWeight.Bold)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((n, d) in listOf(3 to 4, 4 to 4, 6 to 8, 7 to 8)) {
            Choice("$n/$d", meter.numerator == n && meter.denominator == d, Modifier.weight(1f)) {
                change(meter.copy(numerator = n, denominator = d))
            }
        }
    }
    NumberRow("Долей в такте", meter.numerator, LoopSpec.BEAT_RANGE) { change(meter.copy(numerator = it)) }
    Text("Длительность доли", fontSize = 15.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (d in LoopSpec.DENOMINATORS) {
            Choice("1/$d", meter.denominator == d, Modifier.weight(1f)) { change(meter.copy(denominator = d)) }
        }
    }
}

@Composable
internal fun SongSettings(book: SongBook, close: () -> Unit) {
    val song = book.song
    var title by rememberSaveable(song.id) { mutableStateOf(song.name) }
    var length by rememberSaveable(song.id) { mutableStateOf(song.bars.toString()) }
    var meter by remember(song.id) { mutableStateOf(song.meter) }
    val bars = length.toIntOrNull() ?: 0
    val region = song.region?.takeIf { it.start < bars }?.let { it.copy(end = minOf(it.end, bars)) }
    Sheet("Параметры композиции", close) {
        OutlinedTextField(title, { title = it.projectLabel() }, Modifier.fillMaxWidth(),
            label = { Text("Название") }, singleLine = true)
        BarInput("Тактов", length, Song.MAX_BARS) { length = it }
        when {
            bars !in 1..Song.MAX_BARS -> Note("Введите число от 1 до ${Song.MAX_BARS}.")
            bars < song.bars -> {
                Note("За новой границей клипы и маркеры сохранятся. Чтобы снова их услышать и увидеть, увеличьте длину.")
                if (region != song.region) Note(if (region == null) "Повтор участка отключится."
                    else "Повтор закончится после такта $bars.")
            }
        }
        HorizontalLine()
        MeterFields(meter) { meter = it }
        if (song.markers.any { it.bar < bars && it.meter != null }) {
            Note("Маркеры с собственным темпом и размером сохранят свои настройки.")
        }
        Choice("Сохранить", true, Modifier.fillMaxWidth(), title.isNotBlank() && bars in 1..Song.MAX_BARS) {
            book.update(song.copy(name = title.trim(), bars = bars, meter = meter, region = region))
            close()
        }
    }
}

@Composable
internal fun MarkerSheet(book: SongBook, close: () -> Unit) {
    val song = book.song
    val bar = rememberSaveable(song.id) { book.bar.coerceIn(0, song.bars - 1) }
    val current = song.markers.firstOrNull { it.bar == bar }
    var name by rememberSaveable(song.id, bar) { mutableStateOf(current?.name.orEmpty()) }
    var customMeter by rememberSaveable(song.id, bar) { mutableStateOf(current?.meter != null) }
    var meter by remember(song.id, bar) { mutableStateOf(song.meterAt(bar)) }
    Sheet("Маркеры · такт ${bar + 1}", close) {
        OutlinedTextField(name, { name = it.projectLabel() }, Modifier.fillMaxWidth(),
            label = { Text("Название маркера") }, singleLine = true,
            placeholder = { Text("Например, припев") })
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Сменить темп или размер", Modifier.weight(1f), fontSize = 15.sp)
            Switch(customMeter, { customMeter = it })
        }
        if (customMeter) {
            MeterFields(meter) { meter = it }
            Note("Настройки действуют с этого такта до следующей смены темпа или размера.")
        }
        Choice(if (current == null) "Добавить маркер" else "Обновить маркер", true,
            Modifier.fillMaxWidth(), name.isNotBlank() || customMeter) {
            val marker = Marker(bar, name.trim().ifEmpty { "Такт ${bar + 1}" }, meter.takeIf { customMeter })
            val markers = (song.markers.filterNot { it.bar == bar } + marker).sortedBy { it.bar }
            book.update(song.copy(markers = markers))
            close()
        }
        if (song.markers.isNotEmpty()) {
            HorizontalLine()
            Text("Перейти к маркеру", fontWeight = FontWeight.SemiBold)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 226.dp)) {
                items(song.markers, key = { it.bar }) { marker ->
                    val inside = marker.bar in 0 until song.bars
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).heightIn(min = 48.dp)
                            .clickable(enabled = inside, role = Role.Button) {
                                book.audio.stop()
                                book.bar = marker.bar
                                close()
                            }.padding(vertical = 5.dp), verticalArrangement = Arrangement.Center) {
                            Text("${marker.bar + 1}  ·  ${marker.name}", maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = when { !inside -> muted; marker.bar == bar -> mint; else -> ink })
                            if (!inside) Note("За границей композиции")
                            else marker.meter?.let { Note("${it.bpm} BPM  ·  ${it.signature}") }
                        }
                        IconButton({
                            book.update(song.copy(markers = song.markers - marker))
                            close()
                        }) {
                            Icon(Icons.Default.Delete, "Удалить маркер ${marker.name}, такт ${marker.bar + 1}", tint = muted)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RegionSheet(book: SongBook, close: () -> Unit) {
    val song = book.song
    val start = song.region?.start ?: book.bar.coerceIn(0, song.bars - 1)
    var from by rememberSaveable(song.id) { mutableStateOf((start + 1).toString()) }
    var through by rememberSaveable(song.id) {
        mutableStateOf((song.region?.end ?: minOf(song.bars, start + 4)).toString())
    }
    val first = from.toIntOrNull() ?: 0
    val last = through.toIntOrNull() ?: 0
    val valid = first in 1..song.bars && last in first..song.bars
    Sheet("Повтор участка", close) {
        Note("Выберите такты от 1 до ${song.bars}. Оба такта входят в повтор.")
        BarInput("Первый такт", from, song.bars) { from = it }
        BarInput("Последний такт", through, song.bars) { through = it }
        if (first > last && last > 0) Note("Последний такт должен быть не раньше первого.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice("Этот такт", false, Modifier.weight(1f)) {
                from = (book.bar + 1).toString()
                through = from
            }
            Choice("Все такты", false, Modifier.weight(1f)) {
                from = "1"
                through = song.bars.toString()
            }
        }
        HorizontalLine()
        Choice("Зациклить", true, Modifier.fillMaxWidth(), valid) {
            book.update(song.copy(region = Region(first - 1, last)))
            book.bar = first - 1
            close()
        }
        if (song.region != null) {
            Choice("Отключить повтор", false, Modifier.fillMaxWidth()) {
                book.update(song.copy(region = null))
                close()
            }
        }
    }
}
