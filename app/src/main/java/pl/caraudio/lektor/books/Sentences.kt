package pl.caraudio.lektor.books

/** One piece read out by Piper in one call; [paragraphEnd] gets a longer pause after it. */
data class Sentence(val text: String, val paragraphEnd: Boolean)

/**
 * Splits chapter text into pieces for the voice: whole sentences, long ones cut at commas/spaces
 * (Piper slows down and drifts on very long input), very short ones joined with the next.
 */
object Sentences {

    const val MAX_CHARS = 350
    private const val JOIN_BELOW = 60

    // End of sentence (optionally a closing quote/bracket), whitespace, then something that starts one.
    private val BOUNDARY = Regex("(?<=[.!?…][\"”»’)]?)\\s+(?=[\\p{Lu}\\d\"„«(–—-])")

    fun split(text: String): List<Sentence> {
        val out = mutableListOf<Sentence>()
        val paragraphs = text.split(Regex("\\n+")).map { it.trim() }.filter { it.isNotEmpty() }
        for (paragraph in paragraphs) {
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
            joined.forEachIndexed { i, s -> out += Sentence(s, paragraphEnd = i == joined.lastIndex) }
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
