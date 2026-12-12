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
    private const val MAX_ENTRY_BYTES = 20 * 1024 * 1024

    class UnsupportedBook(message: String) : Exception(message)

    fun parse(fileName: String, bytes: ByteArray): LocalBook {
        val name = fileName.substringBeforeLast('.')
        return when {
            fileName.endsWith(".epub", ignoreCase = true) || isZip(bytes) -> parseEpub(bytes, name)
            fileName.endsWith(".txt", ignoreCase = true) || !looksBinary(bytes) -> parseTxt(decodeText(bytes), name)
            else -> throw UnsupportedBook("Nieobsługiwany format: $fileName (obsługiwane: EPUB, TXT i PDF z tekstem)")
        }
    }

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
        for (raw in lines) {
            val line = raw.trim()
            if (line.isNotEmpty() && line.length <= 70 && HEADING.matches(line)) {
                flush()
                title = line
            } else {
                body.append(raw).append('\n')
            }
        }
        flush()
        // No headings found (or only a tiny preface): fixed-size parts at paragraph boundaries.
        val result = if (chapters.size <= 1) splitIntoParts(normalize(text)) else foldTiny(chapters)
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
        Regex("<item\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(opf).forEach { m ->
            val attrs = attributes(m.value)
            val id = attrs["id"]
            val href = attrs["href"]
            if (id != null && href != null) manifest[id] = href
        }
        val spine = Regex("<itemref\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(opf)
            .mapNotNull { attributes(it.value)["idref"] }.toList()
        if (spine.isEmpty()) throw UnsupportedBook("EPUB bez spisu rozdziałów (spine)")

        val chapters = mutableListOf<BookChapter>()
        for (idref in spine) {
            val href = manifest[idref] ?: continue
            val path = resolve(base, URLDecoder.decode(href.substringBefore('#'), "UTF-8"))
            val html = files[path]?.let { String(it, Charsets.UTF_8) } ?: continue
            val text = htmlToText(html)
            if (text.isBlank()) continue
            val heading = Regex("(?is)<h[1-3][^>]*>(.*?)</h[1-3]>").find(html)?.groupValues?.get(1)
                ?: tagText(html, "title")
            val chapterTitle = heading?.let { htmlToText(it) }?.replace('\n', ' ')?.trim()
                ?.takeIf { it.isNotEmpty() && it.length <= 100 } ?: "Rozdział ${chapters.size + 1}"
            chapters += BookChapter(chapterTitle, text)
        }
        if (chapters.isEmpty()) throw UnsupportedBook("W tym EPUB nie ma tekstu do czytania")
        return LocalBook(title, author, foldTiny(chapters))
    }

    /** Cover, table of contents, dedication...: too short to be a chapter, joined with the next one. */
    private fun foldTiny(chapters: List<BookChapter>): List<BookChapter> {
        val out = mutableListOf<BookChapter>()
        var pending: BookChapter? = null
        for (c in chapters) {
            val merged = pending?.let { BookChapter(c.title, it.text + "\n\n" + c.text) } ?: c
            if (merged.text.length < MIN_CHAPTER_CHARS) pending = BookChapter(merged.title, merged.text)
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
        s = s.replace(Regex("(?i)<br\\s*/?>"), "\n")
        s = s.replace(Regex("(?i)</(p|div|h[1-6]|li|blockquote|tr|section|article|dd|dt)>"), "\n\n")
        s = s.replace(Regex("(?s)<[^>]+>"), "")
        return normalize(decodeEntities(s))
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
