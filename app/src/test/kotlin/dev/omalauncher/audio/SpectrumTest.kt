package dev.omalauncher.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class SpectrumTest {
    private fun tone(
        hz: Double,
        amplitude: Float = 0.5f,
        from: Int = 0,
    ) = FloatArray(AudioBus.FRAME) { amplitude * sin(2 * PI * hz * (from + it) / AudioBus.RATE).toFloat() }

    private fun heard(
        hz: Double,
        amplitude: Float = 0.5f,
    ): Sound {
        val s = Spectrum()
        var last = Sound.SILENT
        repeat(20) { last = s.add(tone(hz, amplitude, it * AudioBus.FRAME)) }
        return last
    }

    private fun band(hz: Double): Int {
        val bin = (hz * AudioBus.FRAME / AudioBus.RATE).toInt()
        val edges = Spectrum().edges
        return (0 until Spectrum.BANDS).first { bin >= edges[it] && bin < edges[it + 1] }
    }

    @Test fun silenceShowsNothing() {
        val s = Spectrum().add(FloatArray(AudioBus.FRAME))
        assertEquals(0f, s.level, 0f)
        assertTrue(s.bands.all { it == 0f })
        assertEquals(Spectrum.BANDS, s.bands.size)
    }

    @Test fun aToneLightsItsOwnBand() {
        for (hz in listOf(200.0, 1000.0, 4000.0)) {
            val s = heard(hz)
            val loudest = s.bands.indices.maxByOrNull { s.bands[it] }!!
            assertTrue("$hz Hz in band $loudest, expected near ${band(hz)}", kotlin.math.abs(loudest - band(hz)) <= 1)
            assertTrue(s.bands[loudest] > 0.8f)
            assertTrue(s.level > 0.8f)
        }
    }

    @Test fun lowPitchesAreOnTheLeft() {
        assertTrue(band(100.0) < band(1000.0))
        assertTrue(band(1000.0) < band(7000.0))
    }

    @Test fun quieterIsLower() {
        assertTrue(heard(1000.0, 0.01f).level < heard(1000.0, 0.5f).level)
        assertTrue(heard(1000.0, 0.01f).bands.max() < heard(1000.0, 0.5f).bands.max())
    }

    @Test fun aSoundFallsBackGently() {
        val s = Spectrum()
        val loud = s.add(tone(1000.0))
        val after = s.add(FloatArray(AudioBus.FRAME))
        assertTrue(after.level > 0f && after.level < loud.level)
        assertTrue(after.bands.max() > 0f && after.bands.max() < loud.bands.max())
    }

    @Test fun aSteadyRoomNoiseFadesAway() {
        val s = Spectrum()
        val random = java.util.Random(1)
        fun noise() = FloatArray(AudioBus.FRAME) { (random.nextGaussian() * 0.01).toFloat() }
        s.add(noise())
        var last = Sound.SILENT
        repeat(40 * 31) { last = s.add(noise()) }
        assertTrue(last.bands.max() < 0.3f)
        val loud = s.add(tone(1000.0, 0.3f))
        assertTrue(loud.bands.max() > 0.8f)
    }

    @Test fun bandsCoverEveryPitchOnce() {
        for (bands in listOf(8, 16, 32, 64)) {
            val edges = Spectrum.edges(AudioBus.FRAME, AudioBus.RATE, bands)
            assertEquals(bands + 1, edges.size)
            assertTrue(edges[0] >= 1)
            assertEquals(AudioBus.FRAME / 2, edges.last())
            for (i in 0 until bands) assertTrue("$bands bands: ${edges.toList()}", edges[i] < edges[i + 1])
        }
    }

    @Test fun aShortFrameIsPaddedWithSilence() {
        val s = Spectrum().add(tone(1000.0).copyOf(100))
        assertEquals(Spectrum.BANDS, s.bands.size)
        assertTrue(s.level > 0f)
    }
}
