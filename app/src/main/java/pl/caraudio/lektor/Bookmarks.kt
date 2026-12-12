package pl.caraudio.lektor

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A marked place in a book, like a bookmark in a paper book. */
data class Bookmark(val bookId: String, val positionMs: Long, val createdAt: Long)

/**
 * Bookmarks, kept apart from the listening position: losing or moving the position never
 * touches them. Added from the player (phone and car) or by voice ("zakładka").
 */
object Bookmarks {
    private const val PREFS = "bookmarks"
    private const val KEY = "list"

    /** Two marks closer than this are the same place (a double press). */
    private const val SAME_PLACE_MS = 15_000L

    private lateinit var prefs: SharedPreferences

    private val _all = MutableStateFlow<List<Bookmark>>(emptyList())
    val all: StateFlow<List<Bookmark>> = _all

    @Synchronized
    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _all.value = prefs.getString(KEY, null)?.let { runCatching { decode(it) }.getOrNull() }.orEmpty()
    }

    /** Bookmarks of one book, in the order of the recording. */
    fun of(bookId: String): List<Bookmark> = _all.value.filter { it.bookId == bookId }.sortedBy { it.positionMs }

    /** Books that have bookmarks, the most recently marked first. */
    fun books(): List<String> =
        _all.value.groupBy { it.bookId }.entries.sortedByDescending { e -> e.value.maxOf { it.createdAt } }.map { it.key }

    /** The bookmark made last in this book ("wróć do zakładki", "usuń zakładkę"). */
    fun latest(bookId: String): Bookmark? = _all.value.filter { it.bookId == bookId }.maxByOrNull { it.createdAt }

    /** New bookmark; a press at nearly the same place returns the existing one instead of a duplicate. */
    fun add(bookId: String, positionMs: Long, now: Long = System.currentTimeMillis()): Bookmark {
        val position = positionMs.coerceAtLeast(0)
        _all.value.find { it.bookId == bookId && kotlin.math.abs(it.positionMs - position) < SAME_PLACE_MS }?.let { return it }
        val mark = Bookmark(bookId, position, now)
        update(_all.value + mark)
        Diag.log("Bookmark added: $bookId at ${position / 1000}s")
        return mark
    }

    fun remove(mark: Bookmark) {
        update(_all.value.filterNot { it == mark })
        Diag.log("Bookmark removed: ${mark.bookId} at ${mark.positionMs / 1000}s")
    }

    /** New positions for some bookmarks (own books after a voice change: same sentence, other time). */
    fun move(changes: Map<Bookmark, Long>) {
        if (changes.isEmpty()) return
        update(_all.value.map { m -> changes[m]?.let { m.copy(positionMs = it) } ?: m })
    }

    /** Puts back a bookmark removed a moment ago ("Cofnij"). */
    fun restore(mark: Bookmark) {
        if (mark !in _all.value) update(_all.value + mark)
    }

    /** All bookmarks of the book; returns how many there were. */
    fun removeAll(bookId: String): Int {
        val count = _all.value.count { it.bookId == bookId }
        if (count > 0) {
            update(_all.value.filterNot { it.bookId == bookId })
            Diag.log("Bookmarks removed: all $count of $bookId")
        }
        return count
    }

    /** Car media id of a bookmark: the position goes first, book ids contain ':' themselves. */
    fun mediaId(mark: Bookmark): String = "$MEDIA_PREFIX${mark.positionMs}:${mark.bookId}"

    /** (book id, position) from a car media id, or null when it is not a bookmark. */
    fun parseMediaId(mediaId: String): Pair<String, Long>? {
        if (!mediaId.startsWith(MEDIA_PREFIX)) return null
        val rest = mediaId.removePrefix(MEDIA_PREFIX)
        val colon = rest.indexOf(':')
        if (colon <= 0) return null
        val position = rest.substring(0, colon).toLongOrNull() ?: return null
        val bookId = rest.substring(colon + 1).takeIf { it.isNotEmpty() } ?: return null
        return bookId to position
    }

    const val MEDIA_PREFIX = "bm:"

    private fun update(list: List<Bookmark>) {
        _all.value = list
        if (::prefs.isInitialized) prefs.edit().putString(KEY, encode(list)).apply()
    }

    private fun encode(list: List<Bookmark>): String = JSONArray().apply {
        list.forEach { put(JSONObject().put("book", it.bookId).put("pos", it.positionMs).put("at", it.createdAt)) }
    }.toString()

    private fun decode(json: String): List<Bookmark> {
        val array = JSONArray(json)
        return (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            Bookmark(o.getString("book"), o.getLong("pos"), o.optLong("at"))
        }
    }
}

/** "1:23:45" / "23:45": place in the recording, as on the player. */
fun clockLabel(ms: Long): String {
    val total = ms.coerceAtLeast(0) / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** "4 lis 18:20": when the bookmark was made. */
fun bookmarkDate(at: Long): String =
    if (at <= 0) "" else SimpleDateFormat("d MMM HH:mm", Locale.forLanguageTag("pl")).format(Date(at))

/** Spoken form of a place: "godzina 1, minuta 23" reads badly, so "1 godzina 23 minuty" style. */
fun spokenPlace(ms: Long): String {
    val minutes = ms / 60_000
    val h = minutes / 60
    val m = minutes % 60
    fun plural(n: Long, one: String, few: String, many: String) =
        "$n " + when {
            n == 1L -> one
            n % 10 in 2..4 && n % 100 !in 12..14 -> few
            else -> many
        }
    return when {
        h > 0 && m > 0 -> plural(h, "godzina", "godziny", "godzin") + " " + plural(m, "minuta", "minuty", "minut")
        h > 0 -> plural(h, "godzina", "godziny", "godzin")
        else -> plural(m, "minuta", "minuty", "minut")
    }
}
