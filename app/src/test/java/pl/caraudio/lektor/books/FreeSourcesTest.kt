package pl.caraudio.lektor.books

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeSourcesTest {

    @Test
    fun gutenbergFeedGivesBooksAndSkipsSections() {
        val xml = """
            <feed>
            <entry><id>https://www.gutenberg.org/ebooks/authors/search.opds/?query=x</id><title>Authors</title></entry>
            <entry><id>https://www.gutenberg.org/ebooks/31536.opds</id><title>Pan Tadeusz (Polish)</title>
              <content type="text">Adam Mickiewicz</content></entry>
            <entry><id>https://www.gutenberg.org/ebooks/1342.opds</id><title>Pride &amp; Prejudice</title>
              <content type="text">Jane Austen</content></entry>
            </feed>
        """.trimIndent()
        val books = Gutenberg.parse(xml)
        assertEquals(listOf("gut:31536", "gut:1342"), books.map { it.slug })
        assertEquals("Pan Tadeusz", books[0].title)
        assertEquals("Adam Mickiewicz", books[0].author)
        assertEquals("Pride & Prejudice", books[1].title)
        assertEquals("https://www.gutenberg.org/cache/epub/1342/pg1342.cover.medium.jpg", books[1].thumb)
    }

    @Test
    fun wolneLekturyBestTitleFirst() {
        fun book(title: String, author: String, kind: String = "Epika") = WolneLektury.Book(title, title, author, kind, "")
        val all = listOf(
            book("Kłopoty pani Doroty", "Tadeusz Borowski"),
            book("Pan Tadeusz, czyli ostatni zajazd na Litwie", "Adam Mickiewicz"),
            book("Pan Tadeusz", "Ktoś Inny", "Liryka"),
            book("Lalka", "Bolesław Prus"),
        )
        assertEquals(
            listOf("Pan Tadeusz, czyli ostatni zajazd na Litwie", "Kłopoty pani Doroty"),
            WolneLektury.filter(all, "pan tadeusz", WolneLektury.Kind.PROSE).map { it.title },
        )
        assertEquals("Pan Tadeusz", WolneLektury.filter(all, "Pan Tadeusz").first().title)
        assertEquals(listOf("Lalka"), WolneLektury.filter(all, "boleslaw").map { it.title })
    }

    @Test
    fun liveProbe() {
        if (System.getenv("LIVE_SOURCES") == null) return
        val polish = Gutenberg.search("", Gutenberg.Language.POLISH)
        assertTrue(polish.isNotEmpty())
        val gut = BookParser.parse("x.epub", Gutenberg.download(polish.first().slug.removePrefix(Gutenberg.PREFIX)))
        assertTrue(gut.chapters.isNotEmpty())
        val wl = BookParser.parse("x.epub", WolneLektury.download("latarnik"))
        assertTrue(wl.chapters.sumOf { it.text.length } > 5000)
    }
}