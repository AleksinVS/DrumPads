package dev.drumpads

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun EntryName(value: String, label: String, update: (String) -> Unit) {
    OutlinedTextField(value, { update(it.projectLabel(60)) }, Modifier.fillMaxWidth(),
        singleLine = true, label = { Text(label) })
}

@Composable
internal fun SaveBeat(s: Studio, close: () -> Unit) {
    val book = s.book
    var name by remember { mutableStateOf("Ритм " + (book.song.patterns.size + 1)) }
    Sheet("Сохранить паттерн", close) {
        EntryName(name, "Название") { name = it }
        Note("Проект «" + book.song.name + "» · " + s.loop.bars + " такт. · " + s.loop.signature)
        Choice("Сохранить в библиотеку", true, Modifier.fillMaxWidth(),
            name.isNotBlank() && s.ready && !s.recording && s.pattern.isNotEmpty()) {
            s.tick()
            if (s.pattern.isNotEmpty()) {
                val beat = s.snapshot(name.trim())
                book.update(book.song.withBeat(beat))
                book.editing = beat.id
                close()
                book.notice("Паттерн сохранён")
            }
        }
    }
}

@Composable
internal fun OpenBeat(s: Studio, beat: Beat, link: Boolean, back: () -> Unit, edit: () -> Unit) {
    var saving by remember { mutableStateOf(false) }
    fun apply() {
        if (s.useBeat(beat.asTemplate(), if (link) beat else null)) edit()
    }
    if (s.pattern.isEmpty() && s.ready && !s.recording) {
        LaunchedEffect(beat.id) { apply() }
    }
    Sheet("Открыть в шагах?", { if (!saving) back() }) {
        Text(beat.title, color = mint)
        Note("Текущий луп будет заменён. Сохранённые в библиотеке паттерны останутся на месте.")
        if (link) Note("После редактирования нажмите «Обновить клипы», чтобы применить изменения ко всем связанным клипам.")
        Choice("Открыть", true, Modifier.fillMaxWidth(), !saving && s.ready && !s.recording) { apply() }
        if (s.pattern.isNotEmpty()) {
            Choice(if (saving) "Сохранение…" else "Сохранить текущий и открыть",
                false, Modifier.fillMaxWidth(), !saving && s.ready && !s.recording) {
                val song = s.book.song
                saving = true
                val old = s.snapshot("Луп " + (song.patterns.size + 1))
                s.book.update(song.withBeat(old)) { saved ->
                    saving = false
                    if (saved && s.ready && old.notes.contentEquals(s.pattern)) apply()
                }
            }
        }
        Choice("Назад", false, Modifier.fillMaxWidth(), !saving, back)
    }
}

@Composable
internal fun Library(
    s: Studio, insert: Boolean, startTemplates: Boolean, close: () -> Unit, edit: () -> Unit
) {
    val book = s.book
    val song = book.song
    var templates by remember { mutableStateOf(startTemplates) }
    var candidate by remember { mutableStateOf<Beat?>(null) }
    var linked by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf<Beat?>(null) }
    var draft by remember { mutableStateOf("") }
    val ready = s.ready && !s.recording
    DisposableEffect(s) { onDispose { s.listen(null) } }
    fun select(beat: Beat, link: Boolean) {
        s.listen(null)
        linked = link
        candidate = beat
    }
    val chosen = candidate
    if (chosen != null) {
        if (insert) ClipSheet(book, chosen, null, { candidate = null }, close)
        else OpenBeat(s, chosen, linked, { candidate = null }, edit)
        return
    }
    if (templates) {
        TemplatePicker(s.preview, ready, s::listen, { t ->
            val same = song.patterns.firstOrNull {
                it.title == t.title && it.kit == s.kit && it.loop == t.loop && it.notes.contentEquals(t.notes)
            }
            select(same ?: Beat(t.title, t.loop, t.notes, t.bpm, s.kit), false)
        }) {
            s.listen(null)
            if (startTemplates) close() else templates = false
        }
        return
    }
    val selected = rename
    if (selected != null) {
        val uses = song.tracks.sumOf { t -> t.clips.count { it.patternId == selected.id } }
        Sheet("Паттерн", { rename = null }) {
            EntryName(draft, "Название") { draft = it }
            Choice("Переименовать", true, Modifier.fillMaxWidth(), draft.isNotBlank()) {
                book.update(song.withBeat(selected.copy(title = draft.trim())))
                rename = null
            }
            Choice("Создать копию", false, Modifier.fillMaxWidth()) {
                book.update(song.withBeat(selected.copy(id = newId(), title = selected.title + " · копия")))
                rename = null
            }
            if (uses == 0) {
                Choice("Убрать из библиотеки", false, Modifier.fillMaxWidth()) {
                    book.update(song.copy(patterns = song.patterns - selected))
                    rename = null
                }
            } else Note("Связанных клипов — $uses. Чтобы удалить паттерн, сначала уберите его клипы.")
        }
        return
    }
    Sheet(if (insert) "Добавить клип" else "Паттерны", close) {
        Note(song.name + if (insert) " · " + song.tracks[book.row].name + " · такт " + (book.bar + 1) else "")
        Choice("Шаблоны ритмов", true, Modifier.fillMaxWidth(), ready) {
            s.listen(null)
            templates = true
        }
        if (insert && s.pattern.isNotEmpty()) {
            Choice("Добавить текущий луп", false, Modifier.fillMaxWidth(), ready) {
                val existing = song.patterns.firstOrNull {
                    it.loop == s.loop && it.notes.contentEquals(s.pattern) && it.kit == s.kit && it.bpm == s.bpm
                }
                select(existing ?: s.snapshot("Луп " + (song.patterns.size + 1)), existing != null)
            }
        }
        if (song.patterns.isEmpty()) Note("Здесь появятся паттерны этого проекта. Запишите луп и выберите «Сохранить как паттерн» в меню ⋮.")
        song.patterns.forEach { beat ->
            HorizontalLine()
            Text(beat.title, fontWeight = FontWeight.Bold)
            Note("${beat.bpm} BPM · ${beat.loop.bars} такт. · ${beat.loop.signature} · ${kits[beat.kit]}")
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val preview = remember(beat) { beat.asTemplate() }
                val playing = s.preview == preview
                Choice(if (playing) "Стоп" else "Слушать", playing, Modifier.weight(1f), ready) {
                    s.listen(if (playing) null else preview, beat.kit)
                }
                Choice(if (insert) "Вставить" else "Открыть", false, Modifier.weight(1f), ready) {
                    select(beat, true)
                }
                TextButton({
                    s.listen(null)
                    draft = beat.title
                    rename = beat
                }, Modifier.width(48.dp)) { Text("•••") }
            }
        }
    }
}
