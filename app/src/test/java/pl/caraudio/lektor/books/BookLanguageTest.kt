package pl.caraudio.lektor.books

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BookLanguageTest {
    @Test
    fun tellsPolishFromEnglish() {
        assertEquals("en", BookLanguage.detect("Although the family accepted the event pretty quickly and apportioned the runaway bride her dowry, the husband and wife began to lead a most disorderly life."))
        assertEquals("pl", BookLanguage.detect("Wokulski siedział w swoim gabinecie i nie mógł się skupić na rachunkach, które leżały przed nim."))
        assertEquals("pl", BookLanguage.detect("To jest dom, a w nim kot i pies."))
    }

    @Test
    fun sourceLineBreaksInHtmlAreSpaces() {
        val text = BookParser.htmlToText("<p>the husband and wife began\nto lead a most disorderly\nlife.</p><p>Second<br/>line</p>")
        assertFalse(text.contains("began\nto"))
        assertEquals("the husband and wife began to lead a most disorderly life.", text.substringBefore("\n").trim())
    }
}
