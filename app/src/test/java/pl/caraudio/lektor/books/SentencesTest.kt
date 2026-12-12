package pl.caraudio.lektor.books

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SentencesTest {

    @Test
    fun splitsSentencesAndMarksParagraphEnds() {
        val text = "Pociąg zatrzymał się na małej stacji tuż po północy, zupełnie niespodziewanie. Marek wysiadł jako jedyny pasażer na całym peronie!\n\nCzy ktoś na niego czekał na tej stacji? Nie wiedział tego."
        val s = Sentences.split(text)
        assertEquals(
            listOf(
                "Pociąg zatrzymał się na małej stacji tuż po północy, zupełnie niespodziewanie.",
                "Marek wysiadł jako jedyny pasażer na całym peronie!",
                "Czy ktoś na niego czekał na tej stacji? Nie wiedział tego.",
            ),
            s.map { it.text },
        )
        assertEquals(listOf(false, true, true), s.map { it.paragraphEnd })
    }

    @Test
    fun keepsClosingQuoteWithItsSentence() {
        val s = Sentences.split("Na kartce leżącej na stole w kuchni były trzy słowa: „Nie ufaj nikomu”. Marek usiadł ciężko na krześle w kuchni.")
        assertEquals("Na kartce leżącej na stole w kuchni były trzy słowa: „Nie ufaj nikomu”.", s[0].text)
    }

    @Test
    fun joinsShortPieces() {
        val s = Sentences.split("– Tak. – No to czeka. Nazywam się Kowalczyk i prowadzę jedyną taksówkę w promieniu dwudziestu kilometrów.")
        assertEquals(1, s.size)
    }

    @Test
    fun cutsVeryLongSentences() {
        val long = (1..60).joinToString(", ") { "słowo numer $it" } + "."
        val s = Sentences.split(long)
        assertTrue(s.size > 1)
        assertTrue(s.all { it.text.length <= Sentences.MAX_CHARS })
        assertEquals(long, s.joinToString(" ") { it.text })
    }
}
