package pl.caraudio.lektor.books

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SystemVoiceWavTest {
    private fun wav(rate: Int, channels: Int, samples: ShortArray, dataSize: Int? = null): ByteArray {
        val data = samples.size * 2
        return ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + data); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(channels.toShort()); putInt(rate)
            putInt(rate * channels * 2); putShort((channels * 2).toShort()); putShort(16)
            put("data".toByteArray()); putInt(dataSize ?: data)
            samples.forEach { putShort(it) }
        }.array()
    }

    @Test
    fun readsMono16() {
        val (rate, s) = SystemVoice.readWav(wav(24000, 1, shortArrayOf(0, 16384, -16384)))
        assertEquals(24000, rate)
        assertEquals(listOf(0f, 0.5f, -0.5f), s.toList())
    }

    @Test
    fun stereoIsMixedAndBrokenSizeTolerated() {
        val (_, s) = SystemVoice.readWav(wav(22050, 2, shortArrayOf(16384, 0, 16384, 16384), dataSize = 0))
        assertEquals(listOf(0.25f, 0.5f), s.toList())
    }

    @Test
    fun resampleKeepsDuration() {
        assertEquals(22050, SystemVoice.resample(FloatArray(24000), 24000, 22050).size)
    }
}
