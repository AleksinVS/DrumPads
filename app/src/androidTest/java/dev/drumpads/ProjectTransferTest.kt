package dev.drumpads

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.util.concurrent.FutureTask

@RunWith(AndroidJUnit4::class)
class ProjectTransferTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val beat = Beat("Перебивка", LoopSpec(3, 7, 8), longArrayOf(0, 8_000_004, 112_000_024), 138, 1)
    private val editor = EditorState(7, 2, List(25) { Level(.7f + it / 100f, (it - 12) / 24f, it / 2f - 6f) },
        132, beat.loop, longArrayOf(0, 16_000_004, 120_000_002), beat.id)
    private val song = Song("Демо", 12, Meter(125, 7, 8),
        tracks = listOf(
            Track("Соло", listOf(Clip(0, beat.id, RepeatMode.End)), solo = true,
                gain = .9f, pan = .25f, echo = .2f, room = .1f, points = listOf(GainPoint(5, .4f))),
            Track("Копия", listOf(Clip(3, beat.id, RepeatMode.Range, 4, 1)), mute = true)
        ),
        patterns = listOf(beat), markers = listOf(Marker(5, "Припев", Meter(90, 6, 8))),
        region = Region(2, 8))

    private fun <T> main(action: () -> T): T {
        val task = FutureTask { action() }
        instrumentation.runOnMainSync(task)
        return task.get()
    }

    private fun await(condition: () -> Boolean) {
        repeat(480) {
            if (main(condition)) return
            Thread.sleep(25)
        }
        fail("Timed out waiting for SongBook")
    }

    private inner class Phone : ContextWrapper(instrumentation.targetContext), Closeable {
        private val prefix = "transfer-${newId()}-"
        private val directory = File(baseContext.cacheDir, prefix).apply { check(mkdir()) }
        private val prefNames = mutableSetOf<String>()
        lateinit var book: SongBook
        var bank: String? = null
            private set

        override fun getFilesDir() = directory

        @Synchronized
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            prefNames.add(name)
            return baseContext.getSharedPreferences(prefix + name, Context.MODE_PRIVATE)
        }

        @Synchronized
        override fun deleteSharedPreferences(name: String): Boolean {
            prefNames.remove(name)
            return baseContext.deleteSharedPreferences(prefix + name)
        }

        fun restart() {
            main {
                if (::book.isInitialized) book.dispose()
                bank = null
                book = SongBook(this) { bank = it }
            }
            await { book.loaded }
        }

        fun open(id: String) {
            main { book.open(id) }
            await { book.loaded }
            assertEquals(id, main { book.song.id })
        }

        fun receive(bytes: ByteArray, success: Boolean = true) {
            var opened = 0
            main {
                book.importProject({ bytes.inputStream() }) { opened++ }
                assertNotNull(book.transfer)
            }
            await { book.transfer == null }
            assertEquals(if (success) 1 else 0, opened)
            if (success) assertNull(main { book.transferError })
            else assertNotNull(main { book.transferError })
        }

        fun preferences() = prefNames.associateWith { getSharedPreferences(it, Context.MODE_PRIVATE).all }

        fun files() = directory.walkTopDown().associate {
            it.relativeTo(directory).path to if (it.isDirectory) null else it.readBytes().toList()
        }

        override fun close() {
            main { if (::book.isInitialized) book.dispose() }
            prefNames.toList().forEach { deleteSharedPreferences(it) }
            check(directory.deleteRecursively())
        }
    }

    private fun sample(volume: Float) = ByteArrayOutputStream().apply {
        Wave.write(this, 48000, 2048) { data, frames ->
            for (i in 0 until frames * 2) data[i] = if (i % 128 < 64) volume else -volume
        }
    }.toByteArray()

    private fun render(project: Song, levels: List<Level>, directory: File): FloatArray {
        val output = FloatArray(2048)
        SongRenderer(SongClock(project), levels, Region(0, 1)).use { renderer ->
            renderer.loadSamples(directory)
            val block = FloatArray(512)
            repeat(4) {
                renderer.render(block, 256)
                block.copyInto(output, it * block.size)
            }
        }
        return output
    }

    // Close the source and remove its files before the destination sees the archive.
    private fun export(): Pair<ByteArray, FloatArray> = Phone().use { source ->
        source.restart()
        File(source.filesDir, "pad-0.wav").writeBytes(sample(.4f))
        File(source.filesDir, "pad-24.wav").writeBytes(sample(.2f))
        val output = ByteArrayOutputStream()
        main {
            source.book.update(song)
            source.book.exportProject(editor) { output }
            assertNotNull(source.book.transfer)
        }
        await { source.book.transfer == null }
        assertNull(main { source.book.transferError })
        output.toByteArray() to render(song, editor.levels, source.filesDir)
    }

    private fun assertImported(phone: Phone, id: String) {
        val copy = main { phone.book.song }
        assertEquals(id, copy.id)
        assertEquals(song.copy(id = id, name = copy.name, patterns = emptyList()), copy.copy(patterns = emptyList()))
        val pattern = copy.patterns.single()
        assertEquals(beat.copy(notes = pattern.notes), pattern)
        assertArrayEquals(beat.notes, pattern.notes)
        val bank = checkNotNull(phone.bank)
        val prefs = phone.studioPrefs(bank)
        assertEquals(editor.count, prefs.getInt("count", -1))
        assertEquals(editor.kit, prefs.getInt("kit", -1))
        assertEquals(editor.bpm, prefs.getInt("bpm", -1))
        assertEquals(editor.loop.bars, prefs.getInt("bars", -1))
        assertEquals(editor.loop.numerator, prefs.getInt("numerator", -1))
        assertEquals(editor.loop.denominator, prefs.getInt("denominator", -1))
        assertEquals(editor.notes.joinToString(","), prefs.getString("notes", null))
        val levels = List(25) {
            Level(prefs.getFloat("g$it", Float.NaN), prefs.getFloat("p$it", Float.NaN),
                prefs.getFloat("t$it", Float.NaN))
        }
        assertEquals(editor.levels, levels)
        val directory = phone.sampleDirectory(bank)
        assertEquals(directory, main { phone.book.audio.sampleDirectory })
        assertArrayEquals(sample(.4f), File(directory, "pad-0.wav").readBytes())
        assertArrayEquals(sample(.2f), File(directory, "pad-24.wav").readBytes())
    }

    @Test
    fun importedCopiesReopenWithIndependentSamplesAndLeaveLocalLoopUntouched() {
        val (archive, sourceAudio) = export()
        Phone().use { target ->
            val local = File(target.filesDir, "pad-0.wav").apply { writeBytes(sample(-.4f)) }
            val prefs = target.studioPrefs(null)
            assertTrue(prefs.edit().putString("notes", "2,8000003").putInt("bpm", 104)
                .putInt("bars", 4).putInt("numerator", 5).putInt("denominator", 4).commit())
            val localLoop = prefs.all
            target.restart()
            val original = main { target.book.song }

            target.receive(archive)
            val first = main { target.book.song }
            val firstBank = checkNotNull(target.bank)
            assertNotEquals(song.id, first.id)
            assertEquals(song.name, first.name)
            assertEquals(beat.id, main { target.book.editing })
            assertImported(target, first.id)

            target.restart()
            assertEquals(firstBank, target.bank)
            assertImported(target, first.id)
            val audio = render(main { target.book.song }, editor.levels, main { target.book.audio.sampleDirectory })
            assertTrue(audio.any { it != 0f })
            assertArrayEquals(sourceAudio, audio, 0f)
            assertFalse(audio.contentEquals(render(song, editor.levels, target.filesDir)))

            target.receive(archive)
            val second = main { target.book.song }
            val secondBank = checkNotNull(target.bank)
            assertNotEquals(first.id, second.id)
            assertNotEquals(firstBank, secondBank)
            assertNotEquals(first.name, second.name)
            assertImported(target, second.id)
            assertArrayEquals(audio, render(second, editor.levels, target.sampleDirectory(secondBank)), 0f)
            File(target.sampleDirectory(secondBank), "pad-0.wav").writeBytes(sample(.1f))
            assertTrue(target.studioPrefs(secondBank).edit().putString("notes", "5").commit())

            target.restart()
            assertEquals(secondBank, target.bank)
            assertEquals(mapOf(original.id to original.name, first.id to first.name, second.id to second.name),
                main { target.book.names })
            target.open(first.id)
            assertEquals(firstBank, target.bank)
            assertImported(target, first.id)
            target.open(original.id)
            assertNull(target.bank)
            assertEquals(target.filesDir, main { target.book.audio.sampleDirectory })
            assertEquals(original, main { target.book.song })
            assertEquals(localLoop, prefs.all)
            assertArrayEquals(sample(-.4f), local.readBytes())
        }
    }

    @Test
    fun badChecksumAfterUnpackingSamplesLeavesNoProjectOrBankBehind() {
        val (archive, _) = export()
        Phone().use { target ->
            target.restart()
            val original = main { target.book.song.id }
            target.receive(archive)
            val current = main { target.book.song.id }
            val bank = target.bank
            val names = main { target.book.names }
            val preferences = target.preferences()
            val files = target.files()
            archive[archive.lastIndex] = (archive.last().toInt() xor 1).toByte()
            target.receive(archive, success = false)
            assertEquals(current, main { target.book.song.id })
            assertEquals(bank, target.bank)
            assertEquals(names, main { target.book.names })
            assertEquals(preferences, target.preferences())
            assertEquals(files, target.files())

            target.restart()
            assertEquals(names, main { target.book.names })
            assertImported(target, current)
            target.open(original)
            assertNull(target.bank)
        }
    }
}
