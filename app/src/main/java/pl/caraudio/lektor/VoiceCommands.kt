package pl.caraudio.lektor

/**
 * Short spoken commands handled locally, instantly and without the AI:
 * "stop", "wznów", "graj dwójkę", "zapisz trójkę", "do przodu", "szybciej"...
 */
object VoiceCommands {
    sealed interface Command
    data object Pause : Command
    data object Resume : Command
    data object Forward : Command
    data object Back : Command
    /** "przewiń 5 minut", "cofnij kwadrans": jump by [deltaMs] (negative = back). */
    data class Skip(val deltaMs: Long) : Command
    data object Faster : Command
    data object Slower : Command
    data class Play(val number: Int, val fromMyList: Boolean) : Command
    data class Save(val number: Int) : Command
    data class Remove(val number: Int) : Command

    /** "zakładka", "zaznacz to miejsce": bookmark the place being listened to. */
    data object BookmarkAdd : Command

    /** "wróć do zakładki": jump to the bookmark made last in this book. */
    data object BookmarkGo : Command

    /** "usuń zakładkę" (the last one made) / "usuń wszystkie zakładki" (of this book, asks first). */
    data class BookmarkRemove(val all: Boolean) : Command

    /** "pokaż wszystko", "wyczyść filtr": drop the Moja lista filter. */
    data object ShowAll : Command

    /** "przypomnij", "co było" (question == null) or "kim jest Morstan?" about the current book. */
    data class Recap(val question: String?) : Command

    /** "głos kobiecy", "lektor męski", "głos systemowy", "zmień głos" (kind == null: the next one). */
    data class BookVoice(val kind: VoiceKind?) : Command

    enum class VoiceKind { FEMALE, MALE, SYSTEM, GOOGLE }

    private val FEMALE_WORDS = listOf("kobiec", "damsk", "kobiet", "gosi", "żeńsk", "lektork")
    private val MALE_WORDS = listOf("męsk", "mężczyzn", "bass", "basow", "facet")
    private val CHANGE_WORDS = listOf("zmień", "zmien", "przełącz", "inn", "drug", "następn", "kolejn", "nowy")
    private val SYSTEM_WORDS = listOf("systemow", "android", "zapasow", "telefon")
    private val GOOGLE_WORDS = listOf("googl", "gugl", "chmur", "internet", "sieci")

    private val RECAP_PHRASES = listOf("przypomnij", "co było", "co się działo", "o czym była", "o czym jest", "streść", "streszcz")
    private val QUESTION_STARTS = listOf("kim jest", "kim był", "kim była", "kto to", "kto jest", "gdzie oni", "gdzie jest", "dlaczego")

    private val PAUSE = setOf(
        "stop", "stój", "pauza", "zatrzymaj", "wstrzymaj", "przerwij", "cisza", "zastopuj", "wycisz", "pauzuj",
    )
    private val RESUME = listOf("wznów", "kontynuuj", "graj dalej", "odtwarzaj dalej", "dalej graj", "puść dalej")
    private val PLAY_VERBS = listOf("graj", "zagraj", "puść", "włącz", "odtwórz", "odpal", "odpalaj", "uruchom")
    private val SAVE_VERBS = listOf("zapisz", "dodaj", "zachowaj")
    private val REMOVE_VERBS = listOf("usuń", "skasuj", "wyrzuć", "wywal")
    private val POSITION_WORDS = listOf("pozycj", "numer", "nr")

    /** Word stems of Polish numbers 1..10 (cardinal, "dwójka"-style and ordinal forms). */
    private val NUMBER_STEMS = listOf(
        10 to listOf("dziesięć", "dziesiątk", "dziesiąt"),
        9 to listOf("dziewięć", "dziewiątk", "dziewiąt"),
        8 to listOf("osiem", "ósemk", "ósm"),
        7 to listOf("siedem", "siódemk", "siódm"),
        6 to listOf("sześć", "szóstk", "szóst"),
        5 to listOf("pięć", "piątk", "piąt"),
        4 to listOf("cztery", "czwórk", "czwart"),
        3 to listOf("trzy", "trójk", "trzec"),
        2 to listOf("dwa", "dwie", "dwójk", "drug"),
        1 to listOf("jeden", "jedna", "jedynk", "pierwsz"),
    )

    fun parse(utterance: String): Command? {
        val text = utterance.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim()
        val words = text.split(" ").filter { it.isNotEmpty() }
        if (words.isEmpty()) return null

        // About the book being listened to; questions can be a bit longer than commands.
        if (words.size <= 8 && QUESTION_STARTS.any { text.startsWith(it) }) return Recap(utterance.trim())
        if (words.size <= 6 && RECAP_PHRASES.any { text.contains(it) }) return Recap(null)

        if (words.size > 6) return null

        // A number counts only in short phrases or right after "pozycja/numer",
        // so "zagraj drugą część Lalki" still goes to the AI.
        val number = number(words)
        val numberAllowed = words.size <= 3 ||
            words.any { w -> POSITION_WORDS.any { w.startsWith(it) } } ||
            text.contains("z listy") || text.contains("mojej listy")

        val back = text.contains("cofnij") || text.contains("do tyłu") || text.contains("wstecz")
        val forward = text.contains("do przodu") || text.contains("przewiń") || text.contains("naprzód")
        skipMinutes(text, words)?.let { minutes ->
            if (back || forward) return Skip((if (back) -1 else 1) * minutes * 60_000L)
        }

        // Reading voice of own books: needs "głos"/"lektor" so "kobieca intuicja" still goes to the AI.
        if (words.any { it.startsWith("głos") || it.startsWith("lektor") }) {
            val female = words.any { w -> FEMALE_WORDS.any { w.startsWith(it) } }
            val male = words.any { w -> MALE_WORDS.any { w.startsWith(it) } }
            val system = words.any { w -> SYSTEM_WORDS.any { w.startsWith(it) } }
            val google = words.any { w -> GOOGLE_WORDS.any { w.startsWith(it) } }
            when {
                google -> return BookVoice(VoiceKind.GOOGLE)
                system -> return BookVoice(VoiceKind.SYSTEM)
                female && !male -> return BookVoice(VoiceKind.FEMALE)
                male && !female -> return BookVoice(VoiceKind.MALE)
                // "zmień głos", "drugi głos", "przełącz na inny głos", "tak, zmień lektora".
                words.size <= 5 && words.any { w -> CHANGE_WORDS.any { w.startsWith(it) } } -> return BookVoice(null)
            }
        }

        // Before the rest: "usuń wszystkie zakładki" must not become "pokaż wszystko".
        if (text.contains("zakład") || (text.startsWith("zaznacz") && words.size <= 4)) {
            return when {
                words.any { w -> REMOVE_VERBS.any { w.startsWith(it) } } ->
                    BookmarkRemove(all = text.contains("wszystk"))
                text.contains("do zakład") || text.contains("od zakład") || text.contains("ostatni") -> BookmarkGo
                else -> BookmarkAdd
            }
        }

        return when {
            words.size <= 4 && (text.contains("wszystk") || text.contains("filtr")) &&
                (text.contains("pokaż") || text.contains("wyczyść") || text.contains("usuń") || text.contains("bez") ||
                    text.contains("wyłącz") || text == "wszystko" || text == "wszystkie") -> ShowAll
            words.size <= 4 && words.any { it in PAUSE } -> Pause
            number != null && numberAllowed && words.any { w -> REMOVE_VERBS.any { w.startsWith(it) } } -> Remove(number)
            RESUME.any { text.contains(it) } || text == "graj" || text == "play" -> Resume
            number != null && numberAllowed && words.any { w -> SAVE_VERBS.any { w.startsWith(it) } } -> Save(number)
            number != null && numberAllowed && words.any { w -> PLAY_VERBS.any { w.startsWith(it) } } ->
                Play(number, fromMyList = text.contains("moj") || text.contains("stał"))
            words.size <= 4 && (text.contains("do przodu") || text.contains("przewiń")) -> Forward
            words.size <= 4 && (text.contains("cofnij") || text.contains("do tyłu")) -> Back
            words.size <= 3 && text.contains("szybciej") -> Faster
            words.size <= 3 && text.contains("wolniej") -> Slower
            else -> null
        }
    }

    /** Minutes in "5 minut", "piętnaście minut", "kwadrans", "pół godziny", "minutę"; null without them. */
    private fun skipMinutes(text: String, words: List<String>): Int? {
        if (text.contains("kwadrans")) return 15
        if (text.contains("pół godziny")) return 30
        if (!text.contains("minut")) return null
        words.firstNotNullOfOrNull { it.toIntOrNull() }?.let { return it.takeIf { n -> n in 1..180 } }
        val tens = listOf(
            "trzydzieści" to 30, "dwadzieścia" to 20, "piętnaście" to 15, "dziesięć" to 10,
            "pięć" to 5, "trzy" to 3, "dwie" to 2, "dwa" to 2,
        )
        tens.firstOrNull { (word, _) -> words.any { it == word } }?.let { return it.second }
        return if (text.contains("minutę") || text.contains("minuta")) 1 else null
    }

    private fun number(words: List<String>): Int? {
        words.firstNotNullOfOrNull { it.toIntOrNull() }?.let { return it.takeIf { n -> n in 1..99 } }
        for ((value, stems) in NUMBER_STEMS) {
            if (words.any { w -> stems.any { w.startsWith(it) } }) return value
        }
        return null
    }
}
