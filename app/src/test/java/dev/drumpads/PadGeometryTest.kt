package dev.drumpads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PadGeometryTest {
    @Test
    fun allCountsFillRowsAndEveryPadCanBeHit() {
        val sizes = listOf(331 to 497, 720 to 191, 320 to 298, 271 to 605, 960 to 960, 1181 to 891)
        for ((w, h) in sizes) for (count in 1..25) {
            val pads = PadGeometry.layout(w, h, count, 8)
            assertEquals(count, pads.size)
            assertEquals(0, pads.first().top)
            assertEquals(h, pads.last().bottom)
            for ((i, pad) in pads.withIndex()) {
                assertTrue(pad.width > 0 && pad.height > 0)
                assertEquals(i, PadGeometry.hitTest(pads, pad.left.toFloat(), pad.top.toFloat()))
                assertEquals(i, PadGeometry.hitTest(pads, pad.right - 0.5f, pad.bottom - 0.5f))
                assertEquals(i, PadGeometry.hitTest(
                    pads, (pad.left + pad.right) / 2f, (pad.top + pad.bottom) / 2f
                ))
            }
            val rows = pads.groupBy { it.top }.values
            assertTrue(rows.maxOf { it.size } - rows.minOf { it.size } <= 1)
            for (row in rows) {
                assertEquals(0, row.first().left)
                assertEquals(w, row.last().right)
                assertTrue(row.maxOf { it.width } - row.minOf { it.width } <= 1)
                for ((a, b) in row.zipWithNext()) {
                    assertTrue(a.right < b.left)
                    assertEquals(-1, PadGeometry.hitTest(pads, a.right.toFloat(), a.top.toFloat()))
                }
            }
            for ((a, b) in rows.zipWithNext()) {
                assertTrue(a.first().bottom < b.first().top)
                assertEquals(-1, PadGeometry.hitTest(pads, 0f, a.first().bottom.toFloat()))
            }
        }
    }

    @Test
    fun lastPadOfOddGridReachesTheEdgeAndOutsideTouchesDoNotTrigger() {
        val pads = PadGeometry.layout(337, 519, 7, 8)
        assertEquals(6, PadGeometry.hitTest(pads, 336.9f, 518.9f))
        assertEquals(-1, PadGeometry.hitTest(pads, 337f, 518f))
        assertEquals(-1, PadGeometry.hitTest(pads, 336f, 519f))
        assertEquals(-1, PadGeometry.hitTest(pads, 0f, -0.5f))
        assertEquals(-1, PadGeometry.hitTest(pads, -0.5f, 0f))
    }

    @Test
    fun orientationAndCountChangeTheRowCount() {
        fun rows(width: Int, height: Int, count: Int) =
            PadGeometry.layout(width, height, count, 8).map { it.top }.distinct().size
        assertEquals(4, rows(330, 490, 12))
        assertEquals(2, rows(670, 240, 12))
        assertEquals(5, rows(450, 450, 25))
        assertEquals(1, rows(450, 450, 1))
    }

    @Test
    fun noTargetsUntilMeasuredAndNoPhantomSlotsWhenSpacingIsZero() {
        assertTrue(PadGeometry.layout(0, 100, 1, 8).isEmpty())
        assertTrue(PadGeometry.layout(100, 0, 1, 8).isEmpty())
        for (count in 1..25) {
            val pads = PadGeometry.layout(47, 59, count, 0)
            for (x in 0 until 47) for (y in 0 until 59) {
                assertTrue(PadGeometry.hitTest(pads, x.toFloat(), y.toFloat()) in pads.indices)
            }
        }
    }
}
