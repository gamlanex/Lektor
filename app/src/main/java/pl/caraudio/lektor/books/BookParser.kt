package pl.caraudio.lektor.books

import java.io.ByteArrayInputStream
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipInputStream

/** A book from the phone's storage, as plain text split into chapters (read out by Piper). */
data class LocalBook(val title: String, val author: String, val chapters: List<BookChapter>)

data class BookChapter(val title: String, val text: String)

/**
 * Reads TXT and EPUB into [LocalBook]. Pure Kotlin (no Android APIs), so it is unit tested on the JVM.
 * EPUB: container.xml -> OPF -> spine order; each XHTML document becomes a chapter, tiny ones (cover,
 * table of contents, dedication) are folded into the next. TXT: chapters by headings ("Rozdział 3",
 * "III"), otherwise parts of about [TXT_PART_CHARS].
 */
object BookParser {

    private const val TXT_PART_CHARS = 15_000
    private const val MIN_CHAPTER_CHARS = 300
    private const val SPLIT_MIN_CHARS = 20_000
    private const val MAX_ENTRY_BYTES = 20 * 1024 * 1024

    class UnsupportedBook(message: String) : Exception(message)

    fun parse(fileName: String, bytes: ByteArray): LocalBook {
        val name = fileName.substringBeforeLast('.')
        return when {
            isOldWord(bytes) || fileName.endsWith(".doc", ignoreCase = true) ->
                throw UnsupportedBook("To stary format Worda (.doc). Otwórz go w Wordzie i zapisz jako .docx – wtedy Lektor go przeczyta.")
            isZip(bytes) && (fileName.endsWith(".docx", ignoreCase = true) || hasEntry(bytes, "word/document.xml")) -> parseDocx(bytes, name)
            fileName.endsWith(".epub", ignoreCase = true) || isZip(bytes) -> parseEpub(bytes, name)
            fileName.endsWith(".txt", ignoreCase = true) || !looksBinary(bytes) -> parseTxt(decodeText(bytes), name)
            else -> throw UnsupportedBook("Nieobsługiwany format: $fileName (obsługiwane: EPUB, DOCX, TXT i PDF z tekstem)")
        }
    }

    // ---------- DOCX ----------

    /**
     * Word: word/document.xml paragraph by paragraph. Chapters start at headings - paragraphs whose style
     * is "heading N"/"Title" (styles.xml keeps the English names in any language of Word) or that carry an
     * outline level; the top level present is used. Without headings: parts as for TXT. Images, comments
     * and deleted text (tracked changes) are left out; tables are read row by row as plain text.
     */
    fun parseDocx(bytes: ByteArray, fallbackTitle: String): LocalBook {
        val files = unzip(bytes)
        val document = files["word/document.xml"]?.let { String(it, Charsets.UTF_8) }
            ?: throw UnsupportedBook("To nie jest poprawny plik DOCX (brak word/document.xml)")
        val core = files["docProps/core.xml"]?.let { String(it, Charsets.UTF_8) }
        val title = core?.let { tagText(it, "dc:title") }?.let(::decodeEntities)?.trim().orEmpty().ifBlank { fallbackTitle }
        val author = core?.let { tagText(it, "dc:creator") }?.let(::decodeEntities)?.trim().orEmpty()

        // Style id -> heading level (0 = Title, 1.. = Heading N), from names or outline levels.
        val levels = mutableMapOf<String, Int>()
        val tocStyles = mutableSetOf<String>() // Word's table of contents: "TOC Heading", "toc 1".."toc 9"
        files["word/styles.xml"]?.let { String(it, Charsets.UTF_8) }?.let { styles ->
            Regex("(?s)<w:style\\b([^>]*)>(.*?)</w:style>").findAll(styles).forEach { m ->
                val id = attributes(m.groupValues[1])["w:styleid"] ?: return@forEach
                val body = m.groupValues[2]
                val styleName = Regex("<w:name\\s+w:val=\"([^\"]*)\"").find(body)?.groupValues?.get(1)?.lowercase().orEmpty()
                if (styleName == "toc heading" || styleName.matches(Regex("toc \\d"))) {
                    tocStyles += id
                    return@forEach
                }
                val level = when {
                    styleName == "title" -> 0
                    styleName.startsWith("heading ") -> styleName.removePrefix("heading ").toIntOrNull()
                    else -> Regex("<w:outlineLvl\\s+w:val=\"(\\d)\"").find(body)?.groupValues?.get(1)?.toIntOrNull()?.plus(1)
                }
                if (level != null) levels[id] = level
            }
        }

        data class Para(val text: String, val level: Int?, val toc: Boolean = false)
        val body = document.substringAfter("<w:body", document)
        val paragraphs = Regex("(?s)<w:p\\b[^>]*?(?:/>|>(.*?)</w:p>)").findAll(body).map { m ->
            val xml = m.groupValues[1]
            val style = Regex("<w:pStyle\\s+w:val=\"([^\"]*)\"").find(xml)?.groupValues?.get(1)
            val outline = Regex("<w:outlineLvl\\s+w:val=\"(\\d)\"").find(xml)?.groupValues?.get(1)?.toIntOrNull()?.plus(1)
            val text = Regex("(?s)<w:t\\b[^>]*>(.*?)</w:t>|<w:tab\\b[^>]*/>|<w:br\\b[^>]*/>").findAll(xml).joinToString("") { t ->
                when {
                    t.value.startsWith("<w:tab") -> " "
                    t.value.startsWith("<w:br") -> "\n"
                    else -> decodeEntities(t.groupValues[1])
                }
            }
            if (style != null && style in tocStyles) Para(text.trim(), null, toc = true)
            else Para(text.trim(), style?.let { levels[it] } ?: outline)
        }.filter { it.text.isNotEmpty() }.toList()
        if (paragraphs.isEmpty()) throw UnsupportedBook("W tym DOCX nie ma tekstu do czytania")

        // The document title (style Title) is not a chapter; chapters start at the top heading level used.
        val top = paragraphs.mapNotNull { it.level }.filter { it >= 1 }.minOrNull()
        val chapters = mutableListOf<BookChapter>()
        var chapterTitle: String? = null
        val text = StringBuilder()
        fun flush() {
            val t = normalize(text.toString())
            if (t.isNotEmpty()) chapters += BookChapter(chapterTitle ?: "Wstęp", t)
            text.clear()
        }
        var inContents = false
        for (p in paragraphs) {
            if (p.toc) {
                // Word's table of contents: a chapter of its own ("Spis treści"), entries without pages.
                if (!inContents) {
                    flush()
                    inContents = true
                    chapterTitle = "Spis treści"
                }
                if (PdfText.isContentsTitle(p.text)) chapterTitle = p.text
                else text.append(PdfText.withoutPageNumber(p.text.replace('\n', ' '))).append("\n\n")
                continue
            }
            if (inContents) {
                // Text after the contents, before the next heading, is not part of it.
                flush()
                inContents = false
                chapterTitle = null
            }
            if (top != null && p.level == top && p.text.length <= 100) {
                flush()
                chapterTitle = p.text.replace('\n', ' ')
            } else {
                text.append(p.text).append("\n\n")
            }
        }
        flush()
        val result = if (chapters.size <= 1) splitIntoParts(normalize(paragraphs.joinToString("\n\n") { it.text })) else foldTiny(chapters)
        return LocalBook(title, author, result)
    }

    private fun isOldWord(b: ByteArray) =
        b.size > 8 && b[0] == 0xD0.toByte() && b[1] == 0xCF.toByte() && b[2] == 0x11.toByte() && b[3] == 0xE0.toByte()

    private fun hasEntry(bytes: ByteArray, name: String): Boolean = runCatching {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            generateSequence { zip.nextEntry }.any { it.name == name }
        }
    }.getOrDefault(false)

    // ---------- TXT ----------

    /** UTF-8 if it decodes cleanly, otherwise Windows-1250 (old Polish text files). */
    fun decodeText(bytes: ByteArray): String {
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            String(bytes, Charset.forName("windows-1250"))
        }
        return text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
    }

    private val HEADING = Regex(
        "^(rozdział|rozdzial|część|czesc|księga|ksiega|chapter|prolog|epilog)\\b.{0,60}$|^[IVXLC]{1,7}\\.?$|^\\d{1,3}\\.?$",
        RegexOption.IGNORE_CASE,
    )

    fun parseTxt(text: String, fallbackTitle: String): LocalBook {
        val lines = text.lines()
        val chapters = mutableListOf<BookChapter>()
        var title: String? = null
        val body = StringBuilder()
        fun flush() {
            val chapterText = normalize(body.toString())
            if (chapterText.isNotEmpty()) chapters += BookChapter(title ?: "Wstęp", chapterText)
            body.clear()
        }
        // Table of contents: "Rozdział 3 ..... 17" would look like a chapter title; entries are plain lines.
        val contents = PdfText.contentsEntries(lines, chapterWords = true)
        for ((index, raw) in lines.withIndex()) {
            val line = raw.trim()
            val entry = contents[index]
            if (entry != null) {
                body.append("\n").append(entry).append("\n\n")
            } else if (PdfText.isContentsTitle(line)) {
                flush()
                title = line
            } else if (line.startsWith(PdfText.HEADING_MARK)) {
                // A title by the PDF layout (centred line).
                flush()
                title = line.drop(1).trim()
            } else if (line.isNotEmpty() && line.length <= 70 && HEADING.matches(line)) {
                flush()
                title = line
            } else {
                body.append(raw).append('\n')
            }
        }
        flush()
        // No headings found (or only a tiny preface): fixed-size parts at paragraph boundaries.
        val result = if (chapters.size <= 1) splitIntoParts(normalize(text.replace(PdfText.HEADING_MARK.toString(), ""))) else foldTiny(chapters)
        return LocalBook(fallbackTitle, "", result)
    }

    private fun splitIntoParts(text: String): List<BookChapter> {
        val parts = mutableListOf<BookChapter>()
        val current = StringBuilder()
        for (paragraph in text.split("\n\n")) {
            if (current.length + paragraph.length > TXT_PART_CHARS && current.isNotEmpty()) {
                parts += BookChapter("Część ${parts.size + 1}", current.toString().trim())
                current.clear()
            }
            current.append(paragraph).append("\n\n")
        }
        if (current.isNotBlank()) parts += BookChapter("Część ${parts.size + 1}", current.toString().trim())
        return parts
    }

    // ---------- EPUB ----------

    fun parseEpub(bytes: ByteArray, fallbackTitle: String): LocalBook {
        val files = unzip(bytes)
        val container = files["META-INF/container.xml"]?.let { String(it, Charsets.UTF_8) }
            ?: throw UnsupportedBook("To nie jest poprawny plik EPUB (brak container.xml)")
        val opfPath = Regex("full-path\\s*=\\s*\"([^\"]+)\"").find(container)?.groupValues?.get(1)
            ?: throw UnsupportedBook("EPUB bez opisu zawartości (OPF)")
        val opf = files[opfPath]?.let { String(it, Charsets.UTF_8) } ?: throw UnsupportedBook("Brak pliku $opfPath")
        val base = opfPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }

        val title = tagText(opf, "dc:title")?.let(::decodeEntities)?.trim().orEmpty().ifBlank { fallbackTitle }
        val author = tagText(opf, "dc:creator")?.let(::decodeEntities)?.trim().orEmpty()

        val manifest = mutableMapOf<String, String>()
        // The EPUB 3 navigation document is the reader's own table of contents (links, not text):
        // reading systems do not show it as a page, and read aloud it is a list of chapter names.
        val navIds = mutableSetOf<String>()
        Regex("<item\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(opf).forEach { m ->
            val attrs = attributes(m.value)
            val id = attrs["id"]
            val href = attrs["href"]
            if (id != null && href != null) manifest[id] = href
            if (id != null && attrs["properties"]?.split(' ')?.contains("nav") == true) navIds += id
        }
        // linear="no": pages outside the reading order (pop-up notes, a second cover).
        val spine = Regex("<itemref\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(opf)
            .map { attributes(it.value) }
            .filter { it["linear"]?.lowercase() != "no" && it["idref"] !in navIds }
            .mapNotNull { it["idref"] }.toList()
        if (spine.isEmpty()) throw UnsupportedBook("EPUB bez spisu rozdziałów (spine)")

        // Wolne Lektury put fundraising appeals between chapters as their own documents (fund0.xhtml…,
        // support.xhtml); read aloud they would interrupt the book. The credits page (last.xhtml) stays.
        val wolneLektury = opf.contains("wolnelektury", ignoreCase = true)
        // Project Gutenberg EPUBs hold many chapters per document: split on headings (other books keep theirs).
        val gutenberg = opf.contains("gutenberg.org", ignoreCase = true)
        val chapters = mutableListOf<BookChapter>()
        for (idref in spine) {
            val href = manifest[idref] ?: continue
            if (wolneLektury && isWolneLekturyAppeal(href)) continue
            // Their title page repeats author and title above a note and an ISBN; the book's own first
            // page has the title again, and the credits page at the end keeps the note and licence.
            if (wolneLektury && href.substringAfterLast('/').lowercase() == "title.xhtml") continue
            val path = resolve(base, URLDecoder.decode(href.substringBefore('#'), "UTF-8"))
            // Project Gutenberg's licence header and footer are boilerplate, not the book.
            val html = files[path]?.let { String(it, Charsets.UTF_8) }
                ?.replace(Regex("(?is)<(section|header|footer|div)\\b[^>]*\\bid=\"pg-(header|footer)\".*?</\\1>"), " ") ?: continue
            for (part in if (gutenberg) splitOnHeadings(html) else listOf(html)) {
                val text = htmlToText(part)
                if (text.isBlank()) continue
                val heading = Regex("(?is)<h[1-3][^>]*>(.*?)</h[1-3]>").find(part)?.groupValues?.get(1)
                    ?: tagText(html, "title")
                val chapterTitle = heading?.let { htmlToText(it) }?.replace('\n', ' ')?.trim()
                    ?.takeIf { it.isNotEmpty() && it.length <= 100 } ?: "Rozdział ${chapters.size + 1}"
                chapters += BookChapter(chapterTitle, withoutLeadingTitle(chapterTitle, text))
            }
        }
        if (chapters.isEmpty()) throw UnsupportedBook("W tym EPUB nie ma tekstu do czytania")
        return LocalBook(title, author, foldTiny(chapters))
    }

    /**
     * One big document holding many chapters (Project Gutenberg puts whole books in one or two files):
     * split before each heading of the level that repeats most (at least three times). Ordinary EPUBs,
     * one chapter per document, come back whole.
     */
    fun splitOnHeadings(html: String): List<String> {
        if (html.length < SPLIT_MIN_CHARS) return listOf(html)
        val level = (1..3).map { l -> l to Regex("(?i)<h$l\\b").findAll(html).count() }
            .filter { it.second >= 3 }.maxByOrNull { it.second }?.first ?: return listOf(html)
        val starts = Regex("(?i)<h$level\\b").findAll(html).map { it.range.first }.toList()
        val parts = mutableListOf<String>()
        // Text before the first heading (a title page, a motto) goes with the first chapter.
        for ((i, start) in starts.withIndex()) {
            val from = if (i == 0) 0 else start
            val to = if (i + 1 < starts.size) starts[i + 1] else html.length
            parts += html.substring(from, to)
        }
        return parts
    }

    /** Cover, table of contents, dedication...: too short to be a chapter, joined with the next one. */
    private fun foldTiny(chapters: List<BookChapter>): List<BookChapter> {
        val out = mutableListOf<BookChapter>()
        var pending: BookChapter? = null
        for (c in chapters) {
            val merged = pending?.let { BookChapter(c.title, it.text + "\n\n" + c.text) } ?: c
            // A table of contents is short but stays a chapter of its own, under its title.
            if (merged.text.length < MIN_CHAPTER_CHARS && !PdfText.isContentsTitle(c.title)) pending = BookChapter(merged.title, merged.text)
            else {
                out += merged
                pending = null
            }
        }
        pending?.let { p -> if (out.isEmpty()) out += p else out[out.lastIndex] = out.last().let { BookChapter(it.title, it.text + "\n\n" + p.text) } }
        return out
    }

    private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
        val files = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val data = zip.readBytes()
                if (data.size > MAX_ENTRY_BYTES) continue
                // Text parts only are needed; images are skipped to save memory.
                val n = entry.name.lowercase()
                if (n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".gif") ||
                    n.endsWith(".ttf") || n.endsWith(".otf") || n.endsWith(".woff")
                ) continue
                files[entry.name] = data
            }
        }
        return files
    }

    fun isWolneLekturyAppeal(href: String): Boolean =
        href.substringAfterLast('/').substringBefore('#').lowercase().let { it == "support.xhtml" || Regex("fund\\d+\\.x?html").matches(it) }

    private fun resolve(base: String, href: String): String {
        val parts = ArrayDeque<String>()
        (base + href).split('/').forEach { p ->
            when (p) {
                "", "." -> {}
                ".." -> if (parts.isNotEmpty()) parts.removeLast()
                else -> parts.addLast(p)
            }
        }
        return parts.joinToString("/")
    }

    private fun attributes(tag: String): Map<String, String> =
        Regex("([\\w:-]+)\\s*=\\s*(\"([^\"]*)\"|'([^']*)')").findAll(tag)
            .associate { it.groupValues[1].lowercase() to (it.groupValues[3].ifEmpty { it.groupValues[4] }) }

    private fun tagText(xml: String, tag: String): String? =
        Regex("(?is)<$tag\\b[^>]*>(.*?)</$tag>").find(xml)?.groupValues?.get(1)

    // ---------- HTML -> text ----------

    fun htmlToText(html: String): String {
        var s = html.replace(Regex("(?is)<(script|style|head)\\b[^>]*>.*?</\\1>"), " ")
        // Line breaks in the source are only how the file was written (Gutenberg wraps every ~75
        // letters): in HTML they are spaces. Real breaks come from <br> and block tags below.
        s = s.replace(Regex("\\s+"), " ")
        // Footnote markers ("elementarnych¹"): a link or superscript holding just a number or a star.
        s = s.replace(NOTE_REF, "")
        // Headings start their paragraph with a marker: the reader shows them as headings.
        s = s.replace(Regex("(?i)<h[1-6]\\b[^>]*>"), "\n\n${Sentences.HEADING}")
        s = s.replace(Regex("(?i)<br\\s*/?>"), "\n")
        s = s.replace(Regex("(?i)</(p|div|h[1-6]|li|blockquote|tr|section|article|dd|dt)>"), "\n\n")
        s = s.replace(Regex("(?s)<[^>]+>"), "")
        return normalize(decodeEntities(s))
    }

    private val NOTE_REF = Regex(
        "(?is)<a\\b[^>]*>\\s*(?:<sup\\b[^>]*>)?\\s*[\\[(]?(?:\\d{1,3}|\\*{1,3})[\\])]?\\s*(?:</sup>)?\\s*</a>" +
            "|<sup\\b[^>]*>\\s*(?:<a\\b[^>]*>)?\\s*[\\[(]?(?:\\d{1,3}|\\*{1,3})[\\])]?\\s*(?:</a>)?\\s*</sup>",
    )

    /**
     * The chapter's text without its first paragraph when that only repeats [title] (the reader shows
     * the chapter title above the text already).
     */
    fun withoutLeadingTitle(title: String, text: String): String {
        fun norm(s: String) = s.uppercase().filter { it.isLetterOrDigit() }
        val trimmed = text.trimStart()
        val end = trimmed.indexOf("\n\n").let { if (it < 0) trimmed.length else it }
        val first = trimmed.substring(0, end)
        return if (norm(first).isNotEmpty() && norm(first) == norm(title)) trimmed.substring(end).trimStart() else text
    }

    private val NAMED = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
        "hellip" to "…", "mdash" to "—", "ndash" to "–", "laquo" to "«", "raquo" to "»",
        "bdquo" to "„", "ldquo" to "“", "rdquo" to "”", "lsquo" to "‘", "rsquo" to "’", "shy" to "",
    )

    fun decodeEntities(s: String): String = Regex("&(#x[0-9a-fA-F]+|#\\d+|[a-zA-Z]+);").replace(s) { m ->
        val e = m.groupValues[1]
        when {
            e.startsWith("#x") || e.startsWith("#X") -> e.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) }
            e.startsWith("#") -> e.substring(1).toIntOrNull()?.let { String(Character.toChars(it)) }
            else -> NAMED[e]
        } ?: m.value
    }

    /** One space between words, paragraphs separated by one blank line. */
    fun normalize(text: String): String = text.lines()
        .map { it.replace(Regex("[ \\t\\u00A0\\u2007\\u202F]+"), " ").trim() }
        .joinToString("\n")
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()

    private fun isZip(b: ByteArray) = b.size > 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte()

    private fun looksBinary(b: ByteArray): Boolean = b.take(4096).count { it == 0.toByte() } > 0
}
