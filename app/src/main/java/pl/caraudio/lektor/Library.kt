package pl.caraudio.lektor

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import pl.caraudio.lektor.books.OwnBooks

/** One playable position on either list. Empty [uri] means "not playable" (e.g. a failed recording). */
data class Entry(
    val id: String,
    val title: String,
    val subtitle: String,
    val uri: String,
    val artwork: String? = null,
)

/**
 * The two lists shared by the phone UI and Android Auto (same process). Both survive restarts:
 * "Moja lista" for good, "Szukaj" shows the last search until the next one.
 */
object Library {
    private const val PREFS = "library"
    private const val KEY_MY_LIST = "my_list"
    private const val KEY_RESULTS = "results"

    /** Demo chapters seeded by early prototypes; removed from stored lists. */
    private const val DEMO_PREFIX = "wl:znak-"

    private lateinit var prefs: SharedPreferences

    private val _myList = MutableStateFlow<List<Entry>>(emptyList())
    private val _results = MutableStateFlow<List<Entry>>(emptyList())
    val myList: StateFlow<List<Entry>> = _myList
    val results: StateFlow<List<Entry>> = _results

    @Synchronized
    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _myList.value = prefs.getString(KEY_MY_LIST, null)?.let(::decode).orEmpty().filterNot { it.id.startsWith(DEMO_PREFIX) }
        _results.value = prefs.getString(KEY_RESULTS, null)?.let(::decode).orEmpty()
    }

    /** Also finds own books ("Moje książki"), so they play, keep their place and take bookmarks like the rest. */
    fun find(id: String): Entry? =
        _myList.value.find { it.id == id } ?: _results.value.find { it.id == id } ?: OwnBooks.find(id)

    /** Active filter on Moja lista: [label] shown on screen, [ids] the items that stay visible. */
    data class Filter(val label: String, val ids: Set<String>)

    private val _myListFilter = MutableStateFlow<Filter?>(null)
    val myListFilter: StateFlow<Filter?> = _myListFilter

    fun setMyListFilter(filter: Filter?) {
        _myListFilter.value = filter
    }

    private val _playlist = MutableStateFlow(Playlists.ALL)

    /**
     * Playlist chosen on Moja lista ([Playlists.ALL] = the whole list). Not stored: every start
     * shows the whole list, so the car never opens on a playlist picked days ago.
     */
    val playlist: StateFlow<String> = _playlist

    fun selectPlaylist(selection: String) {
        _playlist.value = selection
    }

    /** Moja lista as shown: playlist, then filter, in list order; numbers ("graj dwójkę") refer to this. */
    fun visibleMyList(): List<Entry> =
        visible(Playlists.select(_myList.value, _playlist.value), _myListFilter.value)

    /**
     * Started items first, most recently listened on top ("Słuchane teraz"), then the rest in list
     * order. Same order on the phone and in the car, so numbers match.
     */
    fun visible(list: List<Entry>, filter: Filter?): List<Entry> {
        val shown = if (filter == null) list else list.filter { it.id in filter.ids }
        val (started, rest) = shown.partition { Positions.get(it.id) > 0 }
        return started.sortedByDescending { Positions.lastPlayed(it.id) } + rest
    }

    fun removeFromResults(id: String) {
        _results.value = _results.value.filterNot { it.id == id }
        persistResults()
    }

    /** A new search replaces the previous results. */
    fun setResults(entries: List<Entry>) {
        // Ids must be unique (list keys); the AI or YouTube can repeat an item.
        _results.value = entries.distinctBy { it.id }
        persistResults()
    }

    /** Newest result goes on top. */
    fun addResult(entry: Entry) {
        _results.value = (listOf(entry) + _results.value).distinctBy { it.id }
        persistResults()
    }

    /** "Przepisz na stałą listę": moves a result to the persistent list. */
    fun moveToMyList(id: String): Boolean {
        val entry = _results.value.find { it.id == id } ?: return false
        _results.value = _results.value - entry
        persistResults()
        if (_myList.value.none { it.id == id }) {
            _myList.value = _myList.value + entry
            persist()
        }
        return true
    }

    /** Saves an entry that may not be on "Wyniki" (e.g. picked by the assistant). */
    fun addToMyList(entry: Entry) {
        if (!moveToMyList(entry.id) && _myList.value.none { it.id == entry.id }) {
            _myList.value = _myList.value + entry
            persist()
        }
    }

    /** New order from the "Ułóż" mode on "Wszystkie": [shown] ids in their new order (maybe filtered). */
    fun reorderMyList(shown: List<String>) {
        val byId = _myList.value.associateBy { it.id }
        _myList.value = reorderWithin(_myList.value.map { it.id }, shown).mapNotNull { byId[it] }
        persist()
    }

    /** Gone for good: off Moja lista and every playlist (downloads go with the list change). */
    fun removeFromMyList(id: String) {
        _myList.value = _myList.value.filterNot { it.id == id }
        persist()
        Playlists.forget(id)
        Bookmarks.removeAll(id)
    }

    private fun persist() {
        prefs.edit().putString(KEY_MY_LIST, encode(_myList.value)).apply()
    }

    /** Only real search results; recordings and error rows are not worth keeping. */
    private fun persistResults() {
        if (!::prefs.isInitialized) return
        val keep = _results.value.filter { it.uri.isNotEmpty() && !it.id.startsWith("rec:") }
        prefs.edit().putString(KEY_RESULTS, encode(keep)).apply()
    }

    private fun encode(entries: List<Entry>): String {
        val array = JSONArray()
        entries.forEach { e ->
            array.put(
                JSONObject()
                    .put("id", e.id)
                    .put("title", e.title)
                    .put("subtitle", e.subtitle)
                    .put("uri", e.uri)
                    .put("artwork", e.artwork ?: "")
            )
        }
        return array.toString()
    }

    private fun decode(json: String): List<Entry> {
        val array = JSONArray(json)
        return (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            Entry(
                id = o.getString("id"),
                title = o.getString("title"),
                subtitle = o.getString("subtitle"),
                uri = o.getString("uri"),
                artwork = o.optString("artwork").ifEmpty { null },
            )
        }
    }
}
