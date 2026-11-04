package pl.caraudio.lektor

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Listening progress per media id: last position, when it was last played, the real duration
 * (once known from the player) and whether it was finished. Survives restarts.
 */
object Positions {
    /** Don't bother remembering the very beginning, and treat the last moments as finished. */
    private const val MIN_MS = 10_000L
    private const val END_MARGIN_MS = 30_000L

    private lateinit var prefs: SharedPreferences

    private val _changes = MutableStateFlow(0)

    /** Bumps on every change, so lists showing progress can refresh. */
    val changes: StateFlow<Int> = _changes

    @Synchronized
    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences("positions", Context.MODE_PRIVATE)
    }

    private val ready get() = ::prefs.isInitialized

    fun get(mediaId: String): Long = if (ready) prefs.getLong(mediaId, 0L) else 0L

    fun lastPlayed(mediaId: String): Long = if (ready) prefs.getLong("t:$mediaId", 0L) else 0L

    fun duration(mediaId: String): Long = if (ready) prefs.getLong("d:$mediaId", 0L) else 0L

    fun isFinished(mediaId: String): Boolean = ready && prefs.getBoolean("done:$mediaId", false)

    /** The most recently played item that has a saved position and isn't finished, or null. */
    fun lastUnfinished(): String? {
        if (!ready) return null
        return prefs.all.keys
            .filter { it.startsWith("t:") }
            .map { it.removePrefix("t:") }
            .filter { get(it) > 0 && !isFinished(it) }
            .maxByOrNull { lastPlayed(it) }
    }

    fun save(mediaId: String, positionMs: Long, durationMs: Long) {
        if (!ready) return
        // A length much shorter than the one known before comes from a partial stream (offline cache,
        // broken download): keep the known length, or a book would count as finished in the middle.
        val stored = duration(mediaId)
        val length = if (stored > 0 && durationMs in 1 until stored * 8 / 10) stored else durationMs
        if (length > 0 && positionMs > length - END_MARGIN_MS) {
            Diag.log("Positions: $mediaId at ${positionMs / 1000}s of ${length / 1000}s counts as finished")
            markFinished(mediaId)
            return
        }
        val edit = prefs.edit()
        if (length > 0) edit.putLong("d:$mediaId", length)
        if (positionMs < MIN_MS) {
            if (get(mediaId) > 0) Diag.log("Positions: $mediaId back to the start (was ${get(mediaId) / 1000}s)")
            edit.remove(mediaId)
        } else {
            edit.putLong(mediaId, positionMs)
                .putLong("t:$mediaId", System.currentTimeMillis())
                .remove("done:$mediaId")
        }
        edit.apply()
        _changes.value++
    }

    /** Played to the end: next time it starts from the beginning, shown as "wysłuchane". */
    fun markFinished(mediaId: String) {
        if (!ready) return
        prefs.edit()
            .remove(mediaId)
            .putBoolean("done:$mediaId", true)
            .putLong("t:$mediaId", System.currentTimeMillis())
            .apply()
        _changes.value++
    }

    /** 0..1 listened, or null when unknown / not started. */
    fun progress(entry: Entry): Float? {
        if (isFinished(entry.id)) return 1f
        val position = get(entry.id)
        if (position <= 0) return null
        val total = duration(entry.id).takeIf { it > 0 } ?: entry.durationMinutes()?.let { it * 60_000L } ?: return null
        return (position.toFloat() / total).coerceIn(0.01f, 0.99f)
    }

    /** Remaining time in ms, or null when unknown. */
    fun remaining(entry: Entry): Long? {
        val position = get(entry.id)
        if (position <= 0) return null
        val total = duration(entry.id).takeIf { it > 0 } ?: entry.durationMinutes()?.let { it * 60_000L } ?: return null
        return (total - position).coerceAtLeast(0)
    }
}
