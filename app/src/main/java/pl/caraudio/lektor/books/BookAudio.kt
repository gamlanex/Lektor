package pl.caraudio.lektor.books

import android.content.Context
import android.util.Log
import pl.caraudio.lektor.Settings
import java.io.File

/**
 * Live reading of own books for the player: one loaded voice, and per book its sentences, timeline
 * and the current [SpeechStream]. A read inside what the current stream made (or is about to make)
 * reuses it; a jump elsewhere starts a new stream at the sentence for that place.
 */
object BookAudio {
    private const val TAG = "Lektor"

    /** A read up to this far past what the stream made waits for it instead of starting anew. */
    private const val REUSE_AHEAD_MS = 20_000L

    /** Generation runs at most this far ahead of what the player asked for (the player is throttled too). */
    private const val STREAM_AHEAD_MS = 30_000L
    private const val GOOGLE_AHEAD_MS = 20 * 60_000L

    private lateinit var appContext: Context
    private var voice: ReadingVoice? = null

    /** Position (ms) of the own book now playing, published by PlaybackService; -1 = unknown. */
    @Volatile
    var playheadMs: Long = -1
    @Volatile
    var playheadBook: String? = null

    private class Session(val data: OwnBookData, val timeline: BookTimeline, val durations: File) {
        var stream: SpeechStream? = null
        var base = 0L
    }

    private val sessions = LinkedHashMap<String, Session>()

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** Language of the book being read: an English book is read by a voice that speaks English. */
    @Volatile private var language = BookLanguage.POLISH

    private fun use(bookId: String) {
        language = BookLanguage.of(bookId)
    }

    @Synchronized
    private fun voice(): ReadingVoice {
        val wanted = VoiceStore.current.id
        val key = wantedKey()
        voice?.let { if (it.name == key) return it }
        // Another voice was chosen: its timing differs, so the timelines start over too.
        release()
        if (wanted == SystemVoice.ID) return SystemVoice(appContext, language).also { voice = it }
        if (wanted == GoogleTts.ID) return GoogleVoice(appContext, language).also { voice = it }
        // The Polish Piper voices cannot read English: the English Piper voice of the same kind once
        // downloaded, until then the phone's English voice.
        if (language == BookLanguage.ENGLISH) {
            val en = VoiceStore.dir(appContext, VoiceStore.englishPiper().id)
            return (if (PiperVoice.isInstalled(en)) PiperVoice(en, Settings.piperRate) else SystemVoice(appContext, language)).also { voice = it }
        }
        val dir = VoiceStore.dir(appContext, wanted)
        if (!PiperVoice.isInstalled(dir)) throw java.io.IOException("Głos lektora nie jest pobrany")
        return PiperVoice(dir, Settings.piperRate).also { voice = it }
    }

    // The stream being read now, for [bufferAheadMs] (read without the lock: a stream's own
    // generating thread asks, while streamFor may hold the lock waiting for that thread).
    @Volatile private var active: SpeechStream? = null
    @Volatile private var activeBase = 0L
    @Volatile private var activeBytesPerSecond = 1L

    /** How much audio is made ahead of what is playing, or null when no stream is being read. */
    fun bufferAheadMs(): Long? {
        val s = active?.takeUnless { it.isClosed } ?: return null
        val playhead = playheadMs.takeIf { it >= 0 } ?: return null
        return (activeBase + s.progress.first) * 1000 / activeBytesPerSecond - playhead
    }

    /** Name of the reader as now chosen in Settings (voice and its options). */
    fun wantedKey(lang: String = language): String = when (val wanted = VoiceStore.current.id) {
        SystemVoice.ID -> SystemVoice.key(lang)
        GoogleTts.ID -> GoogleTts.key(lang = lang)
        else -> if (lang != BookLanguage.ENGLISH) PiperVoice.key(wanted, Settings.piperRate) else VoiceStore.englishPiper().id.let { en ->
            if (PiperVoice.isInstalled(VoiceStore.dir(appContext, en))) PiperVoice.key(en, Settings.piperRate) else SystemVoice.key(lang)
        }
    }

    @Synchronized
    fun sampleRate(bookId: String): Int {
        use(bookId)
        return voice().sampleRate
    }

    @Synchronized
    private fun session(bookId: String): Session = use(bookId).let { voice() }.let { sessions.getOrPut(bookId) {
        // One book at a time: an earlier one lets go of its stream and cache file.
        sessions.values.forEach { it.close() }
        sessions.clear()
        val data = OwnBooks.load(bookId)
        val v = voice()
        // Each voice speaks at its own pace: real sentence lengths are kept per voice.
        val durations = File(OwnBooks.dir(bookId), "durations-${v.name}.bin")
        Session(data, BookTimeline.load(data, durations, v.sampleRate * 2L), durations)
    } }

    private fun Session.close() {
        stream?.close()
        stream = null
        timeline.saveIfNeeded(durations, force = true)
    }

    /** Whole book's length in bytes as known now (estimate for the parts not generated yet). */
    fun totalBytes(bookId: String): Long = session(bookId).timeline.totalBytes()

    /** Stream serving byte [position] of the book, and the book byte where that stream starts. */
    @Synchronized
    fun streamFor(bookId: String, position: Long): Pair<SpeechStream, Long> {
        val s = session(bookId)
        val current = s.stream?.takeUnless { it.isClosed }
        val bytesPerSecond = voice().sampleRate * 2L
        if (current != null && position >= s.base) {
            val (made, done) = current.progress
            if (position - s.base <= made + REUSE_AHEAD_MS * bytesPerSecond / 1000 || done) return current to s.base
        }
        // Forgotten first: a close cut short must not leave a dead stream to be handed out again.
        s.stream = null
        current?.close()
        val index = s.timeline.sentenceAt(position)
        s.timeline.pinBefore(index) // the stream's place on the timeline must not drift while it plays
        val base = s.timeline.startByte(index)
        Log.i(TAG, "Own book $bookId: reading from sentence $index of ${s.timeline.size} (${base / bytesPerSecond}s)")
        val google = voice is GoogleVoice
        // Google on Wi-Fi: the whole book is fetched in the background (and kept).
        if (google && !pl.caraudio.lektor.Offline.onMeteredNetwork(appContext)) GoogleTts.download(bookId, wifiOnly = true)
        val stream = SpeechStream(
            voice().asSynth(),
            s.data.sentences,
            index,
            File(appContext.cacheDir, "own_book_$bookId.pcm"),
            // Google over mobile data: a chapter's worth ahead, so a tunnel does not stop the book.
            aheadMs = if (google) GOOGLE_AHEAD_MS else STREAM_AHEAD_MS,
            onSentence = { i, bytes ->
                s.timeline.record(i, bytes)
                s.timeline.saveIfNeeded(s.durations)
            },
        )
        s.stream = stream
        s.base = base
        active = stream
        activeBase = base
        activeBytesPerSecond = bytesPerSecond
        return stream to base
    }

    /** A book's text and timeline in the current voice, for the reader (position <-> sentence). */
    class ReaderView(val data: OwnBookData, private val timeline: BookTimeline, private val bytesPerSecond: Long) {
        fun sentenceAtMs(ms: Long): Int = timeline.sentenceAt(ms.coerceAtLeast(0) * bytesPerSecond / 1000)
        fun startMs(index: Int): Long = timeline.startByte(index) * 1000 / bytesPerSecond
    }

    /**
     * For the reader: the live timeline of the book being read aloud, or for another book one loaded just
     * to look at (the stream of the book playing is left alone). Off the main thread.
     */
    @Synchronized
    fun readerView(bookId: String): ReaderView {
        sessions[bookId]?.let { val r = voice().sampleRate * 2L; return ReaderView(it.data, it.timeline, r) }
        val lang = BookLanguage.of(bookId)
        // Another book playing in another language keeps its voice: this one is only looked at.
        if (lang != language && sessions.isNotEmpty()) {
            val r = voice().sampleRate * 2L
            val data = OwnBooks.load(bookId)
            return ReaderView(data, BookTimeline.load(data, File(OwnBooks.dir(bookId), "durations-${wantedKey(lang)}.bin"), r), r)
        }
        use(bookId)
        val v = voice()
        val bytesPerSecond = v.sampleRate * 2L
        sessions[bookId]?.let { return ReaderView(it.data, it.timeline, bytesPerSecond) }
        val data = OwnBooks.load(bookId)
        return ReaderView(data, BookTimeline.load(data, File(OwnBooks.dir(bookId), "durations-${v.name}.bin"), bytesPerSecond), bytesPerSecond)
    }

    /** Chapter of the sentence at [positionMs] (for "Rozdział 3" on screen). */
    fun chapterAt(bookId: String, positionMs: Long): OwnChapter? = runCatching {
        val s = session(bookId)
        val index = s.timeline.sentenceAt(positionMs * voice().sampleRate * 2L / 1000)
        s.data.chapters.lastOrNull { it.firstSentence <= index }
    }.getOrNull()

    /** Sentence playing at [positionMs] with the current voice (to keep the place when the voice changes). */
    fun sentenceAtMs(bookId: String, positionMs: Long): Int {
        val s = session(bookId)
        return s.timeline.sentenceAt(positionMs * voice().sampleRate * 2L / 1000)
    }

    /** Where sentence [index] starts with the current voice. */
    fun startMsOfSentence(bookId: String, index: Int): Long {
        val s = session(bookId)
        return s.timeline.startByte(index) * 1000 / (voice().sampleRate * 2L)
    }

    /** Start (ms) of each chapter on the book's timeline. */
    fun chapterStartsMs(bookId: String): List<Pair<OwnChapter, Long>> {
        val s = session(bookId)
        val bytesPerSecond = voice().sampleRate * 2L
        return s.data.chapters.map { it to s.timeline.startByte(it.firstSentence) * 1000 / bytesPerSecond }
    }

    @Synchronized
    fun forget(bookId: String) {
        sessions.remove(bookId)?.let {
            it.stream?.close()
            it.stream = null
        }
    }

    /** Playback stopped for good (service ends): free the stream; the voice stays until then. */
    @Synchronized
    fun release() {
        sessions.values.forEach { it.close() }
        sessions.clear()
        active = null
        voice?.close()
        voice = null
    }
}
