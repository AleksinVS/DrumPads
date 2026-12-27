package dev.drumpads

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import android.widget.Toast
import androidx.compose.runtime.*
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Executors

internal fun Context.studioPrefs(bank: String?) =
    getSharedPreferences(if (bank == null) "studio" else "studio-$bank", Context.MODE_PRIVATE)

internal fun Context.sampleDirectory(bank: String?) =
    if (bank == null) filesDir else File(filesDir, "bank-$bank")

internal class SongBook(private val context: Context, private val onBank: (String?) -> Unit = {}) {
    // A replacement Activity must queue behind any pending saves by its predecessor.
    private companion object { val worker = Executors.newSingleThreadExecutor() }
    private val main = Handler(Looper.getMainLooper())
    private val index = context.getSharedPreferences("compositions", Context.MODE_PRIVATE)
    val audio = SongAudio(context, ::notice)
    private var bank: String? = null
    var transfer by mutableStateOf<String?>(null)
        private set
    var transferError by mutableStateOf<String?>(null)
        private set
    fun clearTransferError() { transferError = null }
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
            val existing = index.all.filterKeys { it != "current" && !it.startsWith("bank.") }
                .mapValues { it.value.toString() }
            val last = index.getString("current", null)
            main.post {
                names = existing
                if (last == null || last !in existing) {
                    loaded = true
                    save()
                    onBank(null)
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

    private fun persist(snapshot: Song, bankId: String?, current: Boolean) {
        val target = file(snapshot.id)
        val out = target.startWrite()
        try {
            SongFile.write(out, snapshot)
            target.finishWrite(out)
            check(target.baseFile.isFile)
        } catch (e: Exception) {
            target.failWrite(out)
            throw e
        }
        val editor = index.edit().putString(snapshot.id, snapshot.name)
        if (bankId != null) editor.putString("bank." + snapshot.id, bankId)
        if (current) editor.putString("current", snapshot.id)
        check(editor.commit())
    }

    private fun write(snapshot: Song, current: Boolean, completed: ((Boolean) -> Unit)?) {
        if (current) names = names + (snapshot.id to snapshot.name)
        val bankId = bank
        worker.execute {
            try {
                persist(snapshot, bankId, current)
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

    private fun select(value: Song, bankId: String?, linked: String? = null) {
        audio.stop()
        bank = bankId
        audio.sampleDirectory = context.sampleDirectory(bankId)
        song = value
        editing = linked
        row = 0
        bar = 0
        previous.clear()
        loaded = true
        onBank(bankId)
    }

    fun open(id: String) {
        loaded = false
        audio.stop()
        worker.execute {
            try {
                val project = file(id).openRead().use { SongFile.read(it) }
                val bankId = index.getString("bank.$id", null)
                index.edit().putString("current", id).apply()
                main.post { select(project, bankId) }
            } catch (e: Exception) {
                main.post {
                    loaded = true
                    onBank(bank)
                    notice("Не получилось открыть проект. Файл сохранён без изменений.")
                }
            }
        }
    }

    fun create(name: String, meter: Meter, duplicate: Boolean) {
        if (duplicate) select(song.copy(name = name, id = newId()), bank)
        else select(Song(name, meter = meter), null)
        save()
    }

    fun exportProject(editor: EditorState, output: () -> OutputStream) {
        if (!loaded || transfer != null) return
        audio.stop()
        val snapshot = song
        val samples = context.sampleDirectory(bank)
        transfer = "Экспорт проекта…"
        worker.execute {
            try {
                output().use { ProjectBundle.write(it, snapshot, editor, samples) }
                main.post {
                    transfer = null
                    notice("Проект сохранён в файл .drumpads")
                }
            } catch (e: Exception) {
                main.post {
                    transfer = null
                    transferError = "Не удалось записать файл. Проверьте доступ и свободное место."
                }
            }
        }
    }

    fun importProject(input: () -> InputStream, opened: () -> Unit = {}) {
        if (!loaded || transfer != null) return
        audio.stop()
        transfer = "Проверка и импорт проекта…"
        val taken = names.values.toSet()
        worker.execute {
            // Never reuse an ID or a path from another device, even on a second import.
            val id = newId()
            val directory = context.sampleDirectory(id)
            val previousId = index.getString("current", null)
            try {
                val project = input().use { ProjectBundle.read(it, directory) }
                val base = project.song.name
                var name = base
                var n = 2
                while (name in taken) {
                    val suffix = " ($n)"
                    name = base.projectLabel(64 - suffix.length).trimEnd() + suffix
                    n++
                }
                val restored = project.song.copy(id = id, name = name)
                val state = project.editor
                val prefs = context.studioPrefs(id).edit()
                    .putInt("count", state.count).putInt("kit", state.kit).putInt("bpm", state.bpm)
                    .putInt("bars", state.loop.bars).putInt("numerator", state.loop.numerator)
                    .putInt("denominator", state.loop.denominator)
                    .putString("notes", state.notes.joinToString(","))
                state.levels.forEachIndexed { pad, value ->
                    prefs.putFloat("g$pad", value.gain).putFloat("p$pad", value.pan)
                        .putFloat("t$pad", value.pitch)
                }
                check(prefs.commit())
                persist(restored, id, true)
                main.post {
                    names = names + (id to restored.name)
                    select(restored, id, state.editing)
                    transfer = null
                    opened()
                    notice("Открыт проект «${restored.name}»")
                }
            } catch (e: Exception) {
                // A failed commit can still update the in-memory preference map.
                if (index.contains(id)) {
                    index.edit().remove(id).remove("bank.$id").putString("current", previousId).commit()
                }
                ProjectBundle.discard(directory)
                context.deleteSharedPreferences("studio-$id")
                file(id).delete()
                main.post {
                    transfer = null
                    transferError = "Не удалось открыть проект. Проверьте файл .drumpads, версию приложения и свободное место. Текущий проект не изменён."
                }
            }
        }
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
