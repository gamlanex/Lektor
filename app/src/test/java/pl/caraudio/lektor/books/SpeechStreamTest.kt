package pl.caraudio.lektor.books

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Collections

class SpeechStreamTest {

    /** 1000 samples/s; each sentence = 1 s of audio (2000 bytes) plus pause. Records thread counts. */
    private class FakeSynth : Synth {
        override val sampleRate = 1000
        val calls: MutableList<Pair<String, Int>> = Collections.synchronizedList(mutableListOf())
        override fun generate(text: String, threads: Int): FloatArray {
            calls += text to threads
            return FloatArray(1000) { 0.5f }
        }
    }

    private fun sentences(n: Int) = (0 until n).map { Sentence("Zdanie $it", paragraphEnd = it % 3 == 2) }

    private fun bytesPer(s: Sentence) = 2000 + 2 * (if (s.paragraphEnd) 550 else 250)

    private fun tmp() = File.createTempFile("speech", ".pcm")

    @Test
    fun readsWholeChapterInOrderAndEnds() {
        val list = sentences(5)
        val synth = FakeSynth()
        SpeechStream(synth, list, 0, tmp(), aheadMs = 100_000).use { s ->
            val buf = ByteArray(4096)
            var pos = 0L
            while (true) {
                val n = s.read(pos, buf, 0, buf.size)
                if (n < 0) break
                pos += n
            }
            assertEquals(list.sumOf { bytesPer(it) }.toLong(), pos)
            assertEquals(list.map { it.text }, synth.calls.map { it.first })
            assertEquals(2, s.sentenceAt(bytesPer(list[0]).toLong() + bytesPer(list[1]) + 10))
        }
    }

    @Test
    fun stopsAheadOfTheReader() {
        val synth = FakeSynth()
        // ~1.5 s ahead allowed: with nothing read, only the first sentences are made.
        SpeechStream(synth, sentences(50), 0, tmp(), aheadMs = 1_500).use { s ->
            Thread.sleep(300)
            val made = synth.calls.size
            assertTrue("made $made", made in 1..3)
            s.read(0, ByteArray(10), 0, 10)
        }
    }

    @Test
    fun startsAtGivenSentenceAndBurstsOnlyAtFirst() {
        val synth = FakeSynth()
        val list = sentences(20)
        // Burst for the first 3 s of audio, then normal threads.
        SpeechStream(synth, list, 10, tmp(), aheadMs = 100_000, burstMs = 3_000, normalThreads = 2, burstThreads = 8).use { s ->
            // No reader while it generates: a waiting reader would (rightly) keep the burst on.
            val deadline = System.currentTimeMillis() + 10_000
            while (!s.progress.second && System.currentTimeMillis() < deadline) Thread.sleep(10)
            assertEquals("Zdanie 10", synth.calls.first().first)
            assertEquals(10, synth.calls.size)
            assertEquals(8, synth.calls.first().second)
            assertEquals(2, synth.calls.last().second)
            assertEquals(10, s.sentenceAt(0))
        }
    }

    @Test
    fun jumpAheadIsServedAfterGeneration() {
        val synth = FakeSynth()
        SpeechStream(synth, sentences(30), 0, tmp(), aheadMs = 1_000).use { s ->
            // Ask for audio ~10 sentences in, beyond the ahead limit: generation must go on to it.
            val n = s.read(25_000, ByteArray(100), 0, 100)
            assertEquals(100, n)
        }
    }
}
