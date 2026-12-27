package dev.drumpads

import org.junit.Assert.assertEquals
import org.junit.Test

class MidiParserTest {
    private val hits = mutableListOf<Int>()
    private val parser = MidiParser { hits += it }
    private fun send(vararg bytes: Int) = parser.accept(ByteArray(bytes.size) { bytes[it].toByte() })

    @Test fun mapsAllPadsAndFiltersNoteOffAndOutOfRange() {
        send(0x99, 35, 100)
        for (note in 36..60) send(note, 1)
        send(61, 127, 44, 0, 0x89, 39, 120)
        assertEquals((0..24).toList(), hits)
    }

    @Test fun handlesPacketBoundariesRealtimeAndRunningStatus() {
        parser.accept(byteArrayOf(0, -112, 36, 0, 0), 1, 2)
        send(0xf8, 90, 0xfe, 37, 0xfa)
        send(0xfc, 127, 38, 0, 39, 100, 0x9f, 60, 127)
        assertEquals(listOf(0, 1, 3, 24), hits)
    }

    @Test fun cancelsRunningStatusOnOtherMessagesOrFlush() {
        send(40, 100, 0x91, 40, 0xb1, 41, 100, 42, 100, 0x91, 43, 100)
        send(0xf0, 0x01, 44, 100, 0xf7, 45, 100, 0x92, 46, 0xf2, 1, 2, 47, 100)
        send(0x90, 48)
        parser.reset()
        send(127, 49, 100, 0x90, 50, 100)
        assertEquals(listOf(7, 14), hits)
    }

    @Test fun invalidSliceDropsPartialMessage() {
        send(0x90, 38)
        parser.accept(byteArrayOf(120), 1, Int.MAX_VALUE)
        send(120, 40, 100)
        assertEquals(emptyList<Int>(), hits)
    }
}
