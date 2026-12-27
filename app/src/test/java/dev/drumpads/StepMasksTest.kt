package dev.drumpads

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class StepMasksTest {
    private fun hit(tick: Long, pad: Int) = (tick shl 5) or pad.toLong()

    @Test
    fun sixteenthGridRespectsBarBoundariesAndUnquantizedHits() {
        val events = longArrayOf(
            hit(124_999, 2), hit(125_000, 2), hit(3_500_000, 5),
            hit(3_500_000, 24), hit(10_499_999, 0)
        )
        val masks = stepMasks(events, LoopSpec(3, 7, 8))
        val expected = IntArray(42)
        expected[0] = (1 shl 2) or 1
        expected[1] = 1 shl 2
        expected[14] = (1 shl 5) or (1 shl 24)
        assertArrayEquals(expected, masks)
    }

    @Test
    fun shorteningToOneSixteenthDropsOutOfBoundsHitsBeforeRounding() {
        val masks = stepMasks(longArrayOf(hit(249_999, 1), hit(250_000, 2)), LoopSpec(1, 1, 16))
        assertArrayEquals(intArrayOf(2), masks)
    }

    @Test
    fun maximumLengthHasDistinctFirstAndLastSteps() {
        val masks = stepMasks(longArrayOf(hit(0, 3), hit(1_023_750_000, 17)), LoopSpec(32, 16, 2))
        assertEquals(4096, masks.size)
        assertEquals(1 shl 3, masks.first())
        assertEquals(1 shl 17, masks.last())
    }
}
