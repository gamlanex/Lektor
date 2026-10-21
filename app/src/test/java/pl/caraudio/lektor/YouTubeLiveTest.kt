package pl.caraudio.lektor

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Live check against YouTube (needs internet): search works, a stream URL resolves,
 * and the first bytes of audio download the same way the player requests them.
 * Run: gradlew testDebugUnitTest --tests "*YouTubeLiveTest*"
 */
class YouTubeLiveTest {

    @Test
    fun searchResolveAndDownloadAudio() {
        val results = YouTube.search("Znak czterech audiobook")
        println("Wyniki: ${results.size}")
        results.take(5).forEach { println("  ${it.title} | ${it.subtitle}") }
        assertTrue("no search results", results.isNotEmpty())

        val audio = YouTube.audioUrl(results.first().uri)
        println("Audio URL: ${audio.take(120)}…")

        // Mirrors YouTubeStreamRequests: POST, fixed body, range in the query.
        val request = Request.Builder()
            .url("$audio&rn=0&range=0-65535")
            .header("User-Agent", YouTube.USER_AGENT)
            .post(byteArrayOf(0x78, 0).toRequestBody())
            .build()
        OkHttpClient().newCall(request).execute().use { response ->
            val bytes = response.body?.bytes()?.size ?: 0
            println("HTTP ${response.code}, ${bytes} B, ${response.header("Content-Type")}")
            assertTrue("HTTP ${response.code}", response.isSuccessful)
            assertTrue("only $bytes bytes", bytes > 10_000)
        }
    }
}
