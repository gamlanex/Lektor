package pl.caraudio.lektor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.caraudio.lektor.books.Paragraphs
import pl.caraudio.lektor.books.Sentence

class ParagraphsTest {

    private fun s(text: String, end: Boolean = false) = Sentence(text, end)

    @Test
    fun groupIsTheWholeParagraph() {
        val book = listOf(s("A."), s("B."), s("C.", true), s("D."), s("E.", true))
        assertEquals(0..2, Paragraphs.groupOf(book, 1))
        assertEquals(0..2, Paragraphs.groupOf(book, 2))
        assertEquals(3..4, Paragraphs.groupOf(book, 3))
        assertEquals(listOf(0..2, 3..4), Paragraphs.groups(book))
    }

    @Test
    fun longParagraphIsCutTheSameWayFromAnySentence() {
        val long = "x".repeat(600) + "."
        val book = List(6) { s(long, it == 5) }
        val groups = Paragraphs.groups(book)
        assertEquals(listOf(0..1, 2..3, 4..5), groups)
        for (g in groups) for (i in g) assertEquals(g, Paragraphs.groupOf(book, i))
    }

    @Test
    fun cutsLandInThePauses() {
        val rate = 1000
        // Three "sentences" of sound (0.5 s, 1 s, 0.5 s) with 0.3 s of silence between them.
        val audio = FloatArray(500) { 0.5f } + FloatArray(300) + FloatArray(1000) { 0.5f } + FloatArray(300) + FloatArray(500) { 0.5f }
        val pieces = Paragraphs.split(audio, listOf(10, 20, 10), rate)
        assertEquals(3, pieces.size)
        assertEquals(audio.size, pieces.sumOf { it.size })
        // Each cut inside its silence (500..800 and 1800..2100).
        assertTrue(pieces[0].size in 500..800)
        assertTrue(pieces[0].size + pieces[1].size in 1800..2100)
    }
}
