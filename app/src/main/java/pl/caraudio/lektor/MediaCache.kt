package pl.caraudio.lektor

import android.content.Context
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

/**
 * One on-device audio cache for the whole app: whatever is played or downloaded stays here
 * (keyed by item id, since YouTube URLs change), so playback works without coverage.
 * Oldest data is evicted above the size limit from [Settings].
 */
object MediaCache {
    lateinit var cache: SimpleCache
        private set

    private lateinit var upstream: DataSource.Factory

    @Synchronized
    fun init(context: Context) {
        if (::cache.isInitialized) return
        val app = context.applicationContext
        val limitBytes = Settings.cacheLimitGb.toLong() * 1024 * 1024 * 1024
        cache = SimpleCache(File(app.filesDir, "media"), LeastRecentlyUsedCacheEvictor(limitBytes), StandaloneDatabaseProvider(app))
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(YouTube.USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
        upstream = ResolvingDataSource.Factory(DefaultDataSource.Factory(app, http), YouTubeStreamRequests)
    }

    /** Reads from the cache first, fetches (and stores) the rest. Used by the player and the downloader. */
    fun dataSourceFactory(): CacheDataSource.Factory =
        CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    fun cachedBytes(id: String): Long = cache.getCachedSpans(id).sumOf { it.length }

    /** Contiguous cached bytes starting at [position]. */
    fun cachedFrom(id: String, position: Long): Long = cache.getCachedBytes(id, position, Long.MAX_VALUE).coerceAtLeast(0)

    fun contentLength(id: String): Long = ContentMetadata.getContentLength(cache.getContentMetadata(id))

    fun remove(id: String) = runCatching { cache.removeResource(id) }

    fun totalBytes(): Long = cache.cacheSpace

    fun clearAll() {
        cache.keys.toList().forEach { remove(it) }
    }
}
