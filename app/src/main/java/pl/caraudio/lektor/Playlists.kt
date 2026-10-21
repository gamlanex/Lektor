package pl.caraudio.lektor

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer

/** A user playlist: a named label on items of Moja lista (one item can be on several), in the user's order. */
data class Playlist(val id: String, val name: String, val items: List<String>)

/**
 * Playlists, Kindle-collection style: Moja lista stays the one library, playlists only group it.
 * Removing an item from a playlist keeps it in the library; deleting a playlist keeps its books.
 * Stored separately from Moja lista, so the list itself never changes format.
 */
object Playlists {
    private const val PREFS = "playlists"
    private const val KEY = "list"

    /** Built-in selections on the phone's strip (not stored, cannot be renamed or deleted). */
    const val ALL = "builtin:all"
    const val LISTENING = "builtin:listening"

    private lateinit var prefs: SharedPreferences

    private val _all = MutableStateFlow<List<Playlist>>(emptyList())

    /** User playlists in the user's order (strip, edit screen and car). */
    val all: StateFlow<List<Playlist>> = _all

    @Synchronized
    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _all.value = prefs.getString(KEY, null)?.let(::decode).orEmpty()
    }

    fun get(id: String): Playlist? = _all.value.find { it.id == id }

    /** Playlist ids the item is on. */
    fun of(itemId: String): Set<String> = _all.value.filter { itemId in it.items }.map { it.id }.toSet()

    /** New playlist, or the existing one with the same name (case and accents ignored). */
    fun create(name: String): Playlist {
        val clean = name.trim().replace(Regex("\\s+"), " ")
        findExact(clean)?.let { return it }
        val playlist = Playlist("pl:${java.util.UUID.randomUUID()}", clean, emptyList())
        update(_all.value + playlist)
        return playlist
    }

    fun rename(id: String, name: String) {
        val clean = name.trim().replace(Regex("\\s+"), " ")
        if (clean.isEmpty()) return
        update(_all.value.map { if (it.id == id) it.copy(name = clean) else it })
    }

    /** Deletes the playlist only; its books stay on Moja lista. */
    fun delete(id: String) = update(_all.value.filterNot { it.id == id })

    /** Moves a playlist one step up (-1) or down (+1) in the order. */
    fun move(id: String, by: Int) {
        val list = _all.value.toMutableList()
        val from = list.indexOfFirst { it.id == id }
        val to = from + by
        if (from < 0 || to !in list.indices) return
        list.add(to, list.removeAt(from))
        update(list)
    }

    /** Puts the item on exactly [ids] (popup with checkboxes). */
    fun setMembership(itemId: String, ids: Set<String>) = update(
        _all.value.map { if (it.id in ids) it.withItem(itemId) else it.copy(items = it.items - itemId) }
    )

    fun add(itemId: String, playlistId: String) =
        update(_all.value.map { if (it.id == playlistId) it.withItem(itemId) else it })

    fun remove(itemId: String, playlistId: String) =
        update(_all.value.map { if (it.id == playlistId) it.copy(items = it.items - itemId) else it })

    /** New order of the playlist's books ([shown] = the books in their new order, possibly only some). */
    fun reorder(playlistId: String, shown: List<String>) =
        update(_all.value.map { if (it.id == playlistId) it.copy(items = reorderWithin(it.items, shown)) else it })

    private fun Playlist.withItem(itemId: String) = if (itemId in items) this else copy(items = items + itemId)

    /** The item left the library: off every playlist too. */
    fun forget(itemId: String) {
        if (_all.value.any { itemId in it.items }) update(_all.value.map { it.copy(items = it.items - itemId) })
    }

    /** Items of Moja lista shown for a selection ([ALL], [LISTENING] or a playlist id): a playlist in its own order. */
    fun select(list: List<Entry>, selection: String): List<Entry> = when (selection) {
        ALL -> list
        LISTENING -> list.filter { Positions.get(it.id) > 0 && !Positions.isFinished(it.id) }
        else -> get(selection)?.items?.let { ids ->
            val byId = list.associateBy { it.id }
            ids.mapNotNull { byId[it] }
        } ?: list
    }

    /** Short name of a selection for screens and the car. */
    fun label(selection: String): String = when (selection) {
        ALL -> "Wszystkie"
        LISTENING -> "Słucham"
        else -> get(selection)?.name ?: "Wszystkie"
    }

    /**
     * Playlist named in a spoken phrase ("pokaż kryminały", "kryminałów"): words are compared by
     * their stem, so Polish endings do not matter. Longest matching name wins.
     */
    fun findSpoken(text: String): Playlist? {
        val words = stems(text)
        return _all.value
            .filter { p -> stems(p.name).let { name -> name.isNotEmpty() && name.all { it in words } } }
            .maxByOrNull { it.name.length }
    }

    private fun findExact(name: String): Playlist? = _all.value.find { deaccent(it.name) == deaccent(name) }

    private fun stems(text: String): Set<String> =
        // Short words ("na", "dla", "do") are skipped: "pokaż dzieci" finds "Dla dzieci".
        deaccent(text).split(Regex("[^a-z0-9]+")).filter { it.length >= 4 }.map { it.take(5) }.toSet()

    private fun deaccent(text: String): String =
        Normalizer.normalize(text.lowercase().replace('ł', 'l'), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")

    private fun update(list: List<Playlist>) {
        _all.value = list
        if (::prefs.isInitialized) prefs.edit().putString(KEY, encode(list)).apply()
    }

    private fun encode(list: List<Playlist>): String = JSONArray().apply {
        list.forEach { p ->
            put(JSONObject().put("id", p.id).put("name", p.name).put("items", JSONArray(p.items.toList())))
        }
    }.toString()

    private fun decode(json: String): List<Playlist> {
        val array = JSONArray(json)
        return (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            val items = o.optJSONArray("items") ?: JSONArray()
            Playlist(o.getString("id"), o.getString("name"), (0 until items.length()).map { items.getString(it) }.distinct())
        }
    }
}

/**
 * [full] with the items of [newOrder] rearranged into the slots they already take; items not in
 * [newOrder] stay where they are. Lets a filtered or partial view reorder the stored list safely.
 */
fun reorderWithin(full: List<String>, newOrder: List<String>): List<String> {
    val moved = newOrder.filter { it in full }.distinct()
    val movedSet = moved.toSet()
    val queue = ArrayDeque(moved)
    return full.map { if (it in movedSet) queue.removeFirst() else it }
}
