package dev.drumpads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BeatTemplatesTest {
    @Test
    fun threeNamedChoicesForEachRequestedStyle() {
        val styles = listOf(
            "Hip-Hop", "Rap", "Trap", "Metal", "DeathMetal", "RapCore",
            "Pop", "Shuffle", "Jazz", "Blues", "Club Dance", "Folk",
            "UK Garage", "Drum & Bass", "Amapiano", "Afrobeats", "Phonk", "Jersey Club"
        )
        assertEquals(54, beatTemplates.size)
        assertEquals(styles.associateWith { 3 }, beatTemplates.groupingBy { it.style }.eachCount())
        for ((style, choices) in beatTemplates.groupBy { it.style }) {
            val titles = choices.map { it.title.trim() }
            assertTrue("Empty title in $style", titles.all { it.isNotEmpty() })
            assertEquals("Repeated title in $style", choices.size, titles.distinct().size)
        }
    }

    @Test
    fun transportCanImportEveryEventWithoutClampingOrDroppingHits() {
        for (beat in beatTemplates) {
            val label = "${beat.style} / ${beat.title}"
            val notes = beat.notes
            assertTrue("$label BPM ${beat.bpm}", beat.bpm in 50..220)
            assertTrue("$label event count ${notes.size}", notes.size in 1..2048)
            var previousTick = -1L
            for (note in notes) {
                val tick = note ushr 5
                val pad = note.toInt() and 31
                assertTrue("$label invalid pad $pad", pad in 0 until 25)
                assertTrue("$label tick $tick exceeds loop", tick < beat.loop.ticks)
                assertTrue("$label tick $tick before $previousTick", tick >= previousTick)
                previousTick = tick
            }
        }
    }

    @Test
    fun noDuplicateHitsOrConflictingHiHatsAtTheSameInstant() {
        for (beat in beatTemplates) {
            val seen = mutableSetOf<Long>()
            for (note in beat.notes) {
                val label = "${beat.style} / ${beat.title} at tick ${note ushr 5}"
                assertTrue("$label duplicate pad ${note and 31L}", seen.add(note))
                val pad = note.toInt() and 31
                if (pad == 2 || pad == 3) {
                    // Closed Hat and Open Hat differ only in the last pad bit.
                    assertFalse("$label conflicting hats", (note xor 1L) in seen)
                }
            }
        }
    }

    @Test
    fun patternsAreDistinctWithoutTempoKitOrDisplayNames() {
        val owners = mutableMapOf<List<Long>, String>()
        for (beat in beatTemplates) {
            // Ignore the order of simultaneous hits, but retain swing and triplet timing.
            val label = "${beat.style} / ${beat.title}"
            val previous = owners.put(beat.notes.sorted(), label)
            assertTrue("$label repeats $previous", previous == null)
        }
    }
}
