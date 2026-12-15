package pl.caraudio.lektor.books

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** PDF lines with positions: indents, centred titles and scene breaks; and how they reach the sentences. */
class PdfLayoutTest {
    // A5-like page: text block from 50 to 370.
    private fun full(t: String) = PdfText.Line(t, 50f, 370f)
    private fun indented(t: String) = PdfText.Line(t, 64f, 370f)
    private fun last(t: String) = PdfText.Line(t, 50f, 200f)
    private fun centred(t: String, half: Float) = PdfText.Line(t, 210f - half, 210f + half)

    private val l1 = "Marek zatrzymał się w pół kroku i nasłuchiwał, ktoś stał po drugiej"
    private val l2 = "stronie drzwi i był tego pewien, choć nie słyszał ani jednego kroku"

    private fun chapterPage() = PdfText.Page(
        420f,
        listOf(
            centred("I", 4f),
            centred("Drzwi", 20f),
            full(l1), full(l2), last("na schodach."),
            indented(l1), full(l2), full(l1), last("w sieni"),
            centred("*", 3f),
            full(l1), full(l2), last("i tyle."),
            indented(l1), full(l2), full("koniec akapitu, który nie kończy się kropką na krótkiej linii,"), last("tak jak tutaj"),
        ),
    )

    @Test
    fun centredLinesMakeTitleAndBreakIndentsMakeParagraphs() {
        val text = PdfText.toPlainText(listOf(chapterPage()))
        assertTrue(text, text.startsWith("${PdfText.HEADING_MARK}I – Drzwi\n\n"))
        val paragraphs = text.split("\n\n").drop(1)
        assertEquals(text, 5, paragraphs.size)
        assertEquals(Sentences.SCENE_BREAK, paragraphs[2])
        assertTrue(paragraphs[1].endsWith("w sieni"))
    }

    @Test
    fun romanChapterNumberAtTheTopIsNotAPageNumber() {
        val book = BookParser.parseTxt(PdfText.toPlainText(listOf(chapterPage(), chapterPage())), "x")
        assertEquals(listOf("I – Drzwi", "I – Drzwi"), book.chapters.map { it.title })
    }

    @Test
    fun sceneBreakMarksTheNextSentenceAndIsNotRead() {
        val book = BookParser.parseTxt(PdfText.toPlainText(listOf(chapterPage())), "x")
        val sentences = Sentences.split(book.chapters.single().text)
        assertFalse(sentences.any { !it.text.any(Char::isLetter) })
        val marked = sentences.filter { it.breakBefore }
        assertEquals(1, marked.size)
        assertTrue(marked[0].text.startsWith("Marek"))
    }

    @Test
    fun inlineBreakFromOlderImportsIsSplitOut() {
        val s = Sentences.split("Coś się dopiero wydarzy. * Najważniejszy był jednak trzeci z piszących.")
        assertEquals(2, s.size)
        assertTrue(s[0].paragraphEnd)
        assertTrue(s[1].breakBefore)
        assertEquals("Najważniejszy był jednak trzeci z piszących.", s[1].text)
    }

    @Test
    fun breakAtParagraphStartIsSplitOut() {
        val s = Sentences.split("Nie powinien jej otwierać.\n\n* W paczce był zszywany zeszyt.")
        assertEquals(2, s.size)
        assertTrue(s[1].breakBefore)
        assertEquals("W paczce był zszywany zeszyt.", s[1].text)
    }

    @Test
    fun starLineIsABreakEvenWhereItIsNotCentred() {
        val page = chapterPage().let { p ->
            PdfText.Page(p.width, p.lines.map { if (it.text == "*") PdfText.Line("*", 64f, 70f) else it })
        }
        val text = PdfText.toPlainText(listOf(page))
        assertTrue(text, text.contains("\n\n${Sentences.SCENE_BREAK}\n\nMarek"))
        val plain = PdfText.toPlainText(listOf("$l1\n$l2\nkoniec sceny.\n*\nNowa scena zaczyna się tutaj."))
        assertTrue(plain, plain.contains("\n\n${Sentences.SCENE_BREAK}\n\nNowa scena"))
    }

    @Test
    fun capitalAndRomanTitlesWithoutPositions() {
        val chapter = "$l1\n$l2\nkoniec akapitu.\nKolejny akapit zaczyna się tutaj, a potem biegnie dalej przez całą\nlinię i jeszcze jedną, aż do kropki na końcu akapitu tutaj.\n".repeat(20)
        val text = PdfText.toPlainText(listOf("NASTĘPNE DRZWI\nrozdziały I–XI\nI. ZAMUROWANE\n$chapter", "II. ZBIEGI\n$chapter"))
        val book = BookParser.parseTxt(text, "x")
        assertEquals(listOf("I. ZAMUROWANE", "II. ZBIEGI"), book.chapters.map { it.title })
        assertTrue(book.chapters[1].text.startsWith("Marek"))
    }

    @Test
    fun tableOfContentsEntriesAreLinesOfTheirOwn() {
        val chapter = "$l1\n$l2\nkoniec akapitu.\nKolejny akapit zaczyna się tutaj, a potem biegnie dalej przez całą\nlinię i jeszcze jedną, aż do kropki na końcu akapitu tutaj.\n".repeat(20)
        val text = PdfText.toPlainText(
            listOf(
                "NASTĘPNE DRZWI\npowieść",
                "Spis treści\nI. ZAMUROWANE 3\nII. TRZY RAZY 9\nIII. ANTYKWARIAT ....... 14\nXIV. WSZYSTKICH ŚWIĘTYCH 102",
                "I. ZAMUROWANE\n$chapter\n„BRACIA OCZEKUJĄ!\"\n$chapter",
                "II. TRZY RAZY\n$chapter",
            ),
        )
        val book = BookParser.parseTxt(text, "x")
        assertEquals(listOf("Spis treści", "I. ZAMUROWANE", "II. TRZY RAZY"), book.chapters.map { it.title })
        val contents = book.chapters[0].text
        assertTrue(contents, contents.contains("I. ZAMUROWANE\n\nII. TRZY RAZY\n\nIII. ANTYKWARIAT\n\nXIV. WSZYSTKICH ŚWIĘTYCH"))
        assertTrue(contents, contents.none { it.isDigit() })
    }

    @Test
    fun plainTextContentsDoesNotMakeEmptyChapters() {
        val chapter = "$l1\n$l2\nkoniec akapitu.\nKolejny akapit zaczyna się tutaj, a potem biegnie dalej przez całą\nlinię i jeszcze jedną, aż do kropki na końcu akapitu tutaj.\n".repeat(20)
        val text = "Spis treści\n\nRozdział 1 ........ 3\nRozdział 2 ........ 12\nRozdział 12 ....... 98\n\n" +
            "Rozdział 1\n$chapter\nRozdział 2\n$chapter\nRozdział 12\n$chapter"
        val book = BookParser.parseTxt(text, "x")
        assertEquals(listOf("Spis treści", "Rozdział 1", "Rozdział 2", "Rozdział 12"), book.chapters.map { it.title })
        assertEquals("Rozdział 1\n\nRozdział 2\n\nRozdział 12", book.chapters[0].text)
        assertEquals("Drzwi", PdfText.withoutPageNumber("Drzwi.......5"))
        assertEquals("Rozdział 1", PdfText.withoutPageNumber("Rozdział 1 12"))
    }

    @Test
    fun aLoneCapitalLineWithANumberStaysATitle() {
        val chapter = "$l1\n$l2\nkoniec akapitu.\nKolejny akapit zaczyna się tutaj, a potem biegnie dalej przez całą\nlinię i jeszcze jedną, aż do kropki na końcu akapitu tutaj.\n".repeat(20)
        val text = PdfText.toPlainText(listOf("I. ZAMUROWANE\n$chapter", "WARSZAWA 1944\n$chapter"))
        assertEquals(listOf("I. ZAMUROWANE", "WARSZAWA 1944"), BookParser.parseTxt(text, "x").chapters.map { it.title })
    }

    @Test
    fun flagsSurviveTheFileAndOldFlagsStillRead() {
        val s = Sentence("Tekst.", paragraphEnd = true, breakBefore = true)
        assertEquals(s, Sentence.fromLine("${s.flag()}|${s.text}"))
        assertEquals(Sentence("Stare.", paragraphEnd = true), Sentence.fromLine("1|Stare."))
        assertEquals(Sentence("Stare.", paragraphEnd = false), Sentence.fromLine("0|Stare."))
    }
}
