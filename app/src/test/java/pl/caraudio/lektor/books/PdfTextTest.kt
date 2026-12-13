package pl.caraudio.lektor.books

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfTextTest {
    private val body = "To jest dość długa linia tekstu z książki, która ciągnie się aż do"

    private fun page(n: Int, vararg lines: String) =
        (listOf("Autor – Tytuł książki") + lines.toList() + listOf("$n")).joinToString("\n")

    @Test
    fun dropsPageNumbersAndRunningHeaders() {
        val pages = (1..5).map { page(it, body, "końca strony i dalej.") }
        val text = PdfText.toPlainText(pages)
        assertFalse(text.contains("Tytuł książki"))
        assertFalse(Regex("\\b[1-5]\\b").containsMatchIn(text))
    }

    @Test
    fun joinsHyphenatedWordsAndWrappedLines() {
        val text = PdfText.toPlainText(listOf("$body przy-\nkład zdania, które biegnie dalej\ni kończy się tutaj."))
        assertTrue(text, text.contains("przykład zdania, które biegnie dalej i kończy się tutaj."))
        assertFalse(text.contains("\n"))
    }

    @Test
    fun shortLineEndingASentenceEndsTheParagraph() {
        val text = PdfText.toPlainText(listOf("$body\nkońca.\nNowy akapit zaczyna się tutaj i biegnie dalej, aż do\nkońca."))
        assertEquals(2, text.split("\n\n").size)
    }

    @Test
    fun headingsStayOnTheirOwnLine() {
        val text = PdfText.toPlainText(listOf("$body\nkońca.\nRozdział 2\nDalszy ciąg opowieści."))
        assertTrue(text, text.contains("\n\nRozdział 2\n\n"))
        val book = BookParser.parseTxt("Wstęp. " + "a ".repeat(200) + "\n\n" + text + " " + "b ".repeat(200), "x")
        assertTrue(book.chapters.any { it.title == "Rozdział 2" })
    }

    @Test
    fun scansHaveNoText() {
        assertTrue(PdfText.isScan(listOf("", " ", "12")))
        assertTrue(PdfText.isScan(emptyList<String>()))
        assertFalse(PdfText.isScan(listOf(body + body, body + body)))
    }
}
