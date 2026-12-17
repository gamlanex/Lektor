package pl.caraudio.lektor.books

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.util.concurrent.TimeUnit

/**
 * Free books from Wolne Lektury (wolnelektury.pl): the catalogue and its curated collections (public
 * API, no key) and EPUB downloads, imported like any own book. Texts are public domain; the EPUB keeps
 * Wolne Lektury's credits and licence page, as their CC BY-SA terms ask.
 */
object WolneLektury {
    class Book(
        val slug: String,
        val title: String,
        val author: String,
        val kind: String,
        val epoch: String,
        val genre: String = "",
        val thumb: String? = null,
        val color: String? = null,
    ) {
        /** Lowercase, without Polish letters: "Bolesław Prus Lalka" -> "boleslaw prus lalka". */
        val key = fold("$author $title")
    }

    /** Literary kind as the catalogue names it; null = everything. */
    enum class Kind(val label: String, val api: String?) {
        PROSE("Książki", "Epika"), POETRY("Wiersze", "Liryka"), DRAMA("Dramaty", "Dramat"), ALL("Wszystko", null)
    }

    class Shelf(val slug: String, val title: String)

    /** Shelves on the start screen, school readings first: Wolne Lektury collection slugs. */
    val SHELVES = listOf(
        Shelf("wybor-lektur-dla-uczniow-szkol-podstawowych", "Lektury – szkoła podstawowa"),
        Shelf("lektury-do-egzaminu-osmoklasisty", "Do egzaminu ósmoklasisty"),
        Shelf("wybor-lektur-dla-uczniow-liceow", "Lektury – liceum i technikum"),
        Shelf("Kryminal-sensacja", "Kryminał i sensacja"),
        Shelf("literatura-przygodowa", "Przygoda"),
        Shelf("fantastyka", "Fantastyka"),
        Shelf("na-dlugie-wieczory", "Na długie wieczory"),
        Shelf("literatura-dla-dzieci-i-mlodziezy-2", "Dla dzieci i młodzieży"),
    )

    private const val API = "https://wolnelektury.pl/api/"
    private const val CACHE_DAYS = 7L

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var books: List<Book>? = null
    private val shelves = java.util.concurrent.ConcurrentHashMap<String, List<Book>>()

    /** Blocking: the whole catalogue (~7 700 titles), kept on the phone for a week. */
    @Synchronized
    fun catalogue(cacheDir: File): List<Book> {
        books?.let { return it }
        return parse(cached(cacheDir, "wolnelektury.json", API + "books/")).also { books = it }
    }

    /** Blocking: the books of one collection, kept on the phone for a week. */
    fun shelf(cacheDir: File, slug: String): List<Book> = shelves[slug] ?: run {
        val json = cached(cacheDir, "wl_$slug.json", API + "collections/$slug/")
        parse(JSONObject(json).optJSONArray("books")?.toString() ?: "[]").also { shelves[slug] = it }
    }

    private fun cached(cacheDir: File, name: String, url: String): String {
        val file = File(cacheDir, name)
        val fresh = file.exists() && System.currentTimeMillis() - file.lastModified() < TimeUnit.DAYS.toMillis(CACHE_DAYS)
        if (fresh) return file.readText()
        return runCatching { fetch(url).also { file.writeText(it) } }
            .getOrElse { e -> if (file.exists()) file.readText() else throw e }
    }

    fun parse(json: String): List<Book> {
        val array = JSONArray(json)
        return (0 until array.length()).mapNotNull { i ->
            val o = array.getJSONObject(i)
            val slug = o.optString("slug").ifEmpty { return@mapNotNull null }
            Book(
                slug = slug,
                title = o.optString("title").trim(),
                author = o.optString("author").trim(),
                kind = o.optString("kind"),
                epoch = o.optString("epoch"),
                genre = o.optString("genre"),
                // The catalogue's thumb paths are stale (404); collections give working /media/cache/ thumbs.
                thumb = o.optString("simple_thumb").takeIf { "/media/cache/" in it }
                    ?: absolute(o.optString("cover")),
                color = o.optString("cover_color").takeIf { it.startsWith("#") },
            )
        }
    }

    private fun absolute(path: String): String? = when {
        path.isBlank() -> null
        path.startsWith("http") -> path
        else -> "https://wolnelektury.pl/media/" + path.removePrefix("/")
    }

    /** Books of [kind] whose author or title holds every word of [query] (any case, with or without Polish letters). */
    fun filter(all: List<Book>, query: String, kind: Kind = Kind.ALL): List<Book> {
        val q = fold(query).trim()
        val words = q.split(' ').filter { it.isNotBlank() }
        val found = all.filter { b ->
            (kind.api == null || b.kind.split(',').any { it.trim() == kind.api }) && words.all { it in b.key }
        }
        if (words.isEmpty()) return found
        // Best first: the title itself, a title starting with it, whole words in the title, whole
        // words anywhere; "pan" also matching "pani" / "państwa" comes last.
        fun wholeWords(text: String) = text.split(Regex("[^\\p{L}\\p{N}]+")).toSet()
        return found.sortedBy { b ->
            val title = fold(b.title).trim()
            val titleWords = wholeWords(title)
            when {
                title == q -> 0
                title.startsWith(q) -> 1
                words.all { it in titleWords } -> 2
                words.all { it in wholeWords(b.key) } -> 3
                else -> 4
            }
        }
    }

    /** Blocking: the book's EPUB. */
    fun download(slug: String): ByteArray {
        val request = Request.Builder().url("https://wolnelektury.pl/media/book/epub/$slug.epub").build()
        return client.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("Wolne Lektury: HTTP ${r.code}")
            r.body!!.bytes()
        }
    }

    private fun fetch(url: String): String = client.newCall(Request.Builder().url(url).build()).execute().use { r ->
        if (!r.isSuccessful) throw java.io.IOException("Wolne Lektury: HTTP ${r.code}")
        r.body!!.string()
    }

    fun fold(s: String): String =
        Normalizer.normalize(s.lowercase().replace('ł', 'l'), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
}
