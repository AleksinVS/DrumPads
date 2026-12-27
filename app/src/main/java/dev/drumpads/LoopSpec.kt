package dev.drumpads

/** BPM counts quarters. The click follows the denominator, the editor uses sixteenths. */
internal data class LoopSpec(
    val bars: Int = 2,
    val numerator: Int = 4,
    val denominator: Int = 4
) {
    init {
        require(bars in BAR_RANGE && numerator in BEAT_RANGE && denominator in DENOMINATORS)
    }

    val stepsPerBeat = 16 / denominator
    val stepsPerBar = numerator * stepsPerBeat
    val totalSteps = bars * stepsPerBar
    val signature = "$numerator/$denominator"
    val ticks = totalSteps * TICKS_PER_STEP

    fun secondsAt(bpm: Int) = totalSteps * 15.0 / bpm

    // Native snapshots are sorted. Use exact note times, not the rounded positions
    // displayed by the sequencer (a late strike may look like step one).
    fun trimmedCount(pattern: LongArray): Int {
        val firstOutside = pattern.indexOfFirst { (it ushr 5) >= ticks }
        return if (firstOutside < 0) 0 else pattern.size - firstOutside
    }

    companion object {
        val BAR_RANGE = 1..32
        val BEAT_RANGE = 1..16
        val DENOMINATORS = listOf(2, 4, 8, 16)
        const val TICKS_PER_STEP = 250_000L
    }
}
