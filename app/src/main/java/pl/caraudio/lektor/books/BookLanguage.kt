package pl.caraudio.lektor.books

import java.util.concurrent.ConcurrentHashMap

/**
 * Language of a book, so it is read by a voice that speaks it: a Polish voice reading English
 * sounds like nonsense. Only Polish and English are told apart (everything else reads as Polish).
 */
object BookLanguage {
    const val POLISH = "pl"
    const val ENGLISH = "en"

    private val known = ConcurrentHashMap<String, String>()

    /** Language of own book [bookId], worked out once from its first sentences. */
    fun of(bookId: String): String = known.getOrPut(bookId) {
        runCatching { detect(OwnBooks.load(bookId).sentences.take(400).joinToString(" ") { it.text }) }.getOrDefault(POLISH)
    }

    fun forget(bookId: String) {
        known.remove(bookId)
    }

    private val POLISH_LETTERS = Regex("[ąćęłńóśźżĄĆĘŁŃÓŚŹŻ]")
    private val ENGLISH_WORDS = setOf("the", "and", "of", "to", "was", "he", "she", "that", "it", "his", "her", "with", "you", "had", "is")
    private val POLISH_WORDS = setOf("i", "w", "nie", "się", "na", "że", "to", "z", "jak", "ale", "do", "jest", "co", "tak", "po")

    /** "pl" or "en" for a piece of text. */
    fun detect(text: String): String {
        val words = text.lowercase().split(Regex("[^\\p{L}']+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return POLISH
        val letters = text.count { it.isLetter() }.coerceAtLeast(1)
        val polishLetters = POLISH_LETTERS.findAll(text).count()
        val english = words.count { it in ENGLISH_WORDS }
        val polish = words.count { it in POLISH_WORDS }
        // Polish text has a diacritic every ~15 letters; English almost none.
        if (polishLetters * 100 > letters) return POLISH
        return if (english > polish * 2 && english * 20 > words.size) ENGLISH else POLISH
    }
}
