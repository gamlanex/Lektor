package pl.caraudio.lektor.books

/**
 * Text pages of a PDF -> plain text for [BookParser.parseTxt]. Pure Kotlin (unit tested).
 * PDF text comes in printed lines: page numbers and running headers are dropped, words split by a
 * hyphen at the line end are joined, lines are joined into paragraphs, chapter headings stay alone.
 */
object PdfText {

    /** Below this many letters per page on average the PDF is taken for a scan (images only). */
    const val MIN_CHARS_PER_PAGE = 80

    private val PAGE_NUMBER = Regex("^(-\\s*)?(\\d{1,4}|[ivxlc]{1,6})(\\s*-)?$|^(strona|str\\.|page)\\s*\\d{1,4}(\\s*(z|/|of)\\s*\\d{1,4})?$", RegexOption.IGNORE_CASE)
    private val HEADING = Regex(
        "^(rozdział|rozdzial|część|czesc|księga|ksiega|chapter|prolog|epilog)\\b.{0,60}$",
        RegexOption.IGNORE_CASE,
    )
    private val SENTENCE_END = Regex("[.!?…:;\"”»)]$")

    /** Letters (no spaces) in all pages: tells text PDFs from scans. */
    fun letterCount(pages: List<String>): Int = pages.sumOf { p -> p.count { it.isLetter() } }

    fun isScan(pages: List<String>): Boolean =
        pages.isEmpty() || letterCount(pages) / pages.size < MIN_CHARS_PER_PAGE

    fun toPlainText(pages: List<String>): String {
        val pageLines = pages.map { page -> page.lines().map { it.replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() } }
        val running = runningHeaders(pageLines)
        val lines = pageLines.flatMap { lines ->
            lines.filterNot { PAGE_NUMBER.matches(it) || key(it) in running }
        }
        if (lines.isEmpty()) return ""
        val typical = lines.map { it.length }.sorted().let { it[it.size * 3 / 4] }

        val out = StringBuilder()
        var previous: String? = null
        for (line in lines) {
            val prev = previous
            when {
                HEADING.matches(line) && line.length <= 70 -> {
                    out.append("\n\n").append(line).append("\n\n")
                    previous = null
                    continue
                }
                prev == null -> Unit
                prev.endsWith("-") && prev.length > 1 && prev[prev.length - 2].isLetter() && line.first().isLowerCase() -> {
                    // "przy-" + "kład" -> "przykład"
                    out.setLength(out.length - 1)
                    out.append(line)
                    previous = line
                    continue
                }
                SENTENCE_END.containsMatchIn(prev) && prev.length < typical * 0.8 -> out.append("\n\n")
                else -> out.append(' ')
            }
            out.append(line)
            previous = line
        }
        return out.toString().replace(Regex("\n{3,}"), "\n\n").trim()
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
