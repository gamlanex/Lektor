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
    fun wolneLekturyAppealsAreLeftOutButCreditsStay() {
        val epub = zip(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to """<container><rootfiles><rootfile full-path="EPUB/content.opf"/></rootfiles></container>""",
            "EPUB/content.opf" to """
                <package><metadata><dc:title>Lalka</dc:title><dc:publisher>Fundacja Wolne Lektury</dc:publisher></metadata>
                <manifest>
                  <item id="logo" href="logo_wolnelektury.png"/>
                  <item id="p1" href="part1.xhtml"/><item id="f0" href="fund0.xhtml"/>
                  <item id="p2" href="part2.xhtml"/><item id="s" href="support.xhtml"/><item id="l" href="last.xhtml"/>
                </manifest>
                <spine><itemref idref="p1"/><itemref idref="f0"/><itemref idref="p2"/><itemref idref="s"/><itemref idref="l"/></spine></package>
            """.trimIndent(),
            "EPUB/logo_wolnelektury.png" to "png",
            "EPUB/part1.xhtml" to "<html><body><h2>I. Pierwszy</h2><p>$para</p></body></html>",
            "EPUB/fund0.xhtml" to "<html><body><p>Wolne Lektury nie mają stałego finansowania. $para</p></body></html>",
            "EPUB/part2.xhtml" to "<html><body><h2>II. Drugi</h2><p>$para</p></body></html>",
            "EPUB/support.xhtml" to "<html><body><h2>Wesprzyj Wolne Lektury!</h2><p>$para</p></body></html>",
            "EPUB/last.xhtml" to "<html><body><h2>Strona redakcyjna</h2><p>Licencja. $para</p></body></html>",
        )
        val book = BookParser.parse("lalka.epub", epub)
        assertEquals(listOf("I. Pierwszy", "II. Drugi", "Strona redakcyjna"), book.chapters.map { it.title })
        assertTrue(book.chapters.none { "finansowania" in it.text })
    }

    @Test
    fun gutenbergBoilerplateIsDroppedAndBigDocumentsSplitOnHeadings() {
        val chapter = { n: String -> "<h2>KSIĘGA $n.</h2><p>${para.repeat(16)}</p>" }
        val epub = zip(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to """<container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>""",
            "OEBPS/content.opf" to """
                <package><metadata><dc:title>Pan Tadeusz</dc:title><dc:source>https://www.gutenberg.org/files/31536</dc:source></metadata>
                <manifest><item id="a" href="a.xhtml"/><item id="b" href="b.xhtml"/></manifest>
                <spine><itemref idref="a"/><itemref idref="b"/></spine></package>
            """.trimIndent(),
            "OEBPS/a.xhtml" to "<html><body><header class=\"pg-boilerplate\" id=\"pg-header\"><h2>The Project Gutenberg eBook of Pan Tadeusz</h2>" +
                "<div>licence</div></header>" + listOf("PIERWSZA", "DRUGA", "TRZECIA").joinToString("") { chapter(it) } + "</body></html>",
            "OEBPS/b.xhtml" to "<html><body><footer id=\"pg-footer\"><h2>THE FULL PROJECT GUTENBERG LICENSE</h2><p>${para.repeat(5)}</p></footer></body></html>",
        )
        val book = BookParser.parse("pg31536.epub", epub)
        assertEquals(listOf("KSIĘGA PIERWSZA.", "KSIĘGA DRUGA.", "KSIĘGA TRZECIA."), book.chapters.map { it.title })
        assertTrue(book.chapters.none { "Gutenberg" in it.text || "licence" in it.text })
    }

    @Test
    fun headingsAreMarkedAndFootnoteNumbersDropped() {
        val text = BookParser.htmlToText(
            "<h2>Październik</h2><h3>Pierwszy dzień szkoły</h3>" +
                "<p>Do szkół elementarnych<a class=\"anchor\" href=\"annotations.xhtml#a1\"><sup>1</sup></a> chodzą chłopcy.</p>",
        )
        val s = Sentences.split(text)
        assertEquals(listOf("Październik", "Pierwszy dzień szkoły", "Do szkół elementarnych chodzą chłopcy."), s.map { it.text })
        assertEquals(listOf(true, true, false), s.map { it.heading })
        assertEquals(s, s.map { Sentence.fromLine("${it.flag()}|${it.text}") })
    }

    @Test
    fun longPausesAfterHeadingsAndBeforeChapters() {
        val s = Sentences.split("${Sentences.HEADING}Rozdział pierwszy\n\nPierwsze zdanie tego rozdziału jest wystarczająco długie, żeby stać osobno. Drugie zdanie też ma swoją długość i nie zostanie połączone.\n\nKoniec akapitu.")
        assertEquals(
            listOf(SpeechStream.HEADING_PAUSE_MS, SpeechStream.SENTENCE_PAUSE_MS, SpeechStream.PARAGRAPH_PAUSE_MS, SpeechStream.PARAGRAPH_PAUSE_MS),
            s.map { it.pauseMs() },
        )
        assertEquals(SpeechStream.CHAPTER_PAUSE_MS, s.last().copy(chapterEnd = true).pauseMs())
    }

    @Test
    fun navigationDocumentAndNonLinearPagesAreNotRead() {
        val toc = (1..12).joinToString("") { "<li><a href=\"c.xhtml#r$it\">Rozdział $it Tytuł rozdziału numer $it</a></li>" }
        val epub = zip(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to """<container><rootfiles><rootfile full-path="EPUB/content.opf"/></rootfiles></container>""",
            "EPUB/content.opf" to """
                <package><metadata><dc:title>Alicja</dc:title></metadata>
                <manifest><item id="nav" href="nav.xhtml" properties="nav"/><item id="c" href="c.xhtml"/><item id="n" href="notes.xhtml"/></manifest>
                <spine><itemref idref="nav"/><itemref idref="c"/><itemref idref="n" linear="no"/></spine></package>
            """.trimIndent(),
            "EPUB/nav.xhtml" to "<html><body><nav><h1>Spis treści</h1><ol>$toc</ol></nav></body></html>",
            "EPUB/c.xhtml" to "<html><body><h2>Rozdział 1</h2><p>$para</p></body></html>",
            "EPUB/notes.xhtml" to "<html><body><h2>Przypisy</h2><p>$para</p></body></html>",
        )
        val book = BookParser.parse("alicja.epub", epub)
        assertEquals(listOf("Rozdział 1"), book.chapters.map { it.title })
    }

    @Test
    fun appealFileNamesCountOnlyInWolneLekturyBooks() {
        assertTrue(BookParser.isWolneLekturyAppeal("fund12.xhtml"))
        assertTrue(BookParser.isWolneLekturyAppeal("EPUB/support.xhtml"))
        assertTrue(!BookParser.isWolneLekturyAppeal("fundusze.xhtml"))
        assertTrue(!BookParser.isWolneLekturyAppeal("part3.xhtml"))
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
