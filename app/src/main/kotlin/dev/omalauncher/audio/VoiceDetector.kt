package dev.omalauncher.audio

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

class VoiceDetector(
    private val margin: Double = MARGIN_DB,
    private val hold: Int = HOLD_FRAMES,
) {
    var floor = START_DB
        private set

    var level = START_DB
        private set

    private var loud = 0

    private var speaking = false

    fun add(frame: FloatArray): Boolean {
        var sum = 0.0
        for (s in frame) sum += s * s
        level = 20 * log10(max(sqrt(sum / max(frame.size, 1)), 1e-9))
        floor = minOf(level, floor + RISE_DB)
        if (level < floor + margin || level < QUIETEST_DB) {
            loud = 0
            speaking = false
            return false
        }
        loud++
        if (speaking || loud < hold) return false
        speaking = true
        return true
    }

    companion object {
        const val MARGIN_DB = 15.0

        const val HOLD_FRAMES = 6

        private const val START_DB = -60.0

        private const val RISE_DB = 0.02

        private const val QUIETEST_DB = -50.0
    }
}
