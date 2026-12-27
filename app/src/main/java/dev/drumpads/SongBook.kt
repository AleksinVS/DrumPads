package dev.drumpads

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import android.widget.Toast
import androidx.compose.runtime.*
import java.io.File
import java.util.concurrent.Executors

internal class SongBook(private val context: Context) {
    // A replacement Activity must queue behind any pending saves by its predecessor.
    private companion object { val worker = Executors.newSingleThreadExecutor() }
    private val main = Handler(Looper.getMainLooper())
    private val index = context.getSharedPreferences("compositions", Context.MODE_PRIVATE)
    val audio = SongAudio(context, ::notice)
    var song by mutableStateOf(Song())
        private set
    var names by mutableStateOf(emptyMap<String, String>())
        private set
    var loaded by mutableStateOf(false)
        private set
    var bar by mutableIntStateOf(0)
    var row by mutableIntStateOf(0)
    var editing by mutableStateOf<String?>(null)
    val editBeat get() = song.patterns.firstOrNull { it.id == editing }
    private val previous = mutableStateListOf<Song>()
    val canUndo get() = previous.isNotEmpty()

    init {
        worker.execute {
            val existing = index.all.filterKeys { it != "current" }.mapValues { it.value.toString() }
            val last = index.getString("current", null)
            main.post {
                names = existing
                if (last == null || last !in existing) {
                    loaded = true
                    save()
                } else open(last)
            }
        }
    }

    private fun file(id: String) = AtomicFile(File(context.filesDir, "song-$id.bin"))
    fun notice(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    private fun save(completed: ((Boolean) -> Unit)? = null) = write(song, true, completed)

    fun saveTrack(name: String, loop: Beat?, completed: (Boolean) -> Unit) {
        val snapshot = if (loop == null) song.copy(id = newId(), name = name)
        else Song(name, loop.loop.bars, Meter(loop.bpm, loop.loop.numerator, loop.loop.denominator),
            tracks = listOf(Track(loop.title, listOf(Clip(0, loop.id)))), patterns = listOf(loop))
        write(snapshot, false, completed)
    }

    private fun write(snapshot: Song, current: Boolean, completed: ((Boolean) -> Unit)?) {
        if (current) names = names + (snapshot.id to snapshot.name)
        worker.execute {
            try {
                val target = file(snapshot.id)
                val out = target.startWrite()
                try {
                    SongFile.write(out, snapshot)
                    target.finishWrite(out)
                } catch (e: Exception) {
                    target.failWrite(out)
                    throw e
                }
                val editor = index.edit().putString(snapshot.id, snapshot.name)
                if (current) editor.putString("current", snapshot.id)
                check(editor.commit())
                main.post {
                    if (!current) names = names + (snapshot.id to snapshot.name)
                    completed?.invoke(true)
                }
            } catch (e: Exception) {
                main.post {
                    completed?.invoke(false)
                    notice("Не удалось сохранить композицию. " + e.message.orEmpty())
                }
            }
        }
    }

    private fun select(value: Song) {
        audio.stop()
        song = value
        editing = null
        row = 0
        bar = 0
        previous.clear()
        loaded = true
    }

    fun open(id: String) {
        loaded = false
        audio.stop()
        worker.execute {
            try {
                val project = file(id).openRead().use { SongFile.read(it) }
                index.edit().putString("current", id).apply()
                main.post { select(project) }
            } catch (e: Exception) {
                main.post {
                    loaded = true
                    notice("Не получилось открыть проект. Файл сохранён без изменений.")
                }
            }
        }
    }

    fun create(name: String, meter: Meter, duplicate: Boolean) {
        select(if (duplicate) song.copy(name = name, id = newId()) else Song(name, meter = meter))
        save()
    }

    private fun applyChanges(next: Song, completed: ((Boolean) -> Unit)? = null) {
        song = next
        bar = bar.coerceIn(0, next.bars - 1)
        row = row.coerceIn(next.tracks.indices)
        if (editBeat == null) editing = null
        save(completed)
    }

    fun update(next: Song, mixing: Boolean = false, completed: ((Boolean) -> Unit)? = null) {
        if (next == song || !loaded) {
            completed?.invoke(false)
            return
        }
        if (!mixing) audio.stop() else audio.mix(next.tracks)
        if (previous.size >= 24) previous.removeAt(0)
        previous.add(song)
        applyChanges(next, completed)
    }

    fun undo() {
        if (!canUndo) return
        audio.stop()
        applyChanges(previous.removeAt(previous.lastIndex))
    }

    fun dispose() { audio.dispose() }
}
