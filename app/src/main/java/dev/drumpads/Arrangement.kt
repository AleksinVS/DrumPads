package dev.drumpads

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private enum class Popup { Menu, Projects, Save, Tracks, Settings, Marker, Region, Add, Clip, Repeat, Mixer, Edit, Help }

@Composable
internal fun Arrangement(s: Studio, transfer: () -> Unit, edit: () -> Unit) {
    val book = s.book
    val song = book.song
    val audio = book.audio
    val row = book.row.coerceIn(song.tracks.indices)
    val bar = book.bar.coerceIn(0, song.bars - 1)
    val track = song.tracks[row]
    val clip = song.clipAt(track, bar)
    val meter = song.meterAt(audio.head?.toInt() ?: bar)
    var popup by remember(song.id) { mutableStateOf<Popup?>(null) }
    val close = { popup = null }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri ->
        if (uri != null) audio.export(book.song, s.levels.toList(), uri)
    }
    val exportLane = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri ->
        if (uri != null) {
            val lane = track.copy(mute = false, solo = false)
            audio.export(song.copy(tracks = listOf(lane)), s.levels.toList(), uri)
        }
    }
    fun select(index: Int, at: Int) {
        book.row = index.coerceIn(song.tracks.indices)
        book.bar = at.coerceIn(0, song.bars - 1)
    }
    fun addTrack() {
        if (song.tracks.size >= Song.MAX_TRACKS) return
        book.update(song.copy(tracks = song.tracks + Track("Дорожка " + (song.tracks.size + 1))))
        book.row = song.tracks.size
        popup = Popup.Mixer
    }
    val hasMaterial = song.tracks.any { t -> t.clips.any { it.start < song.bars } }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clip(rounded).clickable { popup = Popup.Menu }
                .padding(start = 4.dp, top = 4.dp, bottom = 4.dp)) {
                Text(song.name + "  ▾", fontSize = 17.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (audio.exporting) "Экспорт WAV…" else
                    "${song.bars} такт.  ·  ${meter.bpm} BPM  ·  ${meter.signature}",
                    fontSize = 12.sp, color = mint)
            }
            IconButton({ book.undo() }, enabled = book.canUndo) {
                Icon(Icons.Default.KeyboardArrowLeft, "Отменить изменение")
            }
            IconButton({ popup = Popup.Settings }) { Icon(Icons.Default.Settings, "Настройки композиции") }
            IconButton({ popup = Popup.Menu }) { Icon(Icons.Default.Menu, "Управление композицией") }
        }
        Timeline(song, row, bar, audio.head,
            onSelect = ::select,
            onMixer = { index -> select(index, bar); popup = Popup.Mixer },
            onEdit = { index, hit -> select(index, hit.start); popup = Popup.Edit },
            onMove = { index, moved, target ->
                if (target in 0 until song.bars && target != moved.start) {
                    if (song.tracks[index].clips.any { it.start == target }) {
                        book.notice("В этом такте уже начинается другой клип")
                    } else {
                        book.update(song.place(index, moved.copy(start = target), moved))
                        select(index, target)
                    }
                }
            },
            onResize = { index, resized, end ->
                if (end > resized.start && end <= song.bars) {
                    book.update(song.place(index, resized.copy(mode = RepeatMode.Range, length = end - resized.start), resized))
                    select(index, resized.start)
                }
            }, modifier = Modifier.fillMaxWidth().weight(1f))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ select(row, bar - 1) }, enabled = bar > 0) {
                Icon(Icons.Default.KeyboardArrowLeft, "Предыдущий такт")
            }
            Text("Такт " + ((audio.head?.toInt() ?: bar) + 1),
                modifier = Modifier.weight(1f), fontSize = 14.sp, maxLines = 1)
            IconButton({ select(row, bar + 1) }, enabled = bar < song.bars - 1) {
                Icon(Icons.Default.KeyboardArrowRight, "Следующий такт")
            }
            TextButton({ popup = Popup.Region }) {
                Text(song.region?.let { "Цикл ${it.start + 1}–${it.end}" } ?: "Цикл",
                    color = if (song.region == null) muted else mint, fontSize = 13.sp)
            }
            IconButton({ select(row, 0); audio.stop() }) { Icon(Icons.Default.Refresh, "В начало") }
            IconButton({
                if (audio.playing) audio.stop()
                else { s.command(Cmd.Stop); audio.play(song, s.levels.toList(), bar) }
            }, Modifier.width(54.dp).height(42.dp).clip(rounded).background(if (hasMaterial) mint else surface),
                enabled = !audio.exporting && (audio.playing || hasMaterial)) {
                if (audio.playing) Box(Modifier.size(17.dp).background(bg)
                    .semantics { contentDescription = "Остановить композицию" })
                else Icon(Icons.Default.PlayArrow, "Слушать композицию", tint = if (hasMaterial) bg else muted)
            }
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Choice("+ Клип", clip == null, Modifier.weight(.9f), s.ready && !s.recording) {
                audio.stop()
                if (clip?.start == bar) book.notice("Здесь уже есть клип. Выберите другой такт или дорожку.")
                else popup = Popup.Add
            }
            Choice(clip?.let { song.pattern(it).title } ?: track.name, clip != null, Modifier.weight(1.35f)) {
                popup = if (clip == null) Popup.Mixer else Popup.Clip
            }
            Choice("+ Дорожка", false, Modifier.weight(1.1f), song.tracks.size < Song.MAX_TRACKS) { addTrack() }
        }
    }
    when (popup) {
        Popup.Menu -> Sheet("Композиция", close) {
            Text(song.name, color = mint)
            Choice("Сохранить трек", true, Modifier.fillMaxWidth()) { popup = Popup.Save }
            Choice("Мои треки и проекты", false, Modifier.fillMaxWidth()) { popup = Popup.Projects }
            Choice("Экспорт и импорт проекта", false, Modifier.fillMaxWidth(), !audio.exporting) {
                close()
                transfer()
            }
            Choice("Темп, размер и длина", false, Modifier.fillMaxWidth()) { popup = Popup.Settings }
            Choice("Маркеры и смена темпа", false, Modifier.fillMaxWidth()) { popup = Popup.Marker }
            Choice("Зациклить участок", false, Modifier.fillMaxWidth()) { popup = Popup.Region }
            HorizontalLine()
            Text("Дорожка · " + track.name, color = mint)
            Choice("Микшер дорожки", false, Modifier.fillMaxWidth()) { popup = Popup.Mixer }
            Choice("Библиотека дорожек", false, Modifier.fillMaxWidth()) { popup = Popup.Tracks }
            Choice("Сохранить дорожку в WAV", false, Modifier.fillMaxWidth(),
                !audio.exporting && track.clips.any { it.start < song.bars }) {
                audio.stop()
                close()
                exportLane.launch(song.name.replace('/', '-') + " - " + track.name.replace('/', '-') + ".wav")
            }
            HorizontalLine()
            Choice("Сохранить композицию в WAV", true, Modifier.fillMaxWidth(), hasMaterial && !audio.exporting) {
                audio.stop()
                close()
                export.launch(song.name.replace('/', '-') + ".wav")
            }
            Note("Экспорт от первого до последнего такта, включая автоматизацию и эффекты. Выбранный цикл служит для прослушивания.")
            Choice("Как собрать композицию", false, Modifier.fillMaxWidth()) { popup = Popup.Help }
        }
        Popup.Help -> Sheet("Работа с клипами", close) {
            Note("Выберите дорожку и такт, нажмите «+ Клип». Вставьте луп, шаблон или паттерн из библиотеки.")
            Note("Нажмите название дорожки слева, чтобы открыть микшер. Выберите такт и добавьте точку автоматизации.")
            Note("Прокручивайте дорожки пальцем. Для масштаба сведите или разведите два пальца. Удерживайте клип, чтобы переместить его, или тяните за правый край, чтобы менять число тактов.")
            Note("Нажмите название выбранного клипа внизу, чтобы настроить повтор, разрезать или отделить копию. Двойное касание клипа открывает паттерн в шагах.")
            Note("Воспроизведение начинается с выбранного такта или начала цикла. Кнопка ↻ возвращает курсор к началу. Все изменения проекта сохраняются автоматически.")
        }
        Popup.Projects -> Projects(book, close)
        Popup.Save -> SaveTrack(s, false, close)
        Popup.Tracks -> SavedTracks(book, close)
        Popup.Settings -> SongSettings(book, close)
        Popup.Marker -> MarkerSheet(book, close)
        Popup.Region -> RegionSheet(book, close)
        Popup.Add -> Library(s, true, false, close, edit)
        Popup.Mixer -> {
            var current by remember(row) { mutableStateOf(track) }
            TrackSheet(current, bar, song.tracks.size > 1, change = {
                current = it
                audio.mix(song.withTrack(row, it).tracks)
            }, remove = {
                book.update(song.copy(tracks = song.tracks.filterIndexed { i, _ -> i != row }))
                close()
            }, close = {
                book.update(song.withTrack(row, current), mixing = true)
                close()
            })
        }
        Popup.Clip -> if (clip != null) {
            val beat = song.pattern(clip)
            val end = song.endOf(track, clip)
            Sheet(beat.title, close) {
                Text("Такты ${clip.start + 1}–$end · ${clip.mode.label}", color = mint)
                Choice("Режим повтора", false, Modifier.fillMaxWidth()) { popup = Popup.Repeat }
                Choice("Редактировать паттерн", false, Modifier.fillMaxWidth(), s.ready) { popup = Popup.Edit }
                Choice("Сделать независимым", false, Modifier.fillMaxWidth()) {
                    book.update(song.unlink(row, clip))
                    close()
                    book.notice("Для клипа создан отдельный паттерн")
                }
                Choice("Разрезать перед тактом ${bar + 1}", false, Modifier.fillMaxWidth(), bar > clip.start) {
                    book.update(song.split(row, clip, bar))
                    close()
                }
                Choice("Удалить клип", false, Modifier.fillMaxWidth()) {
                    book.update(song.without(row, clip))
                    close()
                }
                Note("Паттерн останется в библиотеке. Стрелка слева от настроек отменяет последнее изменение.")
            }
        }
        Popup.Repeat -> if (clip != null) ClipSheet(book, song.pattern(clip), clip, close, close)
        Popup.Edit -> if (clip != null) OpenBeat(s, song.pattern(clip), true, close, edit)
        null -> Unit
    }
}

@Composable
internal fun Projects(book: SongBook, close: () -> Unit) {
    val song = book.song
    var name by remember { mutableStateOf("Композиция " + (book.names.size + 1)) }
    Sheet("Мои треки и проекты", close) {
        EntryName(name, "Название нового проекта") { name = it }
        val allowed = name.isNotBlank() && name.trim() !in book.names.values
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Choice("Новый", true, Modifier.weight(1f), allowed) {
                book.create(name.trim(), song.meter, false)
                close()
            }
            Choice("Копия проекта", false, Modifier.weight(1.4f), allowed) {
                book.create(name.trim(), song.meter, true)
                close()
            }
        }
        Note("Копия получает свою библиотеку паттернов. Рабочий луп, звуки и микшер пэдов остаются общими с оригиналом.")
        HorizontalLine()
        book.names.forEach { (id, title) ->
            Choice(title, id == song.id, Modifier.fillMaxWidth()) {
                if (id != song.id) book.open(id)
                close()
            }
        }
    }
}

@Composable
internal fun SaveTrack(s: Studio, fromLoop: Boolean, close: () -> Unit) {
    val book = s.book
    val loop = remember { if (fromLoop) s.snapshot("Основной ритм") else null }
    var title by remember { mutableStateOf("Трек " + (book.names.size + 1)) }
    var busy by remember { mutableStateOf(false) }
    Sheet("Сохранить трек", { if (!busy) close() }) {
        EntryName(title, "Название трека") { title = it }
        val used = title.trim() in book.names.values
        if (used) Note("Уже есть трек с таким названием. Введите другое имя.")
        if (fromLoop) Note("Текущий луп откроется как отдельный проект с одной дорожкой.")
        else Note("Сохранится отдельная копия композиции с паттернами, дорожками, маркерами и микшером.")
        Note("Рабочий луп и звуки пэдов общие с исходным проектом. Открыть трек можно через «Мои треки и проекты».")
        Choice(if (busy) "Сохранение…" else "Сохранить", true, Modifier.fillMaxWidth(),
            !busy && title.isNotBlank() && !used && book.loaded) {
            busy = true
            book.saveTrack(title.trim(), loop) { saved ->
                busy = false
                if (saved) {
                    book.notice("Трек сохранён")
                    close()
                }
            }
        }
    }
}
