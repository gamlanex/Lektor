package pl.caraudio.lektor.books

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import pl.caraudio.lektor.Entry
import java.io.File
import java.util.UUID

/** A chapter of an own book: its title and the index of its first sentence (in the whole book). */
data class OwnChapter(val title: String, val firstSentence: Int)

/** Everything needed to read an own book aloud. */
class OwnBookData(val id: String, val sentences: List<Sentence>, val chapters: List<OwnChapter>)

/**
 * "Moje książki": books imported from the phone's storage (EPUB/TXT), read aloud by Piper.
 * Each book is stored as already split sentences (no re-parsing at play time):
 *   files/own_books/<id>/meta.json       title, author, chapters (first sentence of each)
 *   files/own_books/<id>/sentences.txt   one sentence per line, flag digit first (see Sentence.flag)
 *   files/own_books/<id>/durations.bin   bytes of audio per sentence once generated (see BookTimeline)
 * As an [Entry] (id "own:<id>", uri "lektorbook://<id>") a book plays and keeps its place like any other.
 */
object OwnBooks {
    const val ID_PREFIX = "own:"

    private lateinit var root: File
    private lateinit var appContext: Context
    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries

    @Synchronized
    fun init(context: Context) {
        if (::root.isInitialized) return
        appContext = context.applicationContext
        root = File(context.filesDir, "own_books").apply { mkdirs() }
        _entries.value = root.listFiles()?.filter { File(it, "meta.json").exists() }
            ?.mapNotNull { runCatching { entryOf(it.name, JSONObject(File(it, "meta.json").readText())) }.getOrNull() }
            ?.sortedByDescending { it.second }?.map { it.first }.orEmpty()
    }

    fun isOwn(id: String) = id.startsWith(ID_PREFIX)

    fun find(id: String): Entry? = if (isOwn(id)) _entries.value.find { it.id == id } else null

    fun bookId(entryId: String) = entryId.removePrefix(ID_PREFIX)

    fun dir(bookId: String) = File(root, bookId)

    /** Reads the picked file, splits it into sentences and stores it. Slow for big books: call off the main thread. */
    fun import(context: Context, uri: Uri): Entry {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: uri.lastPathSegment ?: "książka"
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw BookParser.UnsupportedBook("Nie mogę otworzyć pliku")
        return add(name, bytes)
    }

    /** Text PDFs only: a scan (pictures of pages) has no text to read. */
    private fun parsePdf(fileName: String, bytes: ByteArray): LocalBook {
        val tmp = File(appContext.cacheDir, "import.pdf")
        try {
            tmp.writeBytes(bytes)
            val pages = PdfExtractor.pages(tmp)
            if (PdfText.isScan(pages)) {
                throw BookParser.UnsupportedBook(
                    "Ten PDF nie zawiera tekstu – to skan albo same obrazy stron. Lektor czyta tylko PDF-y z tekstem " +
                        "(takie, w których da się zaznaczyć i skopiować zdanie).",
                )
            }
            return BookParser.parseTxt(PdfText.toPlainText(pages), fileName.substringBeforeLast('.'))
        } finally {
            tmp.delete()
        }
    }

    private fun isPdf(fileName: String, bytes: ByteArray) =
        fileName.endsWith(".pdf", ignoreCase = true) || (bytes.size > 4 && String(bytes, 0, 4, Charsets.ISO_8859_1) == "%PDF")

    fun add(fileName: String, bytes: ByteArray): Entry =
        add(fileName, if (isPdf(fileName, bytes)) parsePdf(fileName, bytes) else BookParser.parse(fileName, bytes))

    /** Stores a book already split into chapters (not from one file). */
    @Synchronized
    fun add(fileName: String, book: LocalBook): Entry {
        val id = UUID.randomUUID().toString().take(8)
        val dir = dir(id).apply { mkdirs() }
        val chapters = JSONArray()
        val lines = StringBuilder()
        var count = 0
        for (chapter in book.chapters) {
            val sentences = Sentences.split(chapter.text)
            if (sentences.isEmpty()) continue
            chapters.put(JSONObject().put("title", chapter.title).put("first", count))
            for (s in sentences) {
                lines.append(s.flag()).append('|').append(s.text).append('\n')
                count++
            }
        }
        if (count == 0) {
            dir.deleteRecursively()
            throw BookParser.UnsupportedBook("W tym pliku nie ma tekstu do czytania")
        }
        File(dir, "sentences.txt").writeText(lines.toString())
        val meta = JSONObject()
            .put("title", book.title)
            .put("author", book.author)
            .put("file", fileName)
            .put("added", System.currentTimeMillis())
            .put("sentences", count)
            .put("chars", book.chapters.sumOf { it.text.length })
            .put("chapters", chapters)
        File(dir, "meta.json").writeText(meta.toString())
        val entry = entryOf(id, meta).first
        _entries.value = listOf(entry) + _entries.value
        return entry
    }

    @Synchronized
    fun remove(entryId: String) {
        val bookId = bookId(entryId)
        BookAudio.forget(bookId)
        dir(bookId).deleteRecursively()
        _entries.value = _entries.value.filterNot { it.id == entryId }
    }

    /** Chapters and character count, for the list ("12 rozdziałów"). */
    fun info(entryId: String): Pair<Int, Int>? = runCatching {
        val meta = JSONObject(File(dir(bookId(entryId)), "meta.json").readText())
        meta.getJSONArray("chapters").length() to meta.optInt("chars")
    }.getOrNull()

    /** Bookmarks of a book: sentence indexes, in order. */
    fun bookmarks(bookId: String): List<Int> = runCatching {
        File(dir(bookId), "bookmarks.txt").readLines().mapNotNull { it.trim().toIntOrNull() }.distinct().sorted()
    }.getOrDefault(emptyList())

    fun saveBookmarks(bookId: String, sentences: List<Int>) {
        runCatching { File(dir(bookId), "bookmarks.txt").writeText(sentences.distinct().sorted().joinToString("\n")) }
    }

    fun load(bookId: String): OwnBookData {
        val dir = dir(bookId)
        val sentences = File(dir, "sentences.txt").readLines().filter { it.length > 2 }
            .map { Sentence.fromLine(it) }
        val meta = JSONObject(File(dir, "meta.json").readText())
        val array = meta.getJSONArray("chapters")
        val chapters = (0 until array.length()).map { i ->
            array.getJSONObject(i).let { OwnChapter(it.getString("title"), it.getInt("first")) }
        }
        // The sentence before each chapter gets the long pause.
        val ends = chapters.map { it.firstSentence - 1 }.toSet()
        return OwnBookData(bookId, sentences.mapIndexed { i, s -> if (i in ends) s.copy(chapterEnd = true) else s }, chapters)
    }

    private fun entryOf(id: String, meta: JSONObject): Pair<Entry, Long> {
        val author = meta.optString("author")
        val subtitle = listOf(author.takeIf { it.isNotBlank() }, "czyta Piper").filterNotNull().joinToString(" · ")
        return Entry(
            id = ID_PREFIX + id,
            title = meta.optString("title").ifBlank { meta.optString("file") },
            subtitle = subtitle,
            uri = "${PiperDataSource.SCHEME}://$id",
        ) to meta.optLong("added")
    }
}
