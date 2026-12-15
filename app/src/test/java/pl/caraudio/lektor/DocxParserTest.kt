package pl.caraudio.lektor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.caraudio.lektor.books.BookParser
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocxParserTest {

    private fun zip(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            entries.forEach { (name, text) ->
                z.putNextEntry(ZipEntry(name))
                z.write(text.toByteArray())
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun p(text: String, style: String? = null) =
        "<w:p w:rsidR=\"00A1\">" + (style?.let { "<w:pPr><w:pStyle w:val=\"$it\"/></w:pPr>" } ?: "") +
            "<w:r><w:t xml:space=\"preserve\">$text</w:t></w:r></w:p>"

    // Polish Word: style ids are localized ("Nagwek1"), names stay English.
    private val styles = """
        <w:styles>
          <w:style w:type="paragraph" w:styleId="Tytu"><w:name w:val="Title"/></w:style>
          <w:style w:type="paragraph" w:styleId="Nagwek1"><w:name w:val="heading 1"/></w:style>
          <w:style w:type="paragraph" w:styleId="Nagwek2"><w:name w:val="heading 2"/></w:style>
        </w:styles>
    """.trimIndent()

    private val core = "<cp:coreProperties><dc:title>Moja powieść</dc:title><dc:creator>Jan Kowalski</dc:creator></cp:coreProperties>"

    private val long = "Zdanie, które ma sporo liter, żeby rozdział nie był za krótki. ".repeat(8)

    @Test
    fun chaptersFromHeadings() {
        val doc = "<w:document><w:body>" +
            p("Moja powieść", "Tytu") +
            p("Rozdział pierwszy", "Nagwek1") + p("Ala &amp; kot. $long") + p("Podtytuł", "Nagwek2") + p(long) +
            p("Rozdział drugi", "Nagwek1") +
            "<w:p><w:del><w:r><w:delText>skreślone</w:delText></w:r></w:del><w:r><w:t>Drugi tekst. $long</w:t></w:r></w:p>" +
            "</w:body></w:document>"
        val book = BookParser.parse("x.docx", zip("word/document.xml" to doc, "word/styles.xml" to styles, "docProps/core.xml" to core))
        assertEquals("Moja powieść", book.title)
        assertEquals("Jan Kowalski", book.author)
        assertEquals(listOf("Rozdział pierwszy", "Rozdział drugi"), book.chapters.map { it.title })
        assertTrue(book.chapters[0].text.contains("Ala & kot."))
        assertTrue(book.chapters[1].text.startsWith("Drugi tekst."))
        assertTrue(book.chapters[0].text.contains("Podtytuł")) // lower headings stay in the text
        assertFalse(book.chapters[1].text.contains("skreślone"))
    }

    @Test
    fun wordTableOfContentsIsAChapterWithEntriesWithoutPages() {
        val tocStyles = styles.replace(
            "</w:styles>",
            "<w:style w:type=\"paragraph\" w:styleId=\"Nagwekspisutreci\"><w:name w:val=\"TOC Heading\"/></w:style>" +
                "<w:style w:type=\"paragraph\" w:styleId=\"Spistreci1\"><w:name w:val=\"toc 1\"/></w:style></w:styles>",
        )
        // Word's entries: title, a tab, the page.
        fun entry(title: String, page: Int) = "<w:p><w:pPr><w:pStyle w:val=\"Spistreci1\"/></w:pPr>" +
            "<w:r><w:t>$title</w:t></w:r><w:r><w:tab/></w:r><w:r><w:t>$page</w:t></w:r></w:p>"
        val doc = "<w:document><w:body>" +
            p("Spis treści", "Nagwekspisutreci") + entry("Rozdział pierwszy", 3) + entry("Rozdział drugi", 12) +
            p("Rozdział pierwszy", "Nagwek1") + p("Ala ma kota. $long") +
            p("Rozdział drugi", "Nagwek1") + p("Drugi tekst. $long") +
            "</w:body></w:document>"
        val book = BookParser.parse("x.docx", zip("word/document.xml" to doc, "word/styles.xml" to tocStyles))
        assertEquals(listOf("Spis treści", "Rozdział pierwszy", "Rozdział drugi"), book.chapters.map { it.title })
        assertEquals("Rozdział pierwszy\n\nRozdział drugi", book.chapters[0].text)
    }

    @Test
    fun withoutHeadingsItIsReadInParts() {
        val doc = "<w:document><w:body>" + p("Pierwszy akapit. $long") + p("Drugi akapit. $long") + "</w:body></w:document>"
        val book = BookParser.parse("notatki.docx", zip("word/document.xml" to doc))
        assertEquals("notatki", book.title)
        assertEquals(1, book.chapters.size)
        assertTrue(book.chapters[0].text.startsWith("Pierwszy akapit."))
        assertTrue(book.chapters[0].text.contains("\n\nDrugi akapit."))
    }

    @Test(expected = BookParser.UnsupportedBook::class)
    fun oldWordIsRefusedWithAHint() {
        BookParser.parse("stary.doc", byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0, 0, 0, 0, 0, 0))
    }
}
