package dev.omalauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Test

class MicBridgeTest {
    private fun sample(
        bytes: ByteArray,
        i: Int,
    ) = ((bytes[2 * i + 1].toInt() shl 8) or (bytes[2 * i].toInt() and 0xff)).toShort()

    @Test fun samplesBecomeLittleEndian16Bit() {
        val bytes = ByteArray(10)
        assertEquals(10, MicBridge.toPcm16(floatArrayOf(0f, 1f, -1f, 0.5f, -0.25f), bytes))
        assertEquals(listOf<Short>(0, 32767, -32767, 16384, -8192), (0 until 5).map { sample(bytes, it) })
    }

    @Test fun tooLoudIsClippedNotWrapped() {
        val bytes = ByteArray(4)
        MicBridge.toPcm16(floatArrayOf(3f, -3f), bytes)
        assertEquals(listOf<Short>(32767, -32767), (0 until 2).map { sample(bytes, it) })
    }

    @Test fun aShortBufferTakesWhatFits() {
        val bytes = ByteArray(4)
        assertEquals(4, MicBridge.toPcm16(FloatArray(512) { 0.1f }, bytes))
    }
}
