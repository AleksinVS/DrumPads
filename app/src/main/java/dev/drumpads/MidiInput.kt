package dev.drumpads

import android.content.Context
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiManager
import android.media.midi.MidiOutputPort
import android.media.midi.MidiReceiver
import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicInteger

/** MIDI 1.0 byte stream. No packet buffering, including for large SysEx messages. */
internal class MidiParser(private val hit: (Int) -> Unit) {
    private var noteOn = false
    private var note = -1

    fun reset() {
        noteOn = false
        note = -1
    }

    fun accept(bytes: ByteArray, offset: Int = 0, count: Int = bytes.size - offset) {
        if (offset < 0 || count < 0 || offset > bytes.size - count) return reset()
        for (i in offset until offset + count) {
            val b = bytes[i].toInt() and 255
            when {
                b >= 0xf8 -> continue // Real-time bytes can occur anywhere.
                b >= 0x80 -> {
                    noteOn = b in 0x90..0x9f
                    note = -1
                }
                !noteOn -> continue
                note < 0 -> note = b
                else -> {
                    if (note in 36..60 && b > 0) hit(note - 36)
                    note = -1 // Keep running status until another status arrives.
                }
            }
        }
    }
}

// The API 23 overloads select MIDI 1.0 byte streams, including on Android 13+.
@Suppress("DEPRECATION")
internal class MidiInput(
    context: Context,
    private val onHit: (Int) -> Unit,
    private val onStatus: (String) -> Unit
) {
    private val manager = runCatching { context.getSystemService(MidiManager::class.java) }.getOrNull()
    private val main = Handler(Looper.getMainLooper())
    private var listener: MidiManager.DeviceCallback? = null
    private var device: MidiDevice? = null
    private var port: MidiOutputPort? = null
    private var selectedId: Int? = null
    private var generation = 0L

    fun start() {
        if (listener != null) return
        val service = manager ?: return onStatus("MIDI недоступен")
        val callback = object : MidiManager.DeviceCallback() {
            override fun onDeviceAdded(info: MidiDeviceInfo) {
                if (listener === this && selectedId == null) scan()
            }

            override fun onDeviceRemoved(info: MidiDeviceInfo) {
                if (listener !== this || selectedId != info.id) return
                release()
                scan()
            }
        }
        try {
            service.registerDeviceCallback(callback, main)
            listener = callback
        } catch (_: Exception) {
            return onStatus("MIDI недоступен")
        }
        scan()
    }

    fun stop() {
        val callback = listener ?: return
        listener = null
        runCatching { manager?.unregisterDeviceCallback(callback) }
        release()
        onStatus("MIDI выключен")
    }

    private fun release() {
        generation++ // Invalidate delayed opens and hits from previous devices.
        selectedId = null
        runCatching { port?.close() }
        port = null
        runCatching { device?.close() }
        device = null
    }

    private fun scan(failed: Set<Int> = emptySet()) {
        val service = manager ?: return
        if (listener == null || selectedId != null) return
        val info = try {
            service.devices.firstOrNull { it.outputPortCount > 0 && it.id !in failed }
        } catch (_: Exception) {
            return onStatus("MIDI недоступен")
        }
        if (info == null) {
            return onStatus(if (failed.isEmpty()) "Ожидание MIDI" else "Ошибка открытия MIDI")
        }
        selectedId = info.id
        val token = ++generation
        onStatus("Подключение MIDI…")
        fun retry() {
            if (generation != token) return
            release()
            val next = generation
            main.post { if (next == generation) scan(failed + info.id) }
        }
        try {
            service.openDevice(info, { opened ->
                if (token != generation) {
                    runCatching { opened?.close() }
                } else {
                    device = opened
                    if (opened == null || !connect(opened, token)) retry()
                    else onStatus("MIDI подключён")
                }
            }, main)
        } catch (_: Exception) {
            retry()
        }
    }

    private fun connect(opened: MidiDevice, token: Long): Boolean {
        try {
            val output = opened.openOutputPort(0) ?: return false
            port = output
            output.connect(object : MidiReceiver() {
                // A faulty device must not flood the main queue during a UI stall.
                private val pending = AtomicInteger()
                private val parser = MidiParser { pad ->
                    if (pending.incrementAndGet() <= 128) {
                        main.post {
                            pending.decrementAndGet()
                            if (generation == token) onHit(pad)
                        }
                    } else pending.decrementAndGet()
                }

                override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
                    parser.accept(msg, offset, count)
                }

                override fun onFlush() = parser.reset()
            })
            return true
        } catch (_: Exception) {
            return false
        }
    }
}
