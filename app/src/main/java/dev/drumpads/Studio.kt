package dev.drumpads

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import android.widget.Toast
import androidx.compose.runtime.*
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

internal val names = listOf(
    "Kick", "Snare", "Closed Hat", "Open Hat", "Clap", "Low Tom", "Mid Tom", "High Tom",
    "Rim", "Crash", "Ride", "Shaker", "Cowbell", "Clave", "Snap", "Tambourine", "Sub Kick",
    "Stick", "Bell", "Bongo", "Conga", "Wood", "Cabasa", "Zap", "Splash"
)
internal val kits = listOf("Studio", "Pulse", "Dust")
internal data class Level(val gain: Float = 1f, val pan: Float = 0f, val pitch: Float = 0f)

// The action order is shared with AudioEngine.cpp.
internal enum class Cmd { Hit, Play, Stop, Record, Clear, Tempo, Loop, Click, Kit, Pad, Step, StopPreview, Continuous }

internal object Native {
    init { System.loadLibrary("drumpads") }
    external fun create(offline: Boolean, bpm: Int, bars: Int, numerator: Int, denominator: Int,
                        kit: Int, click: Boolean, params: FloatArray, notes: LongArray): Long
    external fun sample(id: Long, pad: Int, rate: Int, data: FloatArray): Boolean
    external fun start(id: Long): Int
    external fun render(id: Long, output: FloatArray, frames: Int)
    external fun send(id: Long, op: Int, arg: Int, a: Float, b: Float, c: Float): Boolean
    external fun template(id: Long, bpm: Int, bars: Int, numerator: Int, denominator: Int,
                          notes: LongArray, preview: Boolean): Boolean
    external fun poll(id: Long, status: IntArray): LongArray?
    external fun close(id: Long): LongArray
}

internal class Studio(private val context: Context) {
    val book = SongBook(context)
    var preview by mutableStateOf<BeatTemplate?>(null)
        private set
    private val prefs = context.getSharedPreferences("studio", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private companion object { val worker = Executors.newSingleThreadExecutor() }
    private var workerHandle = 0L // Worker owns lifetime. Main thread borrows only while ready.
    private var handle = 0L
    private var generation = 0
    private var resumed = false
    private val status = IntArray(6)
    private val autosave = Runnable {
        val snapshot = pattern
        val spec = loop
        worker.execute { saveLoop(spec, snapshot) }
    }

    private fun saveLoop(spec: LoopSpec, snapshot: LongArray) {
        prefs.edit().putInt("bars", spec.bars)
            .putInt("numerator", spec.numerator)
            .putInt("denominator", spec.denominator)
            .putString("notes", snapshot.joinToString(",")).commit()
    }

    var count by mutableIntStateOf(prefs.getInt("count", 12).coerceIn(1, names.size))
        private set
    var kit by mutableIntStateOf(prefs.getInt("kit", 0).coerceIn(kits.indices))
        private set
    var bpm by mutableIntStateOf(prefs.getInt("bpm", 120).coerceIn(50, 220))
        private set
    var loop by mutableStateOf(LoopSpec(
        bars = prefs.getInt("bars", 2),
        numerator = prefs.getInt("numerator", 4),
        denominator = prefs.getInt("denominator", 4)
    ))
        private set
    var click by mutableStateOf(prefs.getBoolean("click", false))
        private set
    var continuous by mutableStateOf(prefs.getBoolean("continuous", false))
        private set
    val levels = names.indices.map {
        Level(prefs.getFloat("g$it", 1f), prefs.getFloat("p$it", 0f), prefs.getFloat("t$it", 0f))
    }.toMutableStateList()
    var custom by mutableStateOf(emptySet<Int>())
        private set
    var pattern by mutableStateOf(LongArray(0))
        private set
    var progress by mutableFloatStateOf(0f)
        private set
    var ready by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var sampleRate by mutableIntStateOf(0)
        private set
    var bufferFrames by mutableIntStateOf(0)
        private set
    var fast by mutableStateOf(false)
        private set
    private var flags by mutableIntStateOf(0)
    val playing get() = flags and 1 != 0
    val recording get() = flags and 2 != 0
    val armed get() = flags and 4 != 0
    val full get() = flags and 8 != 0
    var flash: ((Int) -> Unit)? = null
    var midiEnabled by mutableStateOf(prefs.getBoolean("midi", false))
        private set
    var midiStatus by mutableStateOf("")
        private set
    private val midi = MidiInput(context, { pad ->
        if (ready && pad in names.indices) {
            command(Cmd.Hit, pad)
            flash?.invoke(pad)
        }
    }, { midiStatus = it })

    fun enableMidi(value: Boolean) {
        midiEnabled = value
        prefs.edit().putBoolean("midi", value).apply()
        if (value && ready) midi.start() else midi.stop()
    }

    fun command(op: Cmd, arg: Int = 0, a: Float = 0f, b: Float = 0f, c: Float = 0f) {
        if (handle != 0L && !Native.send(handle, op.ordinal, arg, a, b, c)) {
            notifyUser("Слишком много одновременных команд")
        }
    }

    fun resize(value: Int) {
        count = value.coerceIn(1, names.size)
        prefs.edit().putInt("count", count).apply()
    }

    fun listen(beat: BeatTemplate?) = listen(beat, kit)

    fun listen(beat: BeatTemplate?, soundKit: Int) {
        if (beat == null) {
            if (preview != null) {
                command(Cmd.StopPreview)
                command(Cmd.Kit, kit)
            }
            preview = null
            return
        }
        book.audio.stop()
        command(Cmd.Kit, soundKit)
        if (sendBeat(beat, true)) preview = beat else command(Cmd.Kit, kit)
    }

    private fun sendBeat(beat: BeatTemplate, audition: Boolean): Boolean {
        tick()
        if (!ready || recording) return false
        val spec = beat.loop
        if (Native.template(handle, beat.bpm, spec.bars, spec.numerator, spec.denominator, beat.notes, audition)) {
            return true
        }
        notifyUser("Не удалось загрузить ритм. Повторите ещё раз.")
        return false
    }

    fun useBeat(beat: BeatTemplate, linked: Beat? = null): Boolean {
        if (!sendBeat(beat, false)) return false
        preview = null
        book.audio.stop()
        book.editing = linked?.id
        if (linked != null && kit != linked.kit) chooseKit(linked.kit)
        loop = beat.loop
        pattern = beat.notes
        bpm = beat.bpm
        flags = 0
        progress = 0f
        main.removeCallbacks(autosave)
        autosave.run()
        saveSettings()
        return true
    }

    fun snapshot(title: String, id: String = newId()) = Beat(title, loop, pattern, bpm, kit, id)

    fun chooseKit(value: Int) {
        kit = value
        command(Cmd.Kit, value)
        prefs.edit().putInt("kit", value).apply()
    }

    fun tempo(value: Int) {
        bpm = value.coerceIn(50, 220)
        command(Cmd.Tempo, bpm)
    }

    fun changeLoop(value: LoopSpec, confirmedTrim: Int): Boolean {
        if (value == loop) return true
        tick()
        if (!ready || recording) return false
        val trim = value.trimmedCount(pattern)
        if (trim != confirmedTrim) return false
        if (!Native.send(handle, Cmd.Loop.ordinal, value.bars, value.numerator.toFloat(),
                value.denominator.toFloat(), 0f)) {
            notifyUser("Слишком много одновременных команд")
            return false
        }
        loop = value
        if (trim > 0) pattern = pattern.copyOf(pattern.size - trim)
        main.removeCallbacks(autosave)
        autosave.run()
        return true
    }

    fun toggleClick() {
        click = !click
        command(Cmd.Click, if (click) 1 else 0)
        prefs.edit().putBoolean("click", click).apply()
    }

    fun recordingMode(enabled: Boolean) {
        if (enabled == continuous || !ready) return
        if (!Native.send(handle, Cmd.Continuous.ordinal, if (enabled) 1 else 0, 0f, 0f, 0f)) {
            notifyUser("Не удалось сменить режим записи. Повторите ещё раз.")
            return
        }
        continuous = enabled
        prefs.edit().putBoolean("continuous", enabled).apply()
    }

    fun mix(pad: Int, value: Level) {
        levels[pad] = value
        command(Cmd.Pad, pad, value.gain, value.pan, value.pitch)
    }

    fun saveSettings() {
        val edit = prefs.edit().putInt("bpm", bpm)
        levels.forEachIndexed { i, v ->
            edit.putFloat("g$i", v.gain).putFloat("p$i", v.pan).putFloat("t$i", v.pitch)
        }
        edit.apply()
    }

    fun tick() {
        if (handle == 0L) return
        Native.poll(handle, status)?.let { notes ->
            if (!notes.contentEquals(pattern)) {
                pattern = notes
                // Batch rapid edits without waiting for activity teardown. File
                // writes share the stream worker and never enter the callback.
                main.removeCallbacks(autosave)
                main.postDelayed(autosave, 250L)
            }
        }
        if (status[3] != 0) {
            restart()
            return
        }
        flags = status[0]
        progress = status[1] / 100000f
        bufferFrames = status[4]
        fast = status[5] != 0
        var hits = status[2]
        while (hits != 0) {
            val pad = Integer.numberOfTrailingZeros(hits)
            flash?.invoke(pad)
            hits = hits and (hits - 1)
        }
    }

    private data class Setup(val bpm: Int, val loop: LoopSpec, val kit: Int, val click: Boolean,
                             val continuous: Boolean, val levels: FloatArray)
    private fun setup() = Setup(bpm, loop, kit, click, continuous,
        levels.flatMap { listOf(it.gain, it.pan, it.pitch) }.toFloatArray())
    private fun sampleFile(pad: Int) = AtomicFile(File(context.filesDir, "pad-$pad.wav"))

    private fun open(config: Setup, offline: Boolean, loaded: MutableSet<Int>): Long {
        // Earlier 4/4 projects stored the same decimal codes as 32-bit integers.
        val notes = prefs.getString("notes", "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }.toLongArray()
        val spec = config.loop
        val id = Native.create(offline, config.bpm, spec.bars, spec.numerator, spec.denominator,
            config.kit, config.click, config.levels, notes)
        if (id == 0L) throw IOException("Не удалось открыть аудиовыход")
        try {
            if (!offline && config.continuous) {
                check(Native.send(id, Cmd.Continuous.ordinal, 1, 0f, 0f, 0f))
            }
            for (i in names.indices) {
                val file = sampleFile(i)
                if (!file.baseFile.exists()) continue
                val sample = file.openRead().buffered().use { Wave.read(it) }
                if (Native.sample(id, i, sample.rate, sample.mono)) loaded.add(i)
            }
            return id
        } catch (e: Exception) {
            Native.close(id)
            throw e
        }
    }

    // Open, stop, offline export and file operations are serialized. An older
    // opening cannot publish a stale pointer after pause/resume or a route change.
    fun resume() {
        resumed = true
        val token = ++generation
        val config = setup()
        error = null
        worker.execute {
            try {
                val loaded = mutableSetOf<Int>()
                workerHandle = open(config, false, loaded)
                val id = workerHandle
                val rate = Native.start(id)
                if (rate == 0) throw IOException("Не удалось запустить аудиопоток")
                main.post {
                    if (token == generation) {
                        custom = loaded
                        sampleRate = rate
                        handle = id
                        ready = true
                        if (midiEnabled) midi.start()
                        tick()
                    }
                }
            } catch (e: Exception) {
                if (workerHandle != 0L) Native.close(workerHandle)
                workerHandle = 0L
                main.post { if (token == generation) error = e.message ?: "Ошибка звука" }
            }
        }
    }

    fun pause() {
        book.audio.stop()
        preview = null
        main.removeCallbacks(autosave)
        midi.stop()
        resumed = false
        ++generation
        handle = 0L
        ready = false
        flags = 0
        progress = 0f
        saveSettings()
        val spec = loop
        worker.execute {
            if (workerHandle != 0L) {
                val notes = Native.close(workerHandle)
                workerHandle = 0L
                saveLoop(spec, notes)
            }
        }
    }

    fun dispose() { book.dispose() }

    fun restart() {
        pause()
        resume()
    }

    private fun notifyUser(message: String) {
        main.post { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
    }

    private fun withFiles(task: () -> Unit) {
        val reopen = resumed
        if (reopen) pause()
        worker.execute {
            try {
                task()
            } catch (e: Exception) {
                notifyUser(e.message ?: "Ошибка работы с файлом")
            }
        }
        if (reopen) resume()
    }

    fun loadSample(pad: Int, uri: Uri?) = withFiles {
        val file = sampleFile(pad)
        if (uri == null) {
            file.delete()
            return@withFiles
        }
        val temp = File.createTempFile("import", ".wav", context.cacheDir)
        try {
            temp.outputStream().use { out ->
                val source = context.contentResolver.openInputStream(uri) ?: throw IOException("Нет доступа к WAV")
                source.use { input ->
                    val buffer = ByteArray(16384)
                    var total = 0
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > 16 * 1024 * 1024) throw IOException("WAV больше 16 МБ")
                        out.write(buffer, 0, n)
                    }
                }
            }
            temp.inputStream().buffered().use { Wave.read(it) }
            val out = file.startWrite()
            try {
                temp.inputStream().use { it.copyTo(out) }
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
                throw e
            }
        } finally {
            temp.delete()
        }
    }

    fun export(uri: Uri) {
        val config = setup()
        withFiles {
            val id = open(config, true, mutableSetOf())
            try {
                val frames = Native.start(id)
                val output = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Нет доступа к файлу")
                output.buffered().use {
                    Wave.write(it, 48000, frames) { buffer, count -> Native.render(id, buffer, count) }
                }
                notifyUser("Луп сохранён в WAV")
            } finally {
                Native.close(id)
            }
        }
    }
}
