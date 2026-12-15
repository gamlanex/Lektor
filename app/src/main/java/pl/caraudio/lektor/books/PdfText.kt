package pl.caraudio.lektor.books

/**
 * Text pages of a PDF -> plain text for [BookParser.parseTxt]. Pure Kotlin (unit tested).
 * PDF text comes in printed lines: page numbers and running headers are dropped, words split by a
 * hyphen at the line end are joined, lines are joined into paragraphs, chapter headings stay alone.
 * Where the PDF engine gives each line's position, the layout tells more: an indented first line starts
 * a paragraph, a centred line is a chapter title (consecutive ones joined: "I – Drzwi") and a centred
 * line without letters ("*", "* * *") is a scene break.
 */
object PdfText {

    /** A printed line; [left]/[right] in page points, NaN when the engine gave no position. */
    class Line(val text: String, val left: Float = Float.NaN, val right: Float = Float.NaN)

    class Page(val width: Float, val lines: List<Line>)

    /** Below this many letters per page on average the PDF is taken for a scan (images only). */
    const val MIN_CHARS_PER_PAGE = 80

    /** Marks a line [BookParser.parseTxt] must take for a chapter title, whatever it says. */
    const val HEADING_MARK = '\u0001'

    private val PAGE_NUMBER = Regex("^(-\\s*)?\\d{1,4}(\\s*-)?$|^(strona|str\\.|page)\\s*\\d{1,4}(\\s*(z|/|of)\\s*\\d{1,4})?$", RegexOption.IGNORE_CASE)
    private val ROMAN = Regex("^[ivxlc]{1,6}$", RegexOption.IGNORE_CASE)
    private val ROMAN_TITLE = Regex("^[IVXLC]{1,7}\\.\\s+\\S.*$")
    private val HEADING = Regex(
        "^(rozdział|rozdzial|część|czesc|księga|ksiega|chapter|prolog|epilog)\\b.{0,60}$",
        RegexOption.IGNORE_CASE,
    )
    private val SENTENCE_END = Regex("[.!?…:;\"”»)]$")
    private val CONTENTS = Regex("^(spis treści|spis tresci|treść|tresc|contents|table of contents)$", RegexOption.IGNORE_CASE)

    /** "I. ZAMUROWANE 3", "Rozdział 2 ....... 17": a table of contents entry; group 1 without the page. */
    private val TOC_ENTRY = Regex("^(.{2,70}?)(?:\\s|[.…·_]{2,})[\\s.…·_]*(\\d{1,4})$")

    /** "Drzwi ....... 5" -> "Drzwi"; text without a page number at the end as it is. */
    fun withoutPageNumber(text: String): String =
        TOC_ENTRY.matchEntire(text.trim())?.groupValues?.get(1)?.trim()?.trimEnd('.', '…', '·', '_', ' ') ?: text.trim()
    fun isContentsTitle(title: String) = CONTENTS.matches(title.trim())

    private val BARE_CHAPTER_WORD = Regex("^(rozdział|rozdzial|część|czesc|księga|ksiega|chapter|tom|part)$", RegexOption.IGNORE_CASE)
    private const val QUOTES = "„\"“”«»'‚"

    /** Letters (no spaces) in all pages: tells text PDFs from scans. */
    fun letterCount(pages: List<String>): Int = pages.sumOf { p -> p.count { it.isLetter() } }

    fun isScan(pages: List<String>): Boolean =
        pages.isEmpty() || letterCount(pages) / pages.size < MIN_CHARS_PER_PAGE

    @JvmName("isScanPages")
    fun isScan(pages: List<Page>): Boolean = isScan(pages.map { p -> p.lines.joinToString("\n") { it.text } })

    /** Pages as bare text (no positions). */
    fun toPlainText(pages: List<String>): String =
        toPlainText(pages.map { page -> Page(0f, page.lines().map { Line(it) }) })

    private enum class Kind { TEXT, INDENTED, CENTRED }

    @JvmName("toPlainTextPages")
    fun toPlainText(pages: List<Page>): String {
        val pageLines = pages.map { page ->
            page.lines.map { Line(it.text.replace(Regex("\\s+"), " ").trim(), it.left, it.right) }.filter { it.text.isNotEmpty() }
        }
        val running = runningHeaders(pageLines.map { lines -> lines.map { it.text } })
        val lines = pageLines.flatMap { page ->
            page.filterIndexed { i, line -> !isPageNumber(line.text, i, page.size) && key(line.text) in running == false }
        }
        if (lines.isEmpty()) return ""
        val typical = lines.map { it.text.length }.sorted().let { it[it.size * 3 / 4] }
        val kinds = classify(lines, typical)
        val toc = contentsEntries(lines.map { it.text })

        val out = StringBuilder()
        var previous: String? = null
        val heading = mutableListOf<String>()
        fun flushHeading() {
            if (heading.isEmpty()) return
            out.append("\n\n").append(HEADING_MARK).append(heading.joinToString(" – ")).append("\n\n")
            heading.clear()
            previous = null
        }
        for ((index, line) in lines.withIndex()) {
            val text = line.text
            val kind = kinds[index]
            // A short line of only marks ("*", "* * *", "***") is a scene break wherever it stands.
            if (text.length <= 9 && !text.any { it.isLetterOrDigit() } && text.any { it in "*⁂#~•◆" }) {
                flushHeading()
                out.append("\n\n").append(Sentences.SCENE_BREAK).append("\n\n")
                previous = null
                continue
            }
            // Table of contents: its title is a heading, each entry a line of its own, without the page.
            if (CONTENTS.matches(text)) {
                flushHeading()
                heading += text
                flushHeading()
                continue
            }
            val entry = toc[index]
            if (entry != null) {
                flushHeading()
                out.append("\n\n").append(entry).append("\n\n")
                previous = null
                continue
            }
            if ((kind == Kind.CENTRED || isTitleLine(text)) && text.first() !in QUOTES) {
                if (text.length <= 70) {
                    heading += text
                    continue
                }
            }
            flushHeading()
            val prev = previous
            when {
                HEADING.matches(text) && text.length <= 70 -> {
                    out.append("\n\n").append(text).append("\n\n")
                    previous = null
                    continue
                }
                prev == null -> Unit
                prev.endsWith("-") && prev.length > 1 && prev[prev.length - 2].isLetter() && text.first().isLowerCase() -> {
                    // "przy-" + "kład" -> "przykład"
                    out.setLength(out.length - 1)
                    out.append(text)
                    previous = text
                    continue
                }
                kind == Kind.INDENTED -> out.append("\n\n")
                SENTENCE_END.containsMatchIn(prev) && prev.length < typical * 0.8 -> out.append("\n\n")
                else -> out.append(' ')
            }
            out.append(text)
            previous = text
        }
        flushHeading()
        return out.toString().replace(Regex("\n{3,}"), "\n\n").trim()
    }

    /**
     * Table of contents entries (title + page number), by line: the entry without its page, or null.
     * Only after a "Spis treści" line or in a run of at least 3, so "WARSZAWA 1944" alone stays a title.
     */
    fun contentsEntries(lines: List<String>, chapterWords: Boolean = false): Array<String?> {
        val entries = Array(lines.size) { i -> if (lines[i].isBlank()) null else tocEntry(lines[i].trim(), chapterWords) }
        val out = arrayOfNulls<String>(lines.size)
        var i = 0
        while (i < lines.size) {
            if (entries[i] == null) { i++; continue }
            // A run of entries; blank lines between them (plain text) do not end it.
            val run = mutableListOf<Int>()
            var j = i
            while (j < lines.size && (entries[j] != null || lines[j].isBlank())) {
                if (entries[j] != null) run += j
                j++
            }
            val before = (i - 1 downTo 0).firstOrNull { lines[it].isNotBlank() }?.let { lines[it].trim().trimStart(HEADING_MARK).trim() }
            if (run.size >= 3 || (before != null && CONTENTS.matches(before))) run.forEach { out[it] = entries[it] }
            i = j
        }
        return out
    }

    /**
     * [chapterWords]: "Rozdział 3 ..... 17" is an entry too (plain text, where BookParser decides). In a PDF
     * it is left alone, as BookParser would take "Rozdział 3" alone for a chapter; it sees the page then.
     */
    private fun tocEntry(text: String, chapterWords: Boolean): String? {
        if (TOC_ENTRY.matchEntire(text) == null) return null
        val title = withoutPageNumber(text)
        if (title.isEmpty() || title.first() in QUOTES) return null
        // "Rozdział 12" is a chapter's own title, not "Rozdział" on page 12.
        if (BARE_CHAPTER_WORD.matches(title)) return null
        if (HEADING.matches(title)) return title.takeIf { chapterWords }
        return title.takeIf { ROMAN_TITLE.matches(it) || isTitleLine(it) }
    }

    /** "I. ZAMUROWANE", "XI. Ostatni", "NASTĘPNE DRZWI": a title line whatever its position. */
    private fun isTitleLine(text: String): Boolean {
        if (text.length > 60) return false
        if (ROMAN_TITLE.matches(text)) return true
        val letters = text.count { it.isLetter() }
        return letters >= 3 && text.none { it.isLowerCase() } && !text.endsWith(",") && text.count { it == ' ' } <= 8
    }

    /**
     * Where each line stands against the text block: the margins are where full lines start and end.
     * Without positions (or too few) every line is plain text.
     */
    private fun classify(lines: List<Line>, typical: Int): List<Kind> {
        val placed = lines.filter { !it.left.isNaN() && !it.right.isNaN() && it.right > it.left }
        val full = placed.filter { it.text.length >= typical * 0.6 }
        if (full.size < 5) return lines.map { Kind.TEXT }
        // Most full lines are not indented: the most common start is the margin.
        val margin = full.groupingBy { Math.round(it.left) }.eachCount().maxBy { it.value }.key.toFloat()
        val rights = full.map { it.right }.sorted()
        val rightMargin = rights[rights.size * 9 / 10]
        val width = rightMargin - margin
        if (width <= 0f) return lines.map { Kind.TEXT }
        return lines.map { line ->
            if (line.left.isNaN() || line.right.isNaN()) return@map Kind.TEXT
            val off = line.left - margin
            val gap = rightMargin - line.right
            when {
                off > width * 0.06f && gap > width * 0.06f && Math.abs(off - gap) < maxOf(width * 0.04f, 6f) -> Kind.CENTRED
                off > width * 0.015f && off < width * 0.25f -> Kind.INDENTED
                else -> Kind.TEXT
            }
        }
    }

    /**
     * Page numbers sit in the first or last lines of a page. Roman ones only at the bottom: "I" at the
     * top of a page is a chapter number.
     */
    private fun isPageNumber(text: String, index: Int, count: Int): Boolean {
        val top = index < 2
        val bottom = index >= count - 2
        return (top || bottom) && PAGE_NUMBER.matches(text) || bottom && !top && ROMAN.matches(text)
    }

    /** Same line at the top or bottom of many pages (title, author, chapter name): not read out. */
    private fun runningHeaders(pages: List<List<String>>): Set<String> {
        if (pages.size < 4) return emptySet()
        val counts = HashMap<String, Int>()
        for (lines in pages) {
            // Headers and footers are short; a long line repeated at a page edge is the book's own text.
            val edges = (lines.take(2) + lines.takeLast(2)).filter { it.length <= 60 }.map(::key).filter { it.length >= 3 }.toSet()
            edges.forEach { counts[it] = (counts[it] ?: 0) + 1 }
        }
        return counts.filterValues { it >= pages.size * 3 / 10 && it >= 3 }.keys
    }

    /** A line without its digits (page numbers inside running headers differ). */
    private fun key(line: String) = line.replace(Regex("\\d+"), "#").lowercase()
}
