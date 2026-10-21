package pl.caraudio.lektor

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.min

/**
 * Downloads into [MediaCache] so books play without coverage:
 * - "na zapas": the next hours from the current position of books being listened to (automatic, Wi-Fi),
 * - "cała": the whole recording on request (⬇ on the card).
 * One download at a time; progress is published for the UI.
 */
object Offline {
    private const val TAG = "Lektor"

    /** Container header (codec setup) so playback can start anywhere offline. */
    private const val HEADER_BYTES = 1L shl 20
    private const val MARGIN_BYTES = 512L shl 10
    private const val CHUNK_BYTES = 2L shl 20

    private lateinit var prefs: SharedPreferences
    private val lock = Mutex()

    @Volatile
    private var writer: CacheWriter? = null

    private val _progress = MutableStateFlow<Map<String, Float>>(emptyMap())

    /** Running downloads: item id -> 0..1. */
    val progress: StateFlow<Map<String, Float>> = _progress

    private val _changes = MutableStateFlow(0)

    /** Bumps whenever the downloaded state of anything changes. */
    val changes: StateFlow<Int> = _changes

    @Synchronized
    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences("offline", Context.MODE_PRIVATE)
    }

    private val ready get() = ::prefs.isInitialized

    /** User asked for the whole recording (kept and completed when evicted or interrupted). */
    fun wantsWhole(id: String) = ready && prefs.getBoolean("whole:$id", false)

    fun setWantsWhole(id: String, value: Boolean) {
        prefs.edit().putBoolean("whole:$id", value).apply()
        _changes.value++
    }

    fun wholeIds(): List<String> = if (!ready) emptyList() else
        prefs.all.keys.filter { it.startsWith("whole:") && prefs.getBoolean(it, false) }.map { it.removePrefix("whole:") }

    private fun length(id: String) = if (ready) prefs.getLong("len:$id", 0L) else 0L
    private fun durationMs(id: String) = if (ready) prefs.getLong("dur:$id", 0L) else 0L

    /** Whole recording is in the cache. */
    fun isComplete(id: String): Boolean {
        val total = length(id)
        return total > 0 && MediaCache.cachedBytes(id) >= total - 4096
    }

    /** Minutes playable offline from the current position, or null when unknown. */
    fun aheadMinutes(entry: Entry): Int? {
        val total = length(entry.id)
        val dur = durationMs(entry.id)
        if (total <= 0 || dur <= 0) return null
        val fromByte = total * Positions.get(entry.id) / dur
        val bytes = MediaCache.cachedFrom(entry.id, fromByte)
        return (bytes.toDouble() / total * dur / 60_000).toInt()
    }

    /** Expected size of the whole recording in MB (exact once known, else ~58 MB per hour of audio). */
    fun estimatedMb(entry: Entry): Long? {
        length(entry.id).takeIf { it > 0 }?.let { return it / 1_000_000 }
        val minutes = entry.durationMinutes() ?: return null
        return minutes * 58L / 60
    }

    /** True on a metered network (mobile data). */
    fun onMeteredNetwork(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /**
     * 0..1 of the recording that is listened + ready offline ahead of the current position,
     * or null when unknown (shown as the lighter part of the progress bar).
     */
    fun readyFraction(entry: Entry): Float? {
        if (isComplete(entry.id)) return 1f
        val dur = durationMs(entry.id).takeIf { it > 0 } ?: Positions.duration(entry.id).takeIf { it > 0 } ?: return null
        val ahead = aheadMinutes(entry) ?: return null
        return ((Positions.get(entry.id) + ahead * 60_000L).toFloat() / dur).coerceIn(0f, 1f)
    }

    /** Short car-friendly label: "⬇ cała", "⬇ zapas: 2:10:00", or null. */
    fun label(entry: Entry): String? {
        if (isComplete(entry.id)) return "⬇ cała"
        val minutes = aheadMinutes(entry)?.takeIf { it >= 5 } ?: return null
        return "⬇ zapas: %d:%02d:00".format(minutes / 60, minutes % 60)
    }

    /** Wi-Fi (or any network when the user allows mobile data). */
    fun canDownloadNow(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        return !Settings.wifiOnly || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    suspend fun downloadWhole(entry: Entry): Boolean = download(entry, fromMs = null, spanMs = null)

    /** Makes sure [hours] from the current position are cached; cheap when they already are. */
    suspend fun ensureAhead(entry: Entry, hours: Int): Boolean {
        val have = aheadMinutes(entry)
        if (have != null && have >= hours * 60 * 9 / 10) return true
        return download(entry, fromMs = Positions.get(entry.id), spanMs = hours * 3_600_000L)
    }

    /** Stops the running download (e.g. its item was removed). */
    fun cancel() {
        writer?.cancel()
    }

    fun forget(id: String) {
        setWantsWhole(id, false)
        MediaCache.remove(id)
        _changes.value++
    }

    fun forgetAll() {
        cancel()
        wholeIds().forEach { setWantsWhole(it, false) }
        MediaCache.clearAll()
        _changes.value++
    }

    private suspend fun download(entry: Entry, fromMs: Long?, spanMs: Long?): Boolean = lock.withLock {
        withContext(Dispatchers.IO) {
            try {
                val url = YouTube.audioUrl(entry.uri)
                val total = Regex("[?&]clen=(\\d+)").find(url)?.groupValues?.get(1)?.toLong()
                    ?: return@withContext false
                val dur = Regex("[?&]dur=([\\d.]+)").find(url)?.groupValues?.get(1)?.toDouble()?.let { (it * 1000).toLong() }
                    ?: entry.durationMinutes()?.let { it * 60_000L } ?: return@withContext false
                prefs.edit().putLong("len:${entry.id}", total).putLong("dur:${entry.id}", dur).apply()

                val start = if (fromMs == null) 0L else (total * fromMs / dur - MARGIN_BYTES).coerceAtLeast(0)
                val length = if (spanMs == null) total - start else min(total - start, total * spanMs / dur)
                val source = MediaCache.dataSourceFactory().createDataSource()

                write(source, url, entry.id, 0, min(HEADER_BYTES, total), null)
                write(source, url, entry.id, start, length) { done ->
                    _progress.value = _progress.value + (entry.id to done)
                }
                Log.i(TAG, "Downloaded ${entry.id}: ${MediaCache.cachedBytes(entry.id) / 1_000_000} MB cached of ${total / 1_000_000} MB")
                true
            } catch (e: Exception) {
                Log.w(TAG, "Download of ${entry.id} failed", e)
                false
            } finally {
                _progress.value = _progress.value - entry.id
                _changes.value++
            }
        }
    }

    /**
     * Writes [start, start+length) in small chunks: YouTube throttles one long request to a crawl,
     * while many short range requests go at full speed (as in NewPipe / the YouTube app).
     */
    private fun write(source: CacheDataSource, url: String, id: String, start: Long, length: Long, onProgress: ((Float) -> Unit)?) {
        if (length <= 0) return
        var offset = 0L
        while (offset < length) {
            val chunk = min(CHUNK_BYTES, length - offset)
            val spec = DataSpec.Builder().setUri(url).setPosition(start + offset).setLength(chunk).setKey(id).build()
            val done = offset
            val w = CacheWriter(source, spec, null) { _, bytesCached, _ ->
                onProgress?.invoke(((done + bytesCached).toFloat() / length).coerceIn(0f, 1f))
            }
            writer = w
            try {
                w.cache()
            } finally {
                writer = null
            }
            offset += chunk
        }
    }

    /** Finished books keep their audio this long, in case you go back to the ending. */
    private val KEEP_FINISHED_MS = 3L * 24 * 3_600_000

    /** Already heard audio kept behind the current position (for "cofnij"). */
    private const val KEEP_BEHIND_MS = 10 * 60_000L

    /**
     * Frees space automatically:
     * - finished books: everything, 3 days after they were finished,
     * - books being listened to (not downloaded whole on purpose): audio more than 10 minutes behind
     *   the current position; the container header is always kept so offline playback still starts.
     */
    fun cleanup() {
        if (!ready) return
        val now = System.currentTimeMillis()
        var freed = 0L
        for (id in MediaCache.cache.keys.toList()) {
            if (Positions.isFinished(id) && now - Positions.lastPlayed(id) > KEEP_FINISHED_MS) {
                freed += MediaCache.cachedBytes(id)
                forget(id)
                continue
            }
            if (wantsWhole(id)) continue
            val position = Positions.get(id)
            val total = length(id).takeIf { it > 0 } ?: MediaCache.contentLength(id)
            val dur = durationMs(id).takeIf { it > 0 } ?: Positions.duration(id)
            if (position <= KEEP_BEHIND_MS || total <= 0 || dur <= 0) continue
            val cutoff = total * (position - KEEP_BEHIND_MS) / dur
            MediaCache.cache.getCachedSpans(id)
                .filter { it.position >= HEADER_BYTES && it.position + it.length <= cutoff }
                .forEach { span ->
                    runCatching { MediaCache.cache.removeSpan(span) }.onSuccess { freed += span.length }
                }
        }
        if (freed > 0) {
            Log.i(TAG, "Cleanup freed ${freed / 1_000_000} MB, cache now ${MediaCache.totalBytes() / 1_000_000} MB")
            _changes.value++
        }
    }

    /**
     * Background pass (service, every few minutes): clean up, then the next hours for the books
     * being listened to, then any "whole" downloads not finished yet (only when the network allows).
     */
    suspend fun autoTick(context: Context) {
        if (!ready) return
        withContext(Dispatchers.IO) { cleanup() }
        if (!canDownloadNow(context)) return
        val hours = Settings.aheadHours
        if (hours > 0) {
            Library.visibleMyList().filter { Positions.get(it.id) > 0 && YouTube.isYouTube(it) }.take(3).forEach {
                ensureAhead(it, hours)
            }
        }
        wholeIds().mapNotNull { Library.find(it) }.filter { !isComplete(it.id) }.forEach { downloadWhole(it) }
    }
}
