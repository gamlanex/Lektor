package pl.caraudio.lektor.books

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BookTimelineTest {
    private val rate = 22050 * 2L

    private fun book(n: Int) = OwnBookData(
        "b",
        List(n) { Sentence("x".repeat(100), paragraphEnd = it % 5 == 4) },
        listOf(OwnChapter("1", 0)),
    )

    @Test
    fun sentenceAtAndStartByteAgree() {
        val t = BookTimeline.load(book(50), File("missing"), rate)
        for (i in listOf(0, 1, 17, 49)) {
            assertEquals(i, t.sentenceAt(t.startByte(i)))
            assertEquals(i, t.sentenceAt(t.startByte(i) + t.length(i) - 2))
        }
        assertEquals(49, t.sentenceAt(Long.MAX_VALUE))
        assertEquals(t.totalBytes(), t.startByte(50))
    }

    @Test
    fun realLengthsReplaceEstimatesAndTeachTheRate() {
        val t = BookTimeline.load(book(10), File("missing"), rate)
        val before = t.length(5)
        // Faster voice than assumed: every sentence took 2 s.
        for (i in 0 until 4) t.record(i, (2 * rate).toInt())
        assertEquals(2 * rate, t.length(0))
        assertTrue("estimate learns from measured sentences", t.length(5) < before)
    }

    @Test
    fun aStreamsPlaceDoesNotDriftWhileLaterSentencesAreMeasured() {
        val t = BookTimeline.load(book(100), File("missing"), rate)
        t.pinBefore(60) // reading starts in the middle, nothing measured before
        val start = t.startByte(60)
        val atSentence = t.sentenceAt(start + 10)
        // The voice makes minutes ahead, at a pace far from the assumed one.
        for (i in 60 until 90) t.record(i, (2 * rate).toInt())
        assertEquals(start, t.startByte(60))
        assertEquals(atSentence, t.sentenceAt(start + 10))
        assertEquals(61, t.sentenceAt(start + 2 * rate + 10))
    }

    @Test
    fun savedLengthsSurviveReload() {
        val file = File.createTempFile("durations", ".bin")
        try {
            val t = BookTimeline.load(book(10), file, rate)
            t.record(3, 12_346)
            t.saveIfNeeded(file, force = true)
            assertEquals(12_346L, BookTimeline.load(book(10), file, rate).length(3))
        } finally {
            file.delete()
        }
    }
}
