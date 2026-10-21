package pl.caraudio.lektor

/**
 * Instant, local filters for Moja lista ("filtruj kryminały", "tylko Fraś", "dłuższe niż 5 godzin",
 * "niedokończone"), matched against the AI tags, titles and durations. Anything it does not
 * understand goes to the AI.
 */
object ListFilters {
    private val TRIGGERS = listOf("filtr", "pokaż", "pokaz", "tylko", "same", "wyświetl", "zostaw", "wybierz")

    /** Words that carry no filter meaning in these phrases. */
    private val STOP_WORDS = setOf(
        "filtruj", "filtr", "pokaż", "pokaz", "tylko", "same", "sam", "wyświetl", "zostaw", "wybierz", "mi", "mnie",
        "z", "ze", "na", "w", "o", "i", "te", "ten", "ta", "to", "które", "który", "która", "jest", "są", "moje",
        "mojej", "moja", "lista", "liście", "listy", "książki", "książka", "książek", "audiobooki", "audiobook",
        "pozycje", "rzeczy", "coś", "wszystkie", "czyta", "czytane", "czytany", "przez", "lektor", "lektora",
    )

    /** Returns a filter, or null when the phrase is not a filter or nothing local matches (then: AI). */
    fun parse(utterance: String, list: List<Entry>, tags: Map<String, ItemTags>): Library.Filter? {
        val text = utterance.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim()
        val words = text.split(" ")
        if (words.none { w -> TRIGGERS.any { w.startsWith(it) } }) return null

        // Length: "dłuższe niż 5 godzin", "powyżej 3 godzin", "krótsze niż 2 godziny", "poniżej 90 minut".
        Regex("(dłuższ|powyżej|ponad|więcej niż|krótsz|poniżej|mniej niż)\\D*(\\d+)\\s*(godz|h|min)").find(text)?.let { m ->
            val amount = m.groupValues[2].toInt()
            val minutes = if (m.groupValues[3].startsWith("min")) amount else amount * 60
            val longer = m.groupValues[1].let { it.startsWith("dłuż") || it == "powyżej" || it == "ponad" || it.startsWith("więcej") }
            val ids = list.filter { e ->
                val d = e.durationMinutes() ?: return@filter false
                if (longer) d >= minutes else d <= minutes
            }.map { it.id }.toSet()
            return Library.Filter(if (longer) "dłuższe niż ${label(minutes)}" else "krótsze niż ${label(minutes)}", ids)
        }

        // Progress: "niedokończone", "zaczęte".
        if (text.contains("niedokończ") || text.contains("zaczęt") || text.contains("rozpoczęt")) {
            val ids = list.filter { Positions.get(it.id) > 0 }.map { it.id }.toSet()
            return Library.Filter("zaczęte", ids)
        }

        // Genre / author / reader / title words, matched by stem ("kryminały" ~ "kryminał").
        val stems = words.filter { it.length >= 3 && it !in STOP_WORDS }.map { stem(it) }
        if (stems.isEmpty()) return null
        val ids = list.filter { e ->
            val haystack = plain(tags[e.id]?.searchText().orEmpty() + " " + e.title + " " + e.subtitle)
            stems.all { haystack.contains(plain(it)) }
        }.map { it.id }.toSet()
        if (ids.isEmpty()) return null
        return Library.Filter(words.filter { it.length >= 3 && it !in STOP_WORDS }.joinToString(" "), ids)
    }

    /** Crude Polish stem: enough letters to survive endings ("kryminały" -> "krymina"). */
    private fun stem(word: String): String = if (word.length <= 5) word.dropLast(1).ifEmpty { word } else word.take(word.length - 2)

    /** Lowercase without Polish diacritics, so "Frasia" finds "Fraś". */
    private fun plain(s: String): String = s.lowercase()
        .replace('ą', 'a').replace('ć', 'c').replace('ę', 'e').replace('ł', 'l').replace('ń', 'n')
        .replace('ó', 'o').replace('ś', 's').replace('ź', 'z').replace('ż', 'z')

    private fun label(minutes: Int) = if (minutes % 60 == 0) "${minutes / 60} h" else "$minutes min"
}
