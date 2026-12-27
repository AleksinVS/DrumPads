package dev.drumpads

import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.zip.CRC32

class ProjectBundleTest {
    @get:Rule val temp = TemporaryFolder()
    private lateinit var source: File
    private lateinit var existing: File
    private lateinit var destination: File
    private val sentinel = byteArrayOf(3, 1, 4, 1, 5)

    private fun note(tick: Long, pad: Int) = (tick shl 5) or pad.toLong()
    private val linked = Beat("Тема", LoopSpec(2, 7, 8),
        longArrayOf(note(0, 0), note(3_500_000, 24)), 115, 1)
    private val unused = Beat("Запасной", LoopSpec(1, 3, 4),
        longArrayOf(note(100_000, 6), note(2_999_999, 13)), 95, 0)
    private val song = Song(
        name = "Проба № 1", bars = 19, meter = Meter(98, 3, 4),
        tracks = listOf(Track("Ударные",
            clips = listOf(Clip(0, linked.id), Clip(4, linked.id, RepeatMode.Times, 3, 1)),
            gain = .7f, pan = -.25f, echo = .6f, room = .2f,
            points = listOf(GainPoint(1, .6f), GainPoint(10, .45f)))),
        patterns = listOf(linked, unused),
        markers = listOf(Marker(3, "Смена", Meter(157, 5, 4))),
        region = Region(1, 10)
    )
    // The working loop has unsaved changes independent of the linked pattern.
    private val editor = EditorState(
        count = 7, kit = 2,
        levels = List(25) { Level(it / 12f, (it - 12) / 12f, (it - 12) * 2f) },
        bpm = 183, loop = LoopSpec(32, 7, 8),
        notes = longArrayOf(note(0, 1), note(0, 12), note(111_999_999, 24)),
        editing = linked.id
    )

    @Before fun prepare() {
        source = temp.newFolder("source")
        existing = temp.newFolder("already-imported")
        File(existing, "pad-24.wav").writeBytes(sentinel)
        File(existing, "untouched").writeText("keep")
        destination = File(temp.root, "fresh")
    }

    private fun sample(pad: Int, rate: Int, frames: Int): ByteArray {
        val file = File(source, "pad-$pad.wav")
        file.outputStream().use { stream ->
            var first = true
            Wave.write(stream, rate, frames) { block, _ ->
                block.fill(0f)
                if (first) {
                    block[0] = (pad + 1) / 32f
                    block[1] = block[0]
                    first = false
                }
            }
        }
        return file.readBytes()
    }

    private fun pack(state: EditorState = editor, project: Song = song): ByteArray {
        val out = ByteArrayOutputStream()
        ProjectBundle.write(out, project, state, source)
        return out.toByteArray()
    }

    private fun assertExistingUntouched() {
        assertEquals(setOf("pad-24.wav", "untouched"), existing.list()!!.toSet())
        assertArrayEquals(sentinel, File(existing, "pad-24.wav").readBytes())
        assertEquals("keep", File(existing, "untouched").readText())
    }

    private fun reject(bytes: ByteArray) {
        assertFalse(destination.exists())
        val failure = assertThrows(Exception::class.java) {
            ProjectBundle.read(bytes.inputStream(), destination)
        }
        assertTrue("Unexpected failure: $failure",
            failure is IOException || failure is IllegalArgumentException || failure is IllegalStateException)
        assertFalse("Failed import left a partial directory", destination.exists())
        assertExistingUntouched()
    }

    @Test fun roundTripRestoresProjectWorkingLoopAllLevelsAndOriginalWaves() {
        val waves = mapOf(0 to sample(0, 8000, 16), 6 to sample(6, 44100, 57),
            24 to sample(24, 48000, 10001)) // crosses the 32 KiB copy boundary
        File(source, "pad-25.wav").writeBytes(sentinel)
        File(source, "private.txt").writeText("local only")
        val archive = temp.newFile("studio.drumpads")
        archive.writeBytes(pack())
        val restored = archive.inputStream().use { ProjectBundle.read(it, destination) }

        assertEquals(song.copy(patterns = emptyList()), restored.song.copy(patterns = emptyList()))
        assertEquals(2, restored.song.patterns.size)
        for ((expected, actual) in song.patterns.zip(restored.song.patterns)) {
            assertArrayEquals(expected.notes, actual.notes)
            assertEquals(expected.copy(notes = actual.notes), actual)
        }
        assertArrayEquals(editor.notes, restored.editor.notes)
        assertEquals(editor.copy(notes = restored.editor.notes), restored.editor)
        assertEquals(restored.song.patterns.first().id, restored.editor.editing)
        assertEquals(waves.keys.map { "pad-$it.wav" }.toSet(), destination.list()!!.toSet())
        for ((pad, original) in waves) {
            assertArrayEquals(original, File(destination, "pad-$pad.wav").readBytes())
            assertArrayEquals(original, File(source, "pad-$pad.wav").readBytes())
        }
        assertExistingUntouched()
    }

    @Test fun emptyProjectHasNoImplicitSamplesNotesOrEditorLink() {
        val emptySong = Song()
        val emptyEditor = EditorState(1, 0, List(25) { Level() }, 120, LoopSpec(), longArrayOf())
        val result = ProjectBundle.read(pack(emptyEditor, emptySong).inputStream(), destination)
        assertEquals(emptySong, result.song)
        assertNull(result.editor.editing)
        assertArrayEquals(longArrayOf(), result.editor.notes)
        assertEquals(emptyEditor.copy(notes = result.editor.notes), result.editor)
        assertTrue(destination.isDirectory && destination.list()!!.isEmpty())
    }

    @Test fun existingDirectoryIsNeverOverwrittenOrDiscarded() {
        sample(0, 48000, 10)
        sample(24, 44100, 30)
        assertThrows(IllegalArgumentException::class.java) {
            ProjectBundle.read(pack().inputStream(), existing)
        }
        assertExistingUntouched()
    }

    @Test fun incompleteOrCorruptedStreamsCleanUpEvenAfterCopyingSamples() {
        val first = sample(0, 48000, 10)
        val last = sample(24, 44100, 10001)
        val good = pack()
        for (length in listOf(0, 7, 15, 32, good.size - last.size / 2, good.size - 1)) {
            reject(good.copyOf(length))
        }
        reject(good.copyOf().apply { this[0] = 0 }) // wrong file type
        reject(good.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() })
        reject(good + byteArrayOf(0))
        // Remains valid PCM but no longer matches the checksum.
        reject(good.copyOf().apply { this[size - 9] = 42 })
        assertArrayEquals(first, File(source, "pad-0.wav").readBytes())
        assertArrayEquals(last, File(source, "pad-24.wav").readBytes())
        // A fresh retry into the same path succeeds.
        ProjectBundle.read(good.inputStream(), destination)
        assertArrayEquals(last, File(destination, "pad-24.wav").readBytes())
    }

    @Test fun rejectsInvalidEditorValuesEvenWithAValidChecksum() {
        val invalid = listOf(
            editor.copy(count = 0), editor.copy(count = 26), editor.copy(kit = 3),
            editor.copy(bpm = 221), editor.copy(editing = newId()),
            editor.copy(notes = longArrayOf(note(0, 25))),
            editor.copy(notes = longArrayOf(note(editor.loop.ticks, 0))),
            editor.copy(notes = longArrayOf(note(12, 4), note(11, 0))),
            editor.copy(notes = LongArray(2049) { note(it.toLong(), 0) }),
            editor.copy(levels = editor.levels.dropLast(1) + Level(gain = Float.NaN)),
            editor.copy(levels = editor.levels.dropLast(1) + Level(pan = 1.1f)),
            editor.copy(levels = editor.levels.dropLast(1) + Level(pitch = -25f))
        )
        for (state in invalid) reject(pack(state))
    }

    @Test fun rejectsMalformedWaveAndDuplicateOrInvalidPadNumbers() {
        sample(0, 8000, 12)
        val valid = sample(24, 96000, 120)
        val bytes = pack()
        // v1 ends with the last sample's (pad, byte count, data), then a long CRC.
        val lastHeader = bytes.size - 8 - valid.size - 8
        fun altered(index: Int, value: Int): ByteArray {
            val copy = bytes.copyOf()
            val buffer = ByteBuffer.wrap(copy)
            buffer.putInt(index, value)
            val checksum = CRC32().apply { update(copy, 0, copy.size - 8) }
            buffer.putLong(copy.size - 8, checksum.value)
            return copy
        }
        reject(altered(lastHeader, 0))
        reject(altered(lastHeader, 25))
        reject(altered(lastHeader + 4, Int.MAX_VALUE))
        reject(altered(lastHeader + 8, 0)) // broken RIFF header in the second WAV
        reject(altered(8, Int.MAX_VALUE)) // unsupported format version
        reject(altered(12, Int.MAX_VALUE)) // oversized song section
    }
}
