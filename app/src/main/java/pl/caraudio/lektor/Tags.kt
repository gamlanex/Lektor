package pl.caraudio.lektor

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/** What the AI said about a saved item, so Moja lista can be filtered instantly. */
data class ItemTags(
    val genre: String,
    val author: String,
    val reader: String,
    val kind: String,
) {
    fun searchText() = "$genre $author $reader $kind".lowercase()
}

/** Persistent per-item tags (one AI description per saved item, done once in the background). */
object Tags {
    private lateinit var prefs: SharedPreferences
    private val _all = MutableStateFlow<Map<String, ItemTags>>(emptyMap())
    val all: StateFlow<Map<String, ItemTags>> = _all

    @Synchronized
    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences("tags", Context.MODE_PRIVATE)
        _all.value = prefs.all.mapNotNull { (id, value) ->
            runCatching {
                val o = JSONObject(value as String)
                id to ItemTags(o.optString("genre"), o.optString("author"), o.optString("reader"), o.optString("kind"))
            }.getOrNull()
        }.toMap()
    }

    fun get(id: String): ItemTags? = _all.value[id]

    @Synchronized
    fun putAll(tags: Map<String, ItemTags>) {
        if (tags.isEmpty()) return
        val editor = prefs.edit()
        tags.forEach { (id, t) ->
            editor.putString(
                id,
                JSONObject().put("genre", t.genre).put("author", t.author).put("reader", t.reader).put("kind", t.kind).toString(),
            )
        }
        editor.apply()
        _all.value = _all.value + tags
    }
}

/** Duration in minutes parsed from an entry subtitle like "Kanał · 5:13:21 · 2024". */
fun Entry.durationMinutes(): Int? {
    val match = Regex("(?:(\\d+):)?(\\d{1,2}):(\\d{2})(?!\\d)").find(subtitle) ?: return null
    val h = match.groupValues[1].toIntOrNull() ?: 0
    val m = match.groupValues[2].toInt()
    return h * 60 + m
}
