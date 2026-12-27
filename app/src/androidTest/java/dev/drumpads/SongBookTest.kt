package dev.drumpads

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class SongBookTest {
    @Test
    fun namedCopiesSurviveReopenAndAreIndependentFromWorkingSong() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val key = "test-" + newId()
        val dir = File(instrumentation.targetContext.cacheDir, key).apply { mkdirs() }
        val context = object : ContextWrapper(instrumentation.targetContext) {
            override fun getFilesDir(): File = dir
            override fun getSharedPreferences(name: String, mode: Int) =
                baseContext.getSharedPreferences(key, Context.MODE_PRIVATE)
        }
        lateinit var book: SongBook
        fun main(action: () -> Unit) = instrumentation.runOnMainSync { action() }
        fun awaitLoad() {
            repeat(400) {
                var ready = false
                main { ready = book.loaded }
                if (ready) return
                Thread.sleep(25)
            }
            fail("Loading project timed out")
        }
        val beat = Beat("Тест", LoopSpec(3, 7, 8), longArrayOf(1, 20000008), 138, 1)
        try {
            main { book = SongBook(context) }
            awaitLoad()
            val stored = CountDownLatch(2)
            main {
                val song = book.song.withBeat(beat).place(1, Clip(0, beat.id, RepeatMode.End))
                book.update(song.copy(bars = 48))
                book.saveTrack("Полный", null) { if (it) stored.countDown() }
                book.saveTrack("Только луп", beat) { if (it) stored.countDown() }
            }
            assertTrue(stored.await(12, TimeUnit.SECONDS))
            main {
                book.update(book.song.copy(bars = 6))
                book.dispose()
                book = SongBook(context)
            }
            awaitLoad()
            assertEquals(6, book.song.bars)
            main { book.open(book.names.entries.single { it.value == "Полный" }.key) }
            awaitLoad()
            assertEquals(48, book.song.bars)
            assertEquals(RepeatMode.End, book.song.tracks[1].clips.single().mode)
            main { book.open(book.names.entries.single { it.value == "Только луп" }.key) }
            awaitLoad()
            assertEquals(3, book.song.bars)
            assertEquals(Meter(138, 7, 8), book.song.meter)
            assertArrayEquals(beat.notes, book.song.patterns.single().notes)
            assertEquals(1, book.song.tracks.size)
        } finally {
            main { book.dispose() }
            instrumentation.targetContext.deleteSharedPreferences(key)
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
    }
}
