package pl.caraudio.lektor

/**
 * Multi-part books on YouTube ("Lalka cz. 3", "Potop – część 2/8", "Tom 1", "part 4"):
 * detects the part number and finds the next part on the same channel.
 */
object Parts {
    data class Part(val number: Int, val total: Int?, val base: String)

    private val PATTERN = Regex(
        "(?i)\\b(cz\\.?|część|czesc|częsć|part|tom|odcinek|odc\\.?|rozdział|rozdzial)\\s*(\\d{1,3})(?:\\s*(?:/|z|of)\\s*(\\d{1,3}))?"
    )

    fun detect(title: String): Part? {
        val m = PATTERN.find(title) ?: return null
        val base = (title.substring(0, m.range.first) + " " + title.substring(m.range.last + 1))
            .replace(Regex("[|\\-–—:()\\[\\]]"), " ").replace(Regex("\\s+"), " ").trim()
        return Part(m.groupValues[2].toInt(), m.groupValues[3].toIntOrNull(), base)
    }

    /** Blocking. The next part on the same channel, or null (last part / not found). */
    fun findNext(current: Entry): Entry? {
        val part = detect(current.title) ?: return null
        val next = part.number + 1
        if (part.total != null && next > part.total) return null
        val channel = channelOf(current)
        val baseWords = significantWords(part.base)
        val queries = listOf("${part.base} część $next", "${part.base} cz. $next", "${part.base} $next")
        for (query in queries) {
            val found = YouTube.search(query).firstOrNull { candidate ->
                val p = detect(candidate.title) ?: return@firstOrNull false
                p.number == next &&
                    candidate.id != current.id &&
                    (channel.isEmpty() || channelOf(candidate).equals(channel, ignoreCase = true)) &&
                    baseWords.count { it in significantWords(p.base) } >= minOf(2, baseWords.size)
            }
            if (found != null) return found
        }
        return null
    }

    /** Subtitles look like "Channel · 5:13:21 · 2024". */
    private fun channelOf(e: Entry) = e.subtitle.substringBefore(" · ").trim()

    private fun significantWords(s: String): Set<String> =
        s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 4 && it != "audiobook" }.toSet()
}
