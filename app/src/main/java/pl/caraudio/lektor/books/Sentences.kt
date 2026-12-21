package pl.caraudio.lektor.books

/**
 * One piece read out by Piper in one call; [paragraphEnd] gets a longer pause after it.
 * [breakBefore]: a scene break ("* * *") stands before it in the book - shown by the reader, not read out.
 */
data class Sentence(
    val text: String,
    val paragraphEnd: Boolean,
    val breakBefore: Boolean = false,
    val heading: Boolean = false, // a heading inside a chapter ("Pierwszy dzień szkoły"): shown as one
    val chapterEnd: Boolean = false, // the last one before the next chapter (set when the book is loaded, not stored)
) {
    /** Silence after it: a long one before a new chapter and after a heading, so they stand apart when heard. */
    fun pauseMs(): Int = when {
        chapterEnd -> SpeechStream.CHAPTER_PAUSE_MS
        heading -> SpeechStream.HEADING_PAUSE_MS
        paragraphEnd -> SpeechStream.PARAGRAPH_PAUSE_MS
        else -> SpeechStream.SENTENCE_PAUSE_MS
    }

    /** Flag digit in sentences.txt: bit 1 paragraph end, bit 2 scene break before, bit 4 heading ("0|"/"1|" stay as before). */
    fun flag(): Char = '0' + ((if (paragraphEnd) 1 else 0) or (if (breakBefore) 2 else 0) or (if (heading) 4 else 0))

    companion object {
        fun fromLine(line: String): Sentence {
            val bits = (line[0] - '0').coerceIn(0, 7)
            return Sentence(line.substring(2), paragraphEnd = bits and 1 != 0, breakBefore = bits and 2 != 0, heading = bits and 4 != 0)
        }
    }
}

/**
 * Splits chapter text into pieces for the voice: whole sentences, long ones cut at commas/spaces
 * (Piper slows down and drifts on very long input), very short ones joined with the next.
 */
object Sentences {

    const val MAX_CHARS = 350

    /** A scene break line as the importers write it (PDF: a centred line with no letters). */
    const val SCENE_BREAK = "* * *"

    /** Starts a paragraph that is a heading in the book (written by [BookParser.htmlToText] for <h1>..<h6>). */
    const val HEADING = '\u0001'
    // After a sentence end or at a line start: "* ", "* * * ", "*** " before a capital.
    private val INLINE_BREAK = Regex(
        "(?:(?<=[.!?…\"”»])\\s+|^[ \\t]*)(?:[*⁂#][ \\t]*){1,3}\\s+(?=[\\p{Lu}„\"«–—-])",
        RegexOption.MULTILINE,
    )
    private const val JOIN_BELOW = 60

    // End of sentence (optionally a closing quote/bracket), whitespace, then something that starts one.
    private val BOUNDARY = Regex("(?<=[.!?…][\"”»’)]?)\\s+(?=[\\p{Lu}\\d\"„«(–—-])")

    fun split(text: String): List<Sentence> {
        val out = mutableListOf<Sentence>()
        // "...wydarzy. * Najważniejszy..." - a break the text extraction ran into the paragraph.
        val paragraphs = text.replace(INLINE_BREAK, "\n$SCENE_BREAK\n")
            .split(Regex("\\n+")).map { it.trim() }.filter { it.isNotEmpty() }
        var pendingBreak = false
        for (raw in paragraphs) {
            val heading = raw.startsWith(HEADING)
            val paragraph = raw.replace(HEADING.toString(), "").trim()
            if (paragraph.isEmpty()) continue
            if (heading && paragraph.any { it.isLetterOrDigit() }) {
                // One piece, never joined with the text after it.
                val pieces = if (paragraph.length > MAX_CHARS) cut(paragraph) else listOf(paragraph)
                pieces.forEachIndexed { i, s ->
                    out += Sentence(s, paragraphEnd = i == pieces.lastIndex, breakBefore = i == 0 && pendingBreak, heading = true)
                }
                pendingBreak = false
                continue
            }
            // A paragraph without letters ("*", "* * *", "***", "#", "~") is a scene break: marks the next sentence.
            if (paragraph == SCENE_BREAK || !paragraph.any { it.isLetterOrDigit() }) {
                pendingBreak = out.isNotEmpty()
                continue
            }
            val pieces = mutableListOf<String>()
            for (sentence in paragraph.split(BOUNDARY)) {
                val s = sentence.trim()
                if (s.isEmpty() || !s.any { it.isLetterOrDigit() }) {
                    if (s.isNotEmpty() && pieces.isNotEmpty()) pieces[pieces.lastIndex] = pieces.last() + " " + s
                    continue
                }
                pieces += if (s.length > MAX_CHARS) cut(s) else listOf(s)
            }
            val joined = join(pieces)
            joined.forEachIndexed { i, s -> out += Sentence(s, paragraphEnd = i == joined.lastIndex, breakBefore = i == 0 && pendingBreak) }
            if (joined.isNotEmpty()) pendingBreak = false
        }
        return out
    }

    /** Short pieces ("Tak.", "– No to czeka.") are joined with the next one, up to a sane length. */
    private fun join(pieces: List<String>): List<String> {
        val out = mutableListOf<String>()
        for (p in pieces) {
            val last = out.lastOrNull()
            if (last != null && last.length < JOIN_BELOW && last.length + 1 + p.length <= MAX_CHARS) {
                out[out.lastIndex] = "$last $p"
            } else {
                out += p
            }
        }
        return out
    }

    /** A sentence over [MAX_CHARS]: cut after commas/semicolons, then at spaces. */
    private fun cut(sentence: String): List<String> {
        val out = mutableListOf<String>()
        val current = StringBuilder()
        for (clause in sentence.split(Regex("(?<=[,;:])\\s+"))) {
            if (current.isNotEmpty() && current.length + 1 + clause.length > MAX_CHARS) {
                out += current.toString()
                current.clear()
            }
            if (clause.length > MAX_CHARS) {
                for (word in clause.split(' ')) {
                    if (current.isNotEmpty() && current.length + 1 + word.length > MAX_CHARS) {
                        out += current.toString()
                        current.clear()
                    }
                    if (current.isNotEmpty()) current.append(' ')
                    current.append(word)
                }
            } else {
                if (current.isNotEmpty()) current.append(' ')
                current.append(clause)
            }
        }
        if (current.isNotEmpty()) out += current.toString()
        return out
    }
}
