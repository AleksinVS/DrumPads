package dev.drumpads

import android.util.AtomicFile
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Reuse the versioned project format, with only this lane and its dependencies. */
internal fun Song.trackArchive(track: Track, title: String): Song {
    val last = track.clips.last()
    val used = track.clips.mapTo(mutableSetOf()) { it.patternId }
    val beats = patterns.filter { it.id in used }
    require(beats.size == used.size && title.isNotBlank())
    // An open repeat follows the destination's end, not the source project's length.
    val extent = when (last.mode) {
        RepeatMode.Next, RepeatMode.End -> (last.start + pattern(last).loop.bars).coerceAtMost(Song.MAX_BARS)
        else -> copy(bars = Song.MAX_BARS).endOf(track, last)
    }
    return Song(name = title, bars = extent, meter = meter,
        tracks = listOf(track.copy(name = title)), patterns = beats)
}

internal fun Song.addArchive(archive: Song): Song {
    require(tracks.size < Song.MAX_TRACKS)
    val lane = archive.tracks.single()
    val copies = archive.patterns.associate { it.id to it.copy(id = newId(), notes = it.notes.copyOf()) }
    val clips = lane.clips.map { it.copy(patternId = copies.getValue(it.patternId).id) }
    return copy(bars = maxOf(bars, archive.bars), tracks = tracks + lane.copy(clips = clips),
        patterns = patterns + copies.values)
}

private data class Entry(val file: File, val title: String, val clips: Int)

private fun readArchive(file: File) = AtomicFile(file).openRead().use { SongFile.read(it) }

private fun storeArchive(dir: File, song: Song): Entry {
    check(dir.isDirectory || dir.mkdirs())
    val file = File(dir, "${song.id}.bin")
    val target = AtomicFile(file)
    val stream = target.startWrite()
    try {
        SongFile.write(stream, song)
        target.finishWrite(stream)
    } catch (e: Exception) {
        target.failWrite(stream)
        throw e
    }
    check(file.isFile)
    return Entry(file, song.name, song.tracks.single().clips.size)
}

@Composable
internal fun SavedTracks(book: SongBook, close: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val song = book.song
    val lane = song.tracks[book.row]
    var title by rememberSaveable { mutableStateOf(lane.name) }
    val entries = remember { mutableStateListOf<Entry>() }
    var busy by remember { mutableStateOf(true) }
    var confirm by remember { mutableStateOf<Entry?>(null) }
    val full = song.tracks.size >= Song.MAX_TRACKS
    val duplicate = entries.any { it.title.equals(title.trim(), ignoreCase = true) }

    fun directory() = File(context.filesDir, "tracks")
    LaunchedEffect(Unit) {
        val saved = withContext(Dispatchers.IO) {
            directory().listFiles().orEmpty().filter { it.extension == "bin" }
                .sortedByDescending { it.lastModified() }.map { file ->
                    // A broken file should not hide the rest of the library.
                    runCatching {
                        val item = readArchive(file)
                        Entry(file, item.name, item.tracks.single().clips.size)
                    }.getOrElse { Entry(file, "Повреждённая дорожка", 0) }
                }
        }
        entries.addAll(saved)
        busy = false
    }

    fun runAction(error: String, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                book.notice(error)
            } finally {
                busy = false
            }
        }
    }

    Sheet("Дорожки", close) {
        Note("Выбрана дорожка «${lane.name}»")
        EntryName(title, "Название в библиотеке") { title = it }
        val canSave = !busy && lane.clips.isNotEmpty() && title.isNotBlank() && !duplicate
        Choice("Сохранить дорожку", canSave, Modifier.fillMaxWidth(), canSave) {
            val name = title.trim()
            runAction("Не удалось сохранить дорожку") {
                val entry = withContext(Dispatchers.IO) {
                    storeArchive(directory(), song.trackArchive(lane, name))
                }
                entries.add(0, entry)
                book.notice("Дорожка «$name» сохранена")
            }
        }
        if (lane.clips.isEmpty()) Note("Сначала добавьте клип на дорожку.")
        else if (duplicate) Note("Это название уже занято. Для новой копии введите другое.")
        HorizontalLine()
        Text("Библиотека дорожек", fontWeight = FontWeight.Bold)
        if (busy) Note("Загрузка…")
        else if (entries.isEmpty()) Note("Здесь появятся дорожки из всех проектов.")
        else if (full) Note("В проекте уже ${Song.MAX_TRACKS} дорожек. Освободите место для новой.")
        else Note("Добавится новая дорожка с настройками микшера и автоматизацией. Темп и размер задаёт проект.")
        for (entry in entries) {
            key(entry.file) {
                Text(entry.title, color = mint, fontWeight = FontWeight.SemiBold)
                if (entry.clips > 0) Note("Клипов — ${entry.clips}")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Choice("Добавить", false, Modifier.weight(1f),
                        !busy && !full && book.loaded && entry.clips > 0) {
                        runAction("Не удалось открыть дорожку") {
                            val next = withContext(Dispatchers.IO) { song.addArchive(readArchive(entry.file)) }
                            check(book.loaded && book.song === song)
                            book.update(next)
                            book.row = next.tracks.lastIndex
                            book.bar = next.tracks.last().clips.first().start
                            close()
                        }
                    }
                    TextButton(onClick = { confirm = entry }, enabled = !busy) { Text("Удалить") }
                }
                HorizontalLine()
            }
        }
    }
    confirm?.let { entry ->
        AlertDialog(onDismissRequest = { confirm = null },
            title = { Text("Удалить из библиотеки?") },
            text = { Text("Дорожка «${entry.title}» останется в проектах, куда её уже добавили.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    runAction("Не удалось удалить дорожку") {
                        withContext(Dispatchers.IO) {
                            AtomicFile(entry.file).delete()
                            check(!entry.file.exists())
                        }
                        entries.remove(entry)
                    }
                }) { Text("Удалить") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Отмена") } }
        )
    }
}
