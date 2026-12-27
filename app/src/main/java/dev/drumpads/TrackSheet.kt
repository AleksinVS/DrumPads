package dev.drumpads

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

private fun percent(value: Float) = "${(value * 100).roundToInt()} %"

@Composable
internal fun TrackSheet(
    track: Track,
    bar: Int,
    canDelete: Boolean,
    change: (Track) -> Unit,
    remove: () -> Unit,
    close: () -> Unit
) {
    var name by rememberSaveable { mutableStateOf(track.name) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    Sheet("Микшер дорожки", close) {
        OutlinedTextField(
            value = name,
            onValueChange = { input ->
                name = input.projectLabel()
                change(track.copy(name = name.trim().ifEmpty { "Дорожка" }))
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Название") },
            singleLine = true
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice("Без звука", track.mute, Modifier.weight(1f)) {
                change(track.copy(mute = !track.mute))
            }
            Choice("Соло", track.solo, Modifier.weight(1f)) {
                change(track.copy(solo = !track.solo))
            }
        }
        Fader("Громкость", percent(track.gain), track.gain, 0f..2f) {
            change(track.copy(gain = it))
        }
        val panLabel = when {
            track.pan < 0 -> "Л ${percent(-track.pan)}"
            track.pan > 0 -> "П ${percent(track.pan)}"
            else -> "Центр"
        }
        Fader("Панорама", panLabel, track.pan, -1f..1f) {
            change(track.copy(pan = if (abs(it) < .025f) 0f else it))
        }
        HorizontalLine()
        Text("Посылы на эффекты", fontWeight = FontWeight.SemiBold)
        Fader("Эхо", percent(track.echo), track.echo, 0f..1f) {
            change(track.copy(echo = it))
        }
        Fader("Реверберация", percent(track.room), track.room, 0f..1f) {
            change(track.copy(room = it))
        }
        HorizontalLine()
        GainAutomation(track, bar, change)
        Choice("Готово", true, Modifier.fillMaxWidth(), action = close)
        if (canDelete) {
            TextButton(onClick = { confirm = true }, modifier = Modifier.fillMaxWidth()) {
                Text("Удалить дорожку")
            }
        }
    }
    if (canDelete && confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Удалить дорожку?") },
            text = { Text("Дорожка «${track.name}» и все её клипы будут удалены.") },
            confirmButton = {
                TextButton(onClick = { confirm = false; remove() }) { Text("Удалить") }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text("Отмена") }
            }
        )
    }
}

@Composable
private fun GainAutomation(track: Track, bar: Int, change: (Track) -> Unit) {
    var target by rememberSaveable(bar) { mutableIntStateOf(bar) }
    val point = track.points.firstOrNull { it.bar == target }
    // Setting a point at the interpolated level must not change the curve.
    // Evaluate at unity gain so the calculation also works for a silent track.
    val value = point?.value ?: track.copy(gain = 1f).gainAt(target.toFloat()).coerceIn(0f, 1f)
    fun put(newValue: Float) {
        val updated = track.points.filterNot { it.bar == target } + GainPoint(target, newValue)
        change(track.copy(points = updated.sortedBy { it.bar }))
    }

    Text("Автоматизация громкости", fontWeight = FontWeight.SemiBold)
    Note("Процент от громкости дорожки. Между точками уровень меняется линейно.")
    if (track.points.isNotEmpty()) {
        val positions = (track.points.map { it.bar } + bar).distinct().sorted()
        val row = rememberLazyListState()
        LaunchedEffect(target, positions) {
            val index = positions.indexOf(target)
            if (index >= 0 && row.layoutInfo.visibleItemsInfo.none { it.index == index }) {
                row.scrollToItem(index)
            }
        }
        LazyRow(Modifier.fillMaxWidth(), state = row, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(positions, key = { it }) { at ->
                val stored = track.points.firstOrNull { it.bar == at }
                val label = if (stored == null) "Такт ${at + 1}" else "${at + 1} · ${percent(stored.value)}"
                Choice(label, at == target, Modifier.widthIn(min = 88.dp)) { target = at }
            }
        }
    }
    Fader("Такт ${target + 1}", percent(value), value, 0f..1f) { put(it) }
    if (point == null) {
        Choice("Добавить точку", false, Modifier.fillMaxWidth()) { put(value) }
    } else {
        Choice("Снять точку", false, Modifier.fillMaxWidth()) {
            change(track.copy(points = track.points - point))
            target = bar
        }
    }
}
