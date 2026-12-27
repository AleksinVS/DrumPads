package dev.drumpads

import org.junit.Assert.assertEquals
import org.junit.Test

class LoopSpecTest {
    @Test
    fun existingFourFourProjectsKeepTheirGrid() {
        val loop = LoopSpec()
        assertEquals("4/4", loop.signature)
        assertEquals(32, loop.totalSteps)
        assertEquals(4.0, loop.secondsAt(120), 0.00001)
    }

    @Test
    fun changingBeatUnitKeepsQuarterNoteTempo() {
        val waltz = LoopSpec(5, 3, 4)
        val sixEight = LoopSpec(5, 6, 8)
        assertEquals(7.5, waltz.secondsAt(120), 0.00001)
        assertEquals(waltz.totalSteps, sixEight.totalSteps)
        assertEquals(4, waltz.stepsPerBeat)
        assertEquals(2, sixEight.stepsPerBeat)
        assertEquals(5.25, LoopSpec(3, 7, 8).secondsAt(120), 0.00001)
    }

    @Test
    fun shorteningWarnsOnlyForNotesAtOrPastTheEnd() {
        val shorter = LoopSpec(3, 5, 16)
        val boundary = shorter.ticks shl 5
        val notes = longArrayOf(0, boundary - 32 + 24, boundary, boundary + 10)
        assertEquals(2, shorter.trimmedCount(notes))
        assertEquals(0, shorter.copy(bars = 4).trimmedCount(notes))
        assertEquals(0, shorter.trimmedCount(longArrayOf()))
    }
}
