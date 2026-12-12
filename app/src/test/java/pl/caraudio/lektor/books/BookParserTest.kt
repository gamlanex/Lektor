package pl.caraudio.lektor.books

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BookParserTest {

    private val para = "To jest akapit testowy, który ma wystarczająco dużo znaków, żeby nie był za krótki. ".repeat(6)

    @Test
    fun txtSplitsOnChapterHeadings() {
        val text = "Rozdział 1\n\n$para\n\nRozdział 2. Noc\n\n$para\n\nIII\n\n$para"
        val book = BookParser.parse("Moja książka.txt", text.toByteArray())
        assertEquals("Moja książka", book.title)
        assertEquals(listOf("Rozdział 1", "Rozdział 2. Noc", "III"), book.chapters.map { it.title })
        assertTrue(book.chapters.all { it.text.startsWith("To jest akapit") })
    }

    @Test
    fun txtWithoutHeadingsIsSplitIntoParts() {
        val text = (1..400).joinToString("\n\n") { "Akapit numer $it. $para" }
        val book = BookParser.parse("x.txt", text.toByteArray())
        assertTrue(book.chapters.size > 1)
        assertEquals("Część 1", book.chapters.first().title)
        assertTrue(book.chapters.all { it.text.length <= 16_000 })
    }

    @Test
    fun txtInWindows1250IsDecoded() {
        val text = "Zażółć gęślą jaźń. $para"
        val book = BookParser.parse("stary.txt", text.toByteArray(charset("windows-1250")))
        assertTrue(book.chapters.first().text.startsWith("Zażółć gęślą jaźń."))
    }

    @Test
    fun epubFollowsSpineAndFoldsTinyDocuments() {
        val epub = zip(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to """<container><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
            "OEBPS/content.opf" to """
                <package><metadata><dc:title>Zagadka &amp; młyn</dc:title><dc:creator>Jan Kowalski</dc:creator></metadata>
                <manifest>
                  <item id="cover" href="cover.xhtml" media-type="application/xhtml+xml"/>
                  <item href="text/ch2.xhtml" id="c2" media-type="application/xhtml+xml"/>
                  <item id="c1" href="text/ch%201.xhtml" media-type="application/xhtml+xml"/>
                </manifest>
                <spine><itemref idref="cover"/><itemref idref="c1"/><itemref idref="c2"/></spine></package>
            """.trimIndent(),
            "OEBPS/cover.xhtml" to "<html><body><p>Okładka</p></body></html>",
            "OEBPS/text/ch 1.xhtml" to "<html><head><title>t</title><style>p{}</style></head><body><h2>Pierwszy</h2><p>$para</p><p>Drugi&nbsp;akapit &bdquo;cytat&rdquo;.</p></body></html>",
            "OEBPS/text/ch2.xhtml" to "<html><body><h1>Drugi <i>rozdział</i></h1><p>$para</p></body></html>",
        )
        val book = BookParser.parse("a.epub", epub)
        assertEquals("Zagadka & młyn", book.title)
        assertEquals("Jan Kowalski", book.author)
        assertEquals(listOf("Pierwszy", "Drugi rozdział"), book.chapters.map { it.title })
        // The cover page was folded into the first chapter, in spine order (not manifest order).
        assertTrue(book.chapters[0].text.startsWith("Okładka"))
        assertTrue(book.chapters[0].text.contains("Drugi akapit „cytat”."))
        assertTrue(!book.chapters[0].text.contains("p{}"))
    }

    @Test
    fun htmlToTextKeepsParagraphs() {
        assertEquals("Jeden.\n\nDwa\ntrzy.", BookParser.htmlToText("<p>Jeden.</p><p>Dwa<br/>trzy.</p>"))
    }

    private fun zip(vararg files: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, content) in files) {
                z.putNextEntry(ZipEntry(name))
                z.write(content.toByteArray())
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
