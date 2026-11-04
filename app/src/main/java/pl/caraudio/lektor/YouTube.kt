package pl.caraudio.lektor

import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.VideoStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** YouTube as an audio source: search and stream URL resolving via NewPipeExtractor. */
object YouTube {
    const val ID_PREFIX = "yt:"

    /** Desktop browser UA, same idea as NewPipe's DownloaderImpl. */
    const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"

    /** Shorter clips are not books/podcasts. */
    private const val MIN_DURATION_SEC = 120L

    /** googlevideo URLs expire after ~6 h; keep a safety margin. */
    private val STREAM_URL_TTL_MS = TimeUnit.HOURS.toMillis(4)

    private val client = OkHttpClient.Builder()
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val streamCache = ConcurrentHashMap<String, Pair<String, Long>>()
    private val VIDEO_ID = Regex("[?&]v=([^&]+)")

    @Volatile
    private var initialized = false

    @Synchronized
    private fun ensureInit() {
        if (initialized) return
        NewPipe.init(OkHttpDownloader(client), Localization("pl", "PL"), ContentCountry("PL"))
        initialized = true
    }

    fun isYouTube(entry: Entry) = entry.id.startsWith(ID_PREFIX)

    /** Blocking; videos only, without shorts and live streams. */
    fun search(query: String): List<Entry> {
        ensureInit()
        val service = ServiceList.YouTube
        val handler = service.searchQHFactory.fromQuery(
            query, listOf(YoutubeSearchQueryHandlerFactory.VIDEOS), ""
        )
        return SearchInfo.getInfo(service, handler).relatedItems
            .filterIsInstance<StreamInfoItem>()
            .filter {
                it.streamType == StreamType.VIDEO_STREAM &&
                    !it.isShortFormContent &&
                    it.duration >= MIN_DURATION_SEC
            }
            .map { it.toEntry() }
    }

    /** Drops the remembered stream address (it broke off or expired): the next play resolves a fresh one. */
    fun forget(pageUrl: String) {
        streamCache.remove(pageUrl)
    }

    /** Blocking; returns a directly playable audio URL for a watch page URL. */
    fun audioUrl(pageUrl: String): String {
        streamCache[pageUrl]?.let { (url, time) ->
            if (System.currentTimeMillis() - time < STREAM_URL_TTL_MS) return url
        }
        ensureInit()
        val info = StreamInfo.getInfo(ServiceList.YouTube, pageUrl)
        // "Made for kids" videos (many fairy tales) come without separate audio streams, only one
        // progressive MP4 with sound: play that, the player keeps just its audio track.
        val url = pickAudio(info.audioStreams)?.content
            ?: pickMuxed(info.videoStreams)?.content
            ?: throw IllegalStateException("Brak strumienia audio dla $pageUrl")
        streamCache[pageUrl] = url to System.currentTimeMillis()
        return url
    }

    /** Smallest progressive video-with-sound stream (less data; the picture is not shown anyway). */
    private fun pickMuxed(streams: List<VideoStream>): VideoStream? =
        streams
            .filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && !it.isVideoOnly }
            .minByOrNull { it.height.takeIf { h -> h > 0 } ?: Int.MAX_VALUE }

    /** Original-language track, progressive HTTP, M4A preferred (widest device support), highest bitrate. */
    private fun pickAudio(streams: List<AudioStream>): AudioStream? =
        streams
            .filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            .filter { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }
            .sortedWith(
                compareByDescending<AudioStream> { it.format?.suffix == "m4a" }
                    .thenByDescending { it.averageBitrate }
            )
            .firstOrNull()

    private fun StreamInfoItem.toEntry(): Entry {
        // Plain regex instead of android.net.Uri keeps this usable in JVM tests.
        val videoId = VIDEO_ID.find(url)?.groupValues?.get(1) ?: url
        // YouTube returns "2 years ago" in English regardless of locale; a year reads fine in Polish.
        val year = runCatching { uploadDate?.offsetDateTime()?.year?.toString() }.getOrNull()
        val details = listOfNotNull(
            uploaderName,
            formatDuration(duration),
            year,
        ).joinToString(" · ")
        return Entry(
            id = ID_PREFIX + videoId,
            title = name,
            subtitle = details,
            uri = url,
            artwork = thumbnails.maxByOrNull { it.height }?.url,
        )
    }

    private fun formatDuration(seconds: Long): String {
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
}

/** HTTP client for NewPipeExtractor. */
private class OkHttpDownloader(private val client: OkHttpClient) : Downloader() {
    override fun execute(request: Request): Response {
        val method = request.httpMethod()
        val body = request.dataToSend()?.toRequestBody()
            ?: if (method == "POST") ByteArray(0).toRequestBody() else null

        val builder = okhttp3.Request.Builder()
            .method(method, body)
            .url(request.url())
            .header("User-Agent", YouTube.USER_AGENT)
        request.headers().forEach { (name, values) ->
            builder.removeHeader(name)
            values.forEach { builder.addHeader(name, it) }
        }

        client.newCall(builder.build()).execute().use { response ->
            if (response.code == 429) {
                throw ReCaptchaException("reCaptcha challenge requested", request.url())
            }
            return Response(
                response.code,
                response.message,
                response.headers.toMultimap(),
                response.body?.string(),
                response.request.url.toString(),
            )
        }
    }
}

/**
 * Rewrites requests to YouTube's videoplayback URLs the way NewPipe's player does:
 * POST with a fixed body, byte range and request number as query parameters
 * (instead of a Range header), and client-specific headers.
 */
object YouTubeStreamRequests : ResolvingDataSource.Resolver {
    private val POST_BODY = byteArrayOf(0x78, 0)
    private val requestNumber = AtomicInteger()

    override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        val url = dataSpec.uri.toString()
        if (!url.contains("googlevideo.com") || !url.contains("videoplayback")) return dataSpec

        val newUrl = StringBuilder(url)
        if (!url.contains("&rn=")) newUrl.append("&rn=").append(requestNumber.getAndIncrement())
        if (dataSpec.position != 0L || dataSpec.length != C.LENGTH_UNSET.toLong()) {
            newUrl.append("&range=").append(dataSpec.position).append('-')
            if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                newUrl.append(dataSpec.position + dataSpec.length - 1)
            }
        }

        val headers = dataSpec.httpRequestHeaders.toMutableMap()
        if (YoutubeParsingHelper.isVisionOsStreamingUrl(url)) {
            headers["User-Agent"] = YoutubeParsingHelper.getVisionOsUserAgent(null)
        }
        if (YoutubeParsingHelper.isWebStreamingUrl(url)) {
            headers["Origin"] = "https://www.youtube.com"
            headers["Referer"] = "https://www.youtube.com"
            headers["Sec-Fetch-Dest"] = "empty"
            headers["Sec-Fetch-Mode"] = "cors"
            headers["Sec-Fetch-Site"] = "cross-site"
        }

        // The range now travels in the URL, so the upstream must not send a Range header.
        return dataSpec.buildUpon()
            .setUri(newUrl.toString())
            .setPosition(0)
            .setLength(C.LENGTH_UNSET.toLong())
            .setHttpMethod(DataSpec.HTTP_METHOD_POST)
            .setHttpBody(POST_BODY)
            .setHttpRequestHeaders(headers)
            .build()
    }
}
