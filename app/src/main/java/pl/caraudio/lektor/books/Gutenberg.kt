package pl.caraudio.lektor.books

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Project Gutenberg (gutenberg.org): search through its official OPDS feed (no key), EPUB and cover
 * at fixed addresses. Polish books are few (classics); English ones are the bulk of its ~75 000.
 */
object Gutenberg {
    const val PREFIX = "gut:"

    enum class Language(val label: String, val code: String?) {
        POLISH("Polskie", "pl"), ENGLISH("Angielskie", "en"), ALL("Wszystkie", null)
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /** Books per page of the OPDS feed: a full page means there may be more. */
    const val PAGE = 25

    /**
     * Blocking: one page (up to [PAGE]) of books for [query] (blank: the most downloaded), most popular
     * first; [from] counts books already shown, for the next page.
     */
    fun search(query: String, language: Language, from: Int = 0): List<WolneLektury.Book> {
        val terms = listOfNotNull(query.trim().ifEmpty { null }, language.code?.let { "l.$it" }).joinToString(" ")
        val url = "https://www.gutenberg.org/ebooks/search.opds/".toHttpUrl().newBuilder()
            .addQueryParameter("query", terms)
            .addQueryParameter("sort_order", "downloads")
            .apply { if (from > 0) addQueryParameter("start_index", (from + 1).toString()) }
            .build()
        return parse(fetch(url.toString()))
    }

    /** OPDS feed -> books; the author/subject sections at the top of a search are skipped. */
    fun parse(xml: String): List<WolneLektury.Book> =
        Regex("(?s)<entry>(.*?)</entry>").findAll(xml).mapNotNull { m ->
            val e = m.groupValues[1]
            val id = Regex("<id>[^<]*/ebooks/(\\d+)\\.opds</id>").find(e)?.groupValues?.get(1) ?: return@mapNotNull null
            val title = Regex("(?s)<title>(.*?)</title>").find(e)?.groupValues?.get(1)?.let(::unescape)?.trim()
                ?.replace(Regex("\\s*\\((Polish|English)\\)$"), "") ?: return@mapNotNull null
            val author = Regex("(?s)<content[^>]*>(.*?)</content>").find(e)?.groupValues?.get(1)?.let(::unescape)?.trim().orEmpty()
            WolneLektury.Book(
                slug = PREFIX + id,
                title = title,
                author = author,
                kind = "",
                epoch = "",
                genre = "Project Gutenberg",
                thumb = "https://www.gutenberg.org/cache/epub/$id/pg$id.cover.medium.jpg",
            )
        }.distinctBy { it.slug }.toList()

    /** Blocking: the book's EPUB (with images). */
    fun download(id: String): ByteArray =
        client.newCall(request("https://www.gutenberg.org/ebooks/$id.epub3.images")).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("Project Gutenberg: HTTP ${r.code}")
            r.body!!.bytes()
        }

    private fun fetch(url: String): String = client.newCall(request(url)).execute().use { r ->
        if (!r.isSuccessful) throw java.io.IOException("Project Gutenberg: HTTP ${r.code}")
        r.body!!.string()
    }

    private fun request(url: String) = Request.Builder().url(url).header("User-Agent", "Lektor/1.0 (Android)").build()

    private fun unescape(s: String) = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
}
