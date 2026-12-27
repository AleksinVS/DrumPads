package dev.drumpads

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InstrumentTest {
    @Test
    fun sevenPadsTriggerOncePerFingerBeforeRelease() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val hits = mutableListOf<Int>()
            val grid = PadGrid(instrumentation.targetContext)
            grid.count = 7
            grid.onHit = { hits.add(it) }
            val exact = View.MeasureSpec.EXACTLY
            grid.measure(View.MeasureSpec.makeMeasureSpec(640, exact), View.MeasureSpec.makeMeasureSpec(800, exact))
            grid.layout(0, 0, 640, 800)
            val then = SystemClock.uptimeMillis()
            fun event(action: Int, vararg indices: Int) {
                val fingers = Array(indices.size) { i -> MotionEvent.PointerProperties().apply {
                    id = i + 4
                    toolType = MotionEvent.TOOL_TYPE_FINGER
                } }
                val coords = Array(indices.size) { i -> MotionEvent.PointerCoords().apply {
                    val cell = grid.getChildAt(indices[i])
                    x = (cell.left + cell.right) / 2f
                    y = (cell.top + cell.bottom) / 2f
                } }
                val e = MotionEvent.obtain(then, SystemClock.uptimeMillis(), action, indices.size,
                    fingers, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
                try { grid.dispatchTouchEvent(e) } finally { e.recycle() }
            }
            event(MotionEvent.ACTION_DOWN, 0)
            assertEquals(listOf(0), hits)
            event(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 0, 6)
            assertEquals(listOf(0, 6), hits)
            event(MotionEvent.ACTION_MOVE, 0, 6)
            event(MotionEvent.ACTION_CANCEL, 0, 6)
            grid.count = 1
            grid.measure(View.MeasureSpec.makeMeasureSpec(640, exact), View.MeasureSpec.makeMeasureSpec(800, exact))
            grid.layout(0, 0, 640, 800)
            event(MotionEvent.ACTION_DOWN, 0)
            event(MotionEvent.ACTION_UP, 0)
            assertEquals(listOf(0, 6, 0), hits)
        }
    }

    private fun engine(offline: Boolean, events: LongArray, loop: LoopSpec = LoopSpec(1)): Long {
        val settings = FloatArray(25 * 3) { if (it % 3 == 0) 1f else 0f }
        return Native.create(offline, 120, loop.bars, loop.numerator, loop.denominator,
            0, false, settings, events).also { assertNotEquals(0L, it) }
    }

    @Test
    fun overdubStopsAtLastBarAndRequiresAnotherRecordPress() {
        val id = engine(true, longArrayOf(0), LoopSpec(2, 7, 8))
        val status = IntArray(6)
        fun send(op: Cmd, pad: Int = 0) {
            assertTrue(Native.send(id, op.ordinal, pad, 0f, 0f, 0f))
        }
        val audio = FloatArray(4096)
        fun render(frames: Int) {
            for (i in 0 until frames step 2048) Native.render(id, audio, minOf(2048, frames - i))
        }
        try {
            val frames = Native.start(id)
            assertEquals(168000, frames)
            render(frames - 400)
            send(Cmd.Record)
            send(Cmd.Hit, 1)
            render(399)
            val take = Native.poll(id, status)!!
            assertEquals(2, take.size)
            assertEquals(3, status[0])
            render(2)
            Native.poll(id, status)
            assertEquals(1, status[0])
            send(Cmd.Hit, 2)
            render(frames * 2)
            assertNull(Native.poll(id, status))
            assertEquals(1, status[0])
            send(Cmd.Record)
            send(Cmd.Hit, 3)
            render(1)
            val added = Native.poll(id, status)!!
            assertEquals(listOf(0, 3, 1), added.map { it.toInt() and 31 })
            assertEquals(3, status[0])
        } finally { Native.close(id) }
    }

    @Test
    fun continuousRecordingOverdubsUntilStoppedOrModeChanges() {
        val id = engine(true, longArrayOf(0), LoopSpec(1, 1, 16))
        val block = FloatArray(12200)
        val status = IntArray(6)
        fun send(op: Cmd, value: Int = 0) {
            assertTrue(Native.send(id, op.ordinal, value, 0f, 0f, 0f))
        }
        try {
            send(Cmd.Continuous, 1)
            assertEquals(6000, Native.start(id))
            send(Cmd.Record)
            repeat(3) { i ->
                send(Cmd.Hit, i + 1)
                Native.render(id, block, 6030)
                assertEquals(i + 2, Native.poll(id, status)!!.size)
                assertEquals(3, status[0])
            }
            send(Cmd.Record)
            send(Cmd.Hit, 10)
            Native.render(id, block, 6100)
            assertNull(Native.poll(id, status))
            assertEquals(1, status[0])
            send(Cmd.Record)
            send(Cmd.Hit, 4)
            send(Cmd.Continuous, 0)
            Native.render(id, block, 6000)
            assertEquals(5, Native.poll(id, status)!!.size)
            assertEquals(1, status[0])
        } finally { Native.close(id) }
    }

    @Test
    fun importedSampleRendersInStereoAndRoundTripsLastPad() {
        val id = engine(true, longArrayOf(24))
        try {
            assertTrue(Native.sample(id, 24, 48000, FloatArray(480) { .5f }))
            assertEquals(96000, Native.start(id))
            val block = FloatArray(2048)
            Native.render(id, block, 1024)
            assertTrue(block.take(960).any { it > .01f })
            assertTrue(block.drop(960).all { it == 0f })
        } finally {
            assertArrayEquals(longArrayOf(24), Native.close(id))
        }
    }

    @Test
    fun liveStreamConsumesFirstStrikeAndPublishesTheRecording() {
        val id = engine(false, longArrayOf())
        try {
            assertTrue(Native.start(id) > 0)
            assertTrue(Native.send(id, Cmd.Record.ordinal, 0, 0f, 0f, 0f))
            assertTrue(Native.send(id, Cmd.Hit.ordinal, 6, 0f, 0f, 0f))
            val status = IntArray(6)
            val end = SystemClock.elapsedRealtime() + 8000
            while (SystemClock.elapsedRealtime() < end) {
                val notes = Native.poll(id, status)
                if (notes != null && notes.isNotEmpty()) {
                    assertArrayEquals(longArrayOf(6), notes)
                    assertTrue(status[4] > 0)
                    return
                }
                SystemClock.sleep(30)
            }
            fail("No recording published by Oboe")
        } finally {
            Native.close(id)
        }
    }

    @Test
    fun oddMeterExportsThreeCompleteBarsOfSevenEighths() {
        val id = engine(true, longArrayOf(0), LoopSpec(3, 7, 8))
        try {
            val frames = Native.start(id)
            assertEquals(252000, frames)
            val wav = java.io.ByteArrayOutputStream()
            Wave.write(wav, 48000, frames) { output, count -> Native.render(id, output, count) }
            assertEquals(44 + 4 * frames, wav.size())
        } finally {
            Native.close(id)
        }
    }

    @Test
    fun lastStepSurvivesLongLoopAndLiveMeterCommand() {
        val last = (1_023_750_000L shl 5) or 24L
        val spec = LoopSpec(32, 16, 2)
        val editor = engine(false, longArrayOf(6))
        val notes: LongArray
        try {
            // Prompting about clipped events cannot depend on the first callback.
            assertArrayEquals(longArrayOf(6), Native.poll(editor, IntArray(6)))
            assertTrue(Native.send(editor, Cmd.Loop.ordinal, 32, 16f, 2f, 0f))
            assertTrue(Native.send(editor, Cmd.Step.ordinal, 24, 4095f, 0f, 0f))
        } finally {
            notes = Native.close(editor)
        }
        assertArrayEquals(longArrayOf(6, last), notes)
        val id = engine(true, notes, spec)
        try {
            assertEquals(24_576_000, Native.start(id))
        } finally {
            assertArrayEquals(notes, Native.close(id))
        }
    }
}
