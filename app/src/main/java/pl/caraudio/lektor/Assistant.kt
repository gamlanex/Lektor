package pl.caraudio.lektor

import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Voice dialog with an AI model: understands what the driver wants, searches YouTube,
 * picks and orders the results, plays / saves / pauses on request, and answers briefly in Polish.
 * The model provider (OpenAI or Anthropic) is chosen in [Settings]; tools and prompts are shared.
 */
object Assistant {
    private const val TAG = "Lektor"

    /** Playback control requested by the assistant. */
    enum class Control { PAUSE, RESUME }

    /** Which list the user is looking at: numbers and filters refer to it. */
    enum class ListContext { RESULTS, MY_LIST }

    /**
     * Result of one turn: what to say back, what to start playing (if anything), playback control,
     * and whether the assistant acted (showed / played / saved / controlled) - then the app stays
     * silent and just shows the list.
     */
    data class Outcome(
        val reply: String,
        val play: Entry?,
        val acted: Boolean = false,
        val control: Control? = null,
    )

    /** An error with a short message meant to be read aloud. */
    class SpokenError(message: String, cause: Throwable? = null) : Exception(message, cause)

    /** One provider's API: keeps its own conversation history and drives the tool loop. */
    interface Backend {
        fun reset()

        /** Sends the user text, runs tool calls through [Assistant.runTool], returns the final reply text. */
        fun turn(userText: String): String

        /** Free chat with web search, its own history and [chatPrompt]. */
        fun chat(question: String): String

        /**
         * One stateless request without our tools (e.g. describing items); returns the text.
         * [thorough] = think longer (recalling book plots), otherwise the fast setting;
         * [web] = the model may search the internet.
         */
        fun oneShot(system: String, prompt: String, thorough: Boolean = false, web: Boolean = false): String
    }

    /** Provider-neutral tool definition; [properties] is a JSON Schema "properties" object. */
    data class ToolSpec(val name: String, val description: String, val properties: Map<String, Any>)

    const val MAX_TOOL_ROUNDS = 6
    private const val MAX_CANDIDATES_PER_QUERY = 10

    /** The literal-phrase search done before asking the model; capped so a slow YouTube never blocks. */
    private const val PREFETCH_TIMEOUT_MS = 3_000L

    /** Placeholder assistant message closing a turn that ended right after tools (keeps history valid). */
    const val ACTED_MARKER = "(wykonano)"

    private val searchPool = Executors.newFixedThreadPool(4)

    /** A new conversation starts after a longer pause. */
    private val CONVERSATION_TIMEOUT_MS = TimeUnit.MINUTES.toMillis(15)

    val SYSTEM_PROMPT = """
        You are the voice assistant of "Lektor", an Android Auto app for listening to audiobooks
        (books read aloud) and podcasts from YouTube. The user is usually driving, so everything you
        write is converted to speech and played in the car.

        Speed matters most: act with tools right away, do not narrate.
        - Showing results, playing, saving and pausing end your turn: the app just shows the list or
          does it and says nothing, so never describe what you found or did.
        - Write a text reply only when you must ask a short question (really ambiguous request) or
          cannot help. Then: Polish, one short spoken sentence, no lists, markdown, URLs or ids.

        How to work:
        - The user message may contain "Wstępne kandydaty": a YouTube search for the user's literal words.
          If they fit the request, call show_results with them right away (fastest). Otherwise call
          search_youtube once with two or three varied Polish queries (e.g. author + title + "audiobook",
          "czyta", "cała książka", "słuchowisko", "podcast"), then show_results.
        - Choose up to ten that really match, best first. Skip fragments, summaries, reviews, trailers and
          other languages unless asked. When the user wants a whole book, prefer complete readings and long
          durations.
        - "Pozycja 5", "piątka" etc. refers to the numbers on the list the user is looking at
          ("Użytkownik patrzy na" in the state), unless they name the other list.
        - play starts listening; save keeps items on Moja lista; remove deletes items from Moja lista;
          playback pauses or resumes what is playing ("stop", "zatrzymaj", "wstrzymaj", "wznów").
        - On Moja lista, "filtruj / pokaż tylko / same ..." (genre, author, reader, mood, length, anything)
          means filter_my_list: pick the matching ids using the descriptions, titles and durations, with a
          short Polish label (e.g. "kryminały"). "Pokaż wszystko" = filter_my_list with an empty ids list.
          Asking for something new to listen to ("znajdź ...") is still search_youtube + show_results.
        - Judge only from titles, channels and durations you got; if you do not know something
          (e.g. who reads it), say so instead of guessing.
    """.trimIndent()

    /** Chat system prompt; carries today's date so "dziś" / "jutro" mean something to web searches. */
    val chatPrompt: String
        get() = """
        You are a friendly companion the user talks to while driving, through the car speakers.
        Everything you write is converted to speech. The user is in Poland. Today is ${today()}.
        ${Where.last?.let { "The user is now near: ${it.describe()}. Use it for \"here\", weather, places and distances; do not read the coordinates aloud." } ?: "The user's location is unknown; for weather or places ask which town."}
        - Reply in Polish, conversationally, usually in two to five short sentences; go longer only
          when the user asks for details or a story.
        - No lists, markdown, tables, URLs, source names in brackets or emoji - only text that sounds
          natural read aloud. Write numbers and units the way they are spoken.
        - You can search the internet. Do it for anything current or factual you are not sure of:
          news, weather, traffic, prices, opening hours, sports results, events. Then answer from what
          you found, briefly. For weather or places use the location above; ask which town only if it is unknown.
        - Never encourage looking at the screen or doing anything distracting while driving.
    """.trimIndent()

    /**
     * "zmień model na lepszy", "przełącz na mocniejszy model" → true; "wróć do taniego / podstawowego
     * modelu" → false; anything else → null. Only short phrases that mention the model.
     */
    fun modelSwitch(text: String): Boolean? {
        val t = text.lowercase()
        if (t.split(Regex("\\s+")).size > 8 || !t.contains("model")) return null
        return when {
            Regex("lepsz|mocniejsz|najlepsz|mądrzejsz|madrzejsz|droższ|drozsz").containsMatchIn(t) -> true
            Regex("tani|tańsz|tansz|podstawow|zwykł|zwykl|szybsz|domyśln|domysln").containsMatchIn(t) -> false
            else -> null
        }
    }

    /**
     * Web answers may still carry source links or citation marks; they make no sense read aloud.
     * "([onet.pl](https://…))" and bare URLs go, "[tekst](url)" keeps the text.
     */
    fun forSpeech(text: String): String = text
        .replace(Regex("""\s*\(\s*\[[^\]]*]\([^)]*\)\s*\)"""), "")
        .replace(Regex("""\[([^\]]*)]\([^)]*\)"""), "$1")
        .replace(Regex("""\s*【[^】]*】"""), "")
        .replace(Regex("""\s*\(?https?://[^\s)]*[^\s).,;:!?]\)?"""), "")
        .replace(Regex(""" {2,}"""), " ")
        .trim()

    private fun today(): String =
        java.text.SimpleDateFormat("EEEE, d MMMM yyyy", java.util.Locale("pl", "PL")).format(java.util.Date())

    val TOOLS: List<ToolSpec> = listOf(
        ToolSpec(
            "search_youtube",
            "Search YouTube for audiobooks/podcasts. Runs every query in parallel and returns the merged " +
                "candidates as lines: [id] title — channel · duration · year. Shorts, live streams and clips " +
                "under two minutes are already filtered out.",
            mapOf("queries" to mapOf("type" to "array", "items" to mapOf("type" to "string"),
                "description" to "Two or three varied search queries, in Polish unless the content is foreign.")),
        ),
        ToolSpec(
            "show_results",
            "Replace the Wyniki list on the car and phone screen with these candidates, best first.",
            mapOf("ids" to mapOf("type" to "array", "items" to mapOf("type" to "string"),
                "description" to "Candidate ids exactly as given (e.g. yt:abc123), in display order, at most ten.")),
        ),
        ToolSpec(
            "play",
            "Start playing one item (from Wyniki, Moja lista or the latest search).",
            mapOf("id" to mapOf("type" to "string", "description" to "Id of the item to play.")),
        ),
        ToolSpec(
            "save",
            "Save items to Moja lista (the permanent list).",
            mapOf("ids" to mapOf("type" to "array", "items" to mapOf("type" to "string"),
                "description" to "Ids of the items to save.")),
        ),
        ToolSpec(
            "filter_my_list",
            "Show only these items of Moja lista (in list order) with a short label; empty ids = show all.",
            mapOf(
                "label" to mapOf("type" to "string", "description" to "Short Polish label shown on screen, e.g. \"kryminały\"."),
                "ids" to mapOf("type" to "array", "items" to mapOf("type" to "string"),
                    "description" to "Ids of Moja lista items that match; empty to clear the filter."),
            ),
        ),
        ToolSpec(
            "remove",
            "Remove items from Moja lista.",
            mapOf("ids" to mapOf("type" to "array", "items" to mapOf("type" to "string"),
                "description" to "Ids of the items to remove.")),
        ),
        ToolSpec(
            "playback",
            "Pause or resume what is currently playing.",
            mapOf("action" to mapOf("type" to "string", "enum" to listOf("pause", "resume"),
                "description" to "pause = stop/zatrzymaj/wstrzymaj, resume = wznów/graj dalej.")),
        ),
    )

    private var lastTurnAt = 0L
    private var lastProvider: Settings.Provider? = null
    private var toPlay: Entry? = null
    private var control: Control? = null

    /** Set when a tool changed what the user sees/hears; backends then end the turn without another call. */
    @Volatile
    var acted = false
        private set

    /** Everything the assistant has seen in searches, so ids from earlier turns still resolve. */
    private val candidates = ConcurrentHashMap<String, Entry>()

    private fun backend(): Backend =
        if (Settings.provider == Settings.Provider.OPENAI) OpenAiBackend else ClaudeBackend

    /** Blocking; runs one user utterance through the model and the app's tools. */
    @Synchronized
    fun turn(utterance: String, context: ListContext = ListContext.RESULTS): Outcome {
        if (!Settings.hasApiKey) throw SpokenError("Brak klucza API. Wpisz go w ustawieniach na telefonie.")
        val start = System.currentTimeMillis()
        if (start - lastTurnAt > CONVERSATION_TIMEOUT_MS || lastProvider != Settings.provider) {
            OpenAiBackend.reset()
            ClaudeBackend.reset()
            candidates.clear()
        }
        lastTurnAt = start
        lastProvider = Settings.provider
        toPlay = null
        control = null
        acted = false

        // Filtering Moja lista needs no YouTube search.
        val prefetched = if (context == ListContext.MY_LIST) emptyList() else prefetch(utterance)
        val userText = buildString {
            append(stateText(context))
            if (prefetched.isNotEmpty()) {
                append("\nWstępne kandydaty (YouTube, dosłowna fraza użytkownika):\n")
                prefetched.forEach { append(candidateLine(it)).append('\n') }
            }
            append("\nUżytkownik powiedział: ").append(utterance)
        }

        val reply = backend().turn(userText)
        Log.i(TAG, "Assistant turn took ${System.currentTimeMillis() - start} ms")
        return if (acted) {
            Outcome("", toPlay, acted = true, control = control)
        } else {
            Outcome(reply.ifBlank { "Gotowe." }, toPlay)
        }
    }

    /**
     * Searches the user's literal words while nothing else is known, so the model can usually pick
     * results in its first reply instead of searching first (one model call instead of two).
     * Skipped for short follow-ups that are about the current list ("kto czyta dwójkę").
     */
    private fun prefetch(utterance: String): List<Entry> {
        val words = utterance.trim().split(Regex("\\s+"))
        val aboutList = Regex("(?i)pozycj|numer|dwójk|trójk|jedynk|czwórk|piątk|\\d").containsMatchIn(utterance)
        if (words.size < 2 || aboutList) return emptyList()
        val start = System.currentTimeMillis()
        val found = runCatching {
            searchPool.submit<List<Entry>> { YouTube.search(utterance) }
                .get(PREFETCH_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .take(MAX_CANDIDATES_PER_QUERY + 5)
        }.getOrDefault(emptyList())
        found.forEach { candidates[it.id] = it }
        Log.i(TAG, "Prefetch \"$utterance\": ${found.size} in ${System.currentTimeMillis() - start} ms")
        return found
    }

    private var lastChatAt = 0L
    private var lastChatProvider: Settings.Provider? = null

    /** Blocking; free chat answer for a spoken question (separate conversation from [turn]). */
    @Synchronized
    fun chat(question: String): String {
        if (!Settings.hasApiKey) throw SpokenError("Brak klucza API. Wpisz go w ustawieniach na telefonie.")
        val start = System.currentTimeMillis()
        if (start - lastChatAt > CONVERSATION_TIMEOUT_MS || lastChatProvider != Settings.provider) {
            OpenAiBackend.resetChat()
            ClaudeBackend.resetChat()
        }
        lastChatAt = start
        lastChatProvider = Settings.provider
        val answer = backend().chat(question).ifBlank { "Nie wiem, co odpowiedzieć." }
        Log.i(TAG, "Chat took ${System.currentTimeMillis() - start} ms")
        return answer
    }

    private val RECAP_PROMPT = """
        You help a driver who listens to an audiobook and wants a reminder of the story so far,
        or asks a question about it. You get the YouTube title of the recording (it usually contains
        the book title and author), how much has been listened to, and sometimes a question.
        Everything you write is read aloud in the car.

        Rules:
        - Work out the book title and author from the recording title (ignore words like "audiobook",
          "cały", "czyta", channel names).
        - If you are not sure of the book's plot or characters, search the internet once (one query:
          title, author and "streszczenie" or "opis") before answering. Never search more than once:
          the driver is waiting. If you know it even roughly, help:
          summarize, and mark the parts you are less sure of with "o ile pamiętam". A partial, honest
          reminder is much better than none.
        - Refuse only if even after searching you have no idea what this book is, or it is a podcast,
          lecture or other non-fiction talk: then one Polish sentence saying so.
        - Plot summaries found online often give away the ending. Take from them only what surely
          happens before the given point; ignore the rest completely.
        - NO SPOILERS. Use only events that surely happen before the given point. Be conservative: treat
          the point as earlier than stated (about 85% of it). Never mention, hint at or foreshadow anything
          later - not even "it will turn out", "later", twists, deaths, culprits or the ending.
        - Reminder: 4-6 short spoken sentences in Polish: who is who, where we are, what just happened.
        - Question: answer briefly in Polish using only what is known up to that point; if the answer
          would reveal later events, say that it will become clear later in the book.
        - No lists, markdown, URLs, source names or emoji.
    """.trimIndent()

    /**
     * Blocking. Spoiler-free reminder of the story up to [positionMs] (or an answer to [question]),
     * from the model's own knowledge of the book.
     */
    fun recap(entry: Entry, positionMs: Long, durationMs: Long, question: String?): String {
        if (!Settings.hasApiKey) throw SpokenError("Przypominanie wymaga klucza API. Wpisz go w ustawieniach na telefonie.")
        val start = System.currentTimeMillis()
        val percent = if (durationMs > 0) (positionMs * 100 / durationMs).toInt() else null
        val prompt = buildString {
            append("Nagranie: ${entry.title}\nKanał i długość: ${entry.subtitle}\n")
            Tags.get(entry.id)?.let { append("Opis: ${it.genre}, autor: ${it.author}, rodzaj: ${it.kind}\n") }
            append("Przesłuchano: ${formatMinutes(positionMs)}")
            if (percent != null) append(" z ${formatMinutes(durationMs)} (ok. $percent%)")
            append('\n')
            if (question.isNullOrBlank()) append("Prośba: przypomnij, co było do tej pory.")
            else append("Pytanie słuchacza: $question")
        }
        // Fast setting: the web search makes up for less thinking (with "thorough" it took over 30 s).
        val answer = backend().oneShot(RECAP_PROMPT, prompt, thorough = false, web = true).trim()
        Log.i(TAG, "Recap of \"${entry.title}\" at ${percent ?: "?"}% took ${System.currentTimeMillis() - start} ms")
        return answer.ifBlank { "Nie potrafię teraz tego przypomnieć." }
    }

    private fun formatMinutes(ms: Long): String {
        val minutes = ms / 60_000
        return if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min" else "$minutes min"
    }

    /** Current lists, numbered as on screen, so "pozycja 5" resolves. */
    private fun stateText(context: ListContext): String = buildString {
        val filter = Library.myListFilter.value
        append("Stan aplikacji:\n")
        append(
            if (context == ListContext.MY_LIST) {
                "Użytkownik patrzy na: Moja lista" + (filter?.let { " (filtr: ${it.label})" } ?: "")
            } else {
                "Użytkownik patrzy na: Wyniki"
            }
        ).append('\n')
        append("Wyniki:\n")
        Library.results.value.forEachIndexed { i, e -> append("${i + 1}. ").append(candidateLine(e)).append('\n') }
        if (Library.results.value.isEmpty()) append("(puste)\n")
        append("Moja lista (numery jak na ekranie):\n")
        Library.visibleMyList().forEachIndexed { i, e -> append("${i + 1}. ").append(describedLine(e)).append('\n') }
        if (Library.visibleMyList().isEmpty()) append("(pusta)\n")
        if (filter != null) {
            append("Cała Moja lista (bez filtra):\n")
            Library.myList.value.forEach { append("- ").append(describedLine(it)).append('\n') }
        }
    }

    private fun describedLine(e: Entry): String {
        val tags = Tags.get(e.id) ?: return candidateLine(e)
        return candidateLine(e) + " | ${tags.genre}, ${tags.author}, lektor: ${tags.reader.ifBlank { "?" }}, ${tags.kind}"
    }

    /**
     * Blocking; asks the AI once to describe saved items (genre, author, reader, kind) so that
     * Moja lista can be filtered locally and instantly later.
     */
    fun describe(entries: List<Entry>): Map<String, ItemTags> {
        if (entries.isEmpty() || !Settings.hasApiKey) return emptyMap()
        val start = System.currentTimeMillis()
        val prompt = buildString {
            append("Opisz każdą pozycję. Odpowiedz wyłącznie tablicą JSON, bez komentarza:\n")
            append("[{\"id\": \"...\", \"genre\": \"...\", \"author\": \"...\", \"reader\": \"...\", \"kind\": \"...\"}]\n")
            append("genre: jedno-dwa słowa po polsku (np. kryminał, fantastyka, przygodowa, obyczajowa, historyczna, ")
            append("horror, romans, reportaż, popularnonaukowa, biografia, dla dzieci, poezja, rozmowa, publicystyka, inne). ")
            append("Dla znanych książek użyj swojej wiedzy. author: autor książki (lub prowadzący podcast). ")
            append("reader: lektor, jeśli wynika z tytułu lub kanału, inaczej pusty. ")
            append("kind: audiobook, słuchowisko, podcast albo inne.\n\nPozycje:\n")
            entries.forEach { append(candidateLine(it)).append('\n') }
        }
        val text = backend().oneShot("You classify audiobooks and podcasts. Output JSON only.", prompt)
        val json = text.substring(text.indexOf('[').coerceAtLeast(0), (text.lastIndexOf(']') + 1).coerceAtLeast(0))
        val array = org.json.JSONArray(json)
        val known = entries.map { it.id }.toSet()
        val result = (0 until array.length()).mapNotNull { i ->
            val o = array.getJSONObject(i)
            val id = o.optString("id").trim().removePrefix("[").removeSuffix("]")
            val fullId = if (id in known) id else YouTube.ID_PREFIX + id
            if (fullId !in known) return@mapNotNull null
            fullId to ItemTags(o.optString("genre"), o.optString("author"), o.optString("reader"), o.optString("kind"))
        }.toMap()
        Log.i(TAG, "Described ${result.size}/${entries.size} items in ${System.currentTimeMillis() - start} ms")
        return result
    }

    private fun candidateLine(e: Entry) = "[${e.id}] ${e.title} — ${e.subtitle}"

    /** Models sometimes drop the "yt:" prefix or keep the brackets; accept those forms too. */
    private fun find(rawId: String): Entry? {
        val id = rawId.trim().removePrefix("[").removeSuffix("]").trim()
        return Library.find(id) ?: candidates[id]
            ?: Library.find(YouTube.ID_PREFIX + id) ?: candidates[YouTube.ID_PREFIX + id]
    }

    /** Executes one tool call; the returned text goes back to the model as the tool result. */
    fun runTool(name: String, args: Map<String, Any?>): String = when (name) {
        "search_youtube" -> {
            val start = System.currentTimeMillis()
            val queries = (args["queries"] as List<*>).map { it.toString() }.take(4)
            // Queries run in parallel: this is most of the waiting time.
            val perQuery = queries
                .map { q -> searchPool.submit<List<Entry>> { runCatching { YouTube.search(q) }.getOrDefault(emptyList()) } }
                .map { it.get().take(MAX_CANDIDATES_PER_QUERY) }
            val found = linkedMapOf<String, Entry>()
            perQuery.flatten().forEach { found.putIfAbsent(it.id, it) }
            candidates.putAll(found)
            Log.i(TAG, "search_youtube $queries: ${found.size} in ${System.currentTimeMillis() - start} ms")
            if (found.isEmpty()) "Brak wyników." else found.values.joinToString("\n") { candidateLine(it) }
        }
        "show_results" -> {
            val entries = (args["ids"] as List<*>).mapNotNull { find(it.toString()) }
            if (entries.isEmpty()) {
                "Błąd: żaden z podanych identyfikatorów nie pasuje. Użyj id dokładnie tak jak w wynikach, np. yt:abc123."
            } else {
                Library.setResults(entries)
                acted = true
                "Pokazano ${entries.size} pozycji na liście Wyniki."
            }
        }
        "play" -> {
            val entry = find(args["id"].toString())
            if (entry == null) {
                "Nie znam pozycji ${args["id"]}."
            } else {
                if (Library.find(entry.id) == null) Library.setResults(listOf(entry) + Library.results.value)
                toPlay = entry
                acted = true
                "Odtwarzanie: ${entry.title}"
            }
        }
        "save" -> {
            val entries = (args["ids"] as List<*>).mapNotNull { find(it.toString()) }
            entries.forEach { Library.addToMyList(it) }
            if (entries.isNotEmpty()) acted = true
            "Zapisano na Mojej liście: ${entries.joinToString { it.title }}"
        }
        "filter_my_list" -> {
            val ids = (args["ids"] as List<*>).mapNotNull { find(it.toString())?.id }.toSet()
            if (ids.isEmpty()) {
                Library.setMyListFilter(null)
            } else {
                Library.setMyListFilter(Library.Filter(args["label"].toString().ifBlank { "filtr" }, ids))
            }
            acted = true
            if (ids.isEmpty()) "Pokazano całą Moją listę." else "Filtr: ${ids.size} pozycji."
        }
        "remove" -> {
            val entries = (args["ids"] as List<*>).mapNotNull { find(it.toString()) }
            entries.forEach { Library.removeFromMyList(it.id) }
            if (entries.isNotEmpty()) acted = true
            "Usunięto: ${entries.joinToString { it.title }}"
        }
        "playback" -> {
            control = if (args["action"].toString() == "resume") Control.RESUME else Control.PAUSE
            acted = true
            "OK"
        }
        else -> throw IllegalArgumentException("Nieznane narzędzie $name")
    }
}
