package dev.omalauncher.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class Sound(
    val level: Float,
    val bands: FloatArray,
) {
    companion object {
        val SILENT = Sound(0f, FloatArray(Spectrum.BANDS))
    }
}

class Spectrum(
    private val size: Int = AudioBus.FRAME,
    rate: Int = AudioBus.RATE,
    private val bands: Int = BANDS,
) {
    init {
        require(size >= 4 && size and (size - 1) == 0) { "the frame size must be a power of two, not $size" }
    }

    private val window = FloatArray(size) { (0.5 - 0.5 * cos(2 * PI * it / (size - 1))).toFloat() }

    private val cosines = FloatArray(size / 2) { cos(2 * PI * it / size).toFloat() }

    private val sines = FloatArray(size / 2) { -sin(2 * PI * it / size).toFloat() }

    private val re = FloatArray(size)

    private val im = FloatArray(size)

    val edges: IntArray = edges(size, rate, bands)

    private val shown = FloatArray(bands)

    private val quiet = DoubleArray(bands) { QUIET_START_DB }

    private val steady = DoubleArray(bands) { Double.NaN }

    private var level = 0f

    fun add(frame: FloatArray): Sound {
        var sum = 0.0
        for (i in 0 until size) {
            val s = if (i < frame.size) frame[i] else 0f
            sum += s * s
            re[i] = s * window[i]
            im[i] = 0f
        }
        val rms = sqrt(sum / size)
        level = max(scale(20 * log10(max(rms, 1e-9)), LEVEL_FLOOR_DB, 0.0), level * FALL)
        transform()
        val gain = size / 4f
        for (b in 0 until bands) {
            var power = 0f
            for (k in edges[b] until edges[b + 1]) power += re[k] * re[k] + im[k] * im[k]
            power /= edges[b + 1] - edges[b]
            val db = 10 * log10(max(power / (gain * gain), 1e-18f).toDouble())
            steady[b] = if (steady[b].isNaN()) db else steady[b] + (db - steady[b]) * STEADY_PULL
            quiet[b] = minOf(steady[b], quiet[b] + QUIET_RISE_DB)
            shown[b] = max(scale(db, quiet[b] + ABOVE_QUIET_DB, quiet[b] + ABOVE_QUIET_DB + BAND_RANGE_DB), shown[b] * FALL)
        }
        return Sound(level, shown.copyOf())
    }

    private fun transform() {
        var j = 0
        for (i in 1 until size) {
            var bit = size shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                re[i] = re[j].also { re[j] = re[i] }
                im[i] = im[j].also { im[j] = im[i] }
            }
        }
        var length = 2
        while (length <= size) {
            val half = length / 2
            val step = size / length
            for (start in 0 until size step length) {
                for (k in 0 until half) {
                    val c = cosines[k * step]
                    val s = sines[k * step]
                    val a = start + k
                    val b = a + half
                    val tr = re[b] * c - im[b] * s
                    val ti = re[b] * s + im[b] * c
                    re[b] = re[a] - tr
                    im[b] = im[a] - ti
                    re[a] += tr
                    im[a] += ti
                }
            }
            length *= 2
        }
    }

    companion object {
        const val BANDS = 32

        const val LOWEST_HZ = 50.0

        private const val FALL = 0.85f

        private const val LEVEL_FLOOR_DB = -60.0

        private const val QUIET_START_DB = -80.0

        private const val QUIET_RISE_DB = 0.05

        private const val STEADY_PULL = 0.1

        private const val ABOVE_QUIET_DB = 10.0

        private const val BAND_RANGE_DB = 40.0

        private fun scale(
            db: Double,
            floor: Double,
            top: Double,
        ) = ((db - floor) / (top - floor)).coerceIn(0.0, 1.0).toFloat()

        fun edges(
            size: Int,
            rate: Int,
            bands: Int,
        ): IntArray {
            val top = size / 2
            val hzPerBin = rate.toDouble() / size
            val highest = rate / 2.0
            val edges = IntArray(bands + 1) { (LOWEST_HZ * (highest / LOWEST_HZ).pow(it.toDouble() / bands) / hzPerBin).roundToInt() }
            edges[0] = max(1, edges[0])
            for (i in 1..bands) edges[i] = max(edges[i], edges[i - 1] + 1)
            for (i in bands downTo 0) edges[i] = minOf(edges[i], top - (bands - i))
            return edges
        }
    }
}
