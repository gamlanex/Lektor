package pl.caraudio.lektor.books

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import pl.caraudio.lektor.Offline
import pl.caraudio.lektor.Settings
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Google Cloud Text-to-Speech (Chirp 3 HD, Polish) for own books, from the user's private project.
 * Every sentence is fetched once and kept in files/tts_cache/<voice key>/ as 16-bit PCM, so seeking,
 * re-listening and the car never pay twice. Characters sent are counted per month and stop short of
 * the free allowance; on Wi-Fi a whole book is fetched in the background ([download]).
 */
object GoogleTts {
    private const val TAG = "Lektor"
    const val ID = "google"
    const val SAMPLE_RATE = 24_000

    /** Picked by the user after listening to the demo (2026-12-12). */
    val VOICES = listOf("Algieba", "Charon", "Enceladus", "Puck", "Despina")
    val FEMALE = setOf("Despina")

    /** Free monthly allowance of Chirp 3 HD is 1 M characters; stop a bit before it. */
    const val MONTHLY_LIMIT = 950_000

    /** After a failed request (no signal) the network is left alone for a while. */
    private const val BACKOFF_MS = 30_000L

    private lateinit var appContext: Context
    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    private val inFlight = ConcurrentHashMap<String, Any>()

    @Volatile
    private var failedAt = 0L
    @Volatile
    private var rateUnsupported = false
    private var cert: String? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    val hasKey: Boolean get() = Settings.googleTtsKey.isNotBlank()

    /** Name of the reader as now chosen (voice + pace): its cache folder and timing file ("-p": read by paragraphs). */
    fun key(voice: String = Settings.googleVoice, rate: Float = Settings.googleRate, lang: String = BookLanguage.POLISH) =
        "$ID-$voice-${Math.round(rate * 100)}-p" + if (lang == BookLanguage.ENGLISH) "-en" else ""

    /** Recordings made sentence by sentence (before 2026-12-13) are not used any more. */
    private fun dropOldCache() {
        File(appContext.filesDir, "tts_cache").listFiles()?.filter { it.isDirectory && !it.name.endsWith("-p") }
            ?.forEach { it.deleteRecursively() }
    }

    private fun cacheDir(key: String) = File(appContext.filesDir, "tts_cache/$key")

    private fun fileFor(key: String, text: String): File {
        val hash = MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(cacheDir(key), "$hash.pcm")
    }

    fun isCached(key: String, text: String) = fileFor(key, text).exists()

    /** Cached samples of [text], or null. */
    fun cached(key: String, text: String): FloatArray? {
        val f = fileFor(key, text)
        if (!f.exists()) return null
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(b.remaining() / 2) { b.short / 32768f }
    }

    // --- monthly allowance -------------------------------------------------------------------

    private fun month() = SimpleDateFormat("yyyy-MM", Locale.US).format(Date())

    /** Characters sent to Google this month. */
    fun usedThisMonth(): Int {
        val (m, n) = Settings.googleCharsMonth.split(":").let { (it.getOrNull(0) ?: "") to (it.getOrNull(1)?.toIntOrNull() ?: 0) }
        return if (m == month()) n else 0
    }

    @Synchronized
    private fun addUsed(chars: Int) {
        Settings.googleCharsMonth = "${month()}:${usedThisMonth() + chars}"
    }

    fun withinLimit(chars: Int) = usedThisMonth() + chars <= MONTHLY_LIMIT

    // --- fetching ----------------------------------------------------------------------------

    /**
     * Samples of [text] in the reader [key] (from the cache, or fetched and cached), or null when Google
     * cannot be asked now (no key, over the allowance, no signal) - the caller reads it another way.
     */
    fun samples(key: String, voice: String, rate: Float, text: String, lang: String = BookLanguage.POLISH): FloatArray? {
        cached(key, text)?.let { return it }
        if (!hasKey || !withinLimit(text.length)) return null
        if (System.currentTimeMillis() - failedAt < BACKOFF_MS) return null
        // The player and the book download may want the same sentence: fetch (and pay) once.
        val lock = inFlight.getOrPut(fileFor(key, text).name) { Any() }
        synchronized(lock) {
            try {
                cached(key, text)?.let { return it }
                val pcm = fetch(voice, rate, text, lang = lang)
                val f = fileFor(key, text)
                f.parentFile?.mkdirs()
                val tmp = File(f.path + ".tmp")
                tmp.writeBytes(pcm)
                tmp.renameTo(f)
                addUsed(text.length)
                val b = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
                return FloatArray(b.remaining() / 2) { b.short / 32768f }
            } catch (e: QuotaOrKeyException) {
                Log.w(TAG, "Google TTS refused: ${e.message}")
                failedAt = System.currentTimeMillis()
                return null
            } catch (e: IOException) {
                Log.w(TAG, "Google TTS failed: ${e.message}")
                failedAt = System.currentTimeMillis()
                return null
            } finally {
                inFlight.remove(fileFor(key, text).name)
            }
        }
    }

    class QuotaOrKeyException(message: String) : IOException(message)

    /** One request: 16-bit mono PCM at [SAMPLE_RATE] (the WAV header is dropped). */
    private fun fetch(voice: String, rate: Float, text: String, apiKey: String = Settings.googleTtsKey, lang: String = BookLanguage.POLISH): ByteArray {
        val code = if (lang == BookLanguage.ENGLISH) "en-US" else "pl-PL"
        val body = JSONObject().apply {
            put("input", JSONObject().put("text", text))
            put("voice", JSONObject().put("languageCode", code).put("name", "$code-Chirp3-HD-$voice"))
            put("audioConfig", JSONObject().apply {
                put("audioEncoding", "LINEAR16")
                put("sampleRateHertz", SAMPLE_RATE)
                if (rate != 1.0f && !rateUnsupported) put("speakingRate", rate.toDouble())
            })
        }
        val request = Request.Builder()
            .url("https://texttospeech.googleapis.com/v1/text:synthesize")
            .header("X-Goog-Api-Key", apiKey)
            // The key is restricted to this app: Google checks these two.
            .header("X-Android-Package", appContext.packageName)
            .apply { signingCert()?.let { header("X-Android-Cert", it) } }
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            val text2 = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                // A voice that does not take a pace: once more without it, and never again.
                if (response.code == 400 && text2.contains("speaking", ignoreCase = true) && !rateUnsupported && rate != 1.0f) {
                    rateUnsupported = true
                    return fetch(voice, rate, text, apiKey, lang)
                }
                val msg = runCatching { JSONObject(text2).getJSONObject("error").getString("message") }.getOrDefault(text2.take(200))
                if (response.code == 403 || response.code == 429 || response.code == 401) throw QuotaOrKeyException("HTTP ${response.code}: $msg")
                throw IOException("HTTP ${response.code}: $msg")
            }
            val audio = JSONObject(text2).getString("audioContent")
            val wav = Base64.decode(audio, Base64.DEFAULT)
            val (sr, samples) = SystemVoice.readWav(wav)
            val fixed = if (sr == SAMPLE_RATE) samples else SystemVoice.resample(samples, sr, SAMPLE_RATE)
            val out = ByteBuffer.allocate(fixed.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            fixed.forEach { out.putShort((it.coerceIn(-1f, 1f) * 32767).toInt().toShort()) }
            return out.array()
        }
    }

    /**
     * A short sample for Settings, with a key not saved yet. Returns 16-bit PCM at [SAMPLE_RATE], or
     * throws with Google's message (wrong key, API not enabled...).
     */
    fun preview(apiKey: String, voice: String, rate: Float): ByteArray {
        val text = PREVIEW_TEXT
        val f = fileFor(key(voice, rate), text)
        if (f.exists()) return f.readBytes()
        val pcm = fetch(voice, rate, text, apiKey.trim())
        f.parentFile?.mkdirs()
        f.writeBytes(pcm)
        addUsed(text.length)
        return pcm
    }

    const val PREVIEW_TEXT = "Pociąg zatrzymał się na małej stacji w środku lasu. Konduktor Grzegorz Brzęczyszczykiewicz wyszedł na peron."

    /** SHA-1 of the app's signing certificate, as Google wants it for an Android-restricted key. */
    @Suppress("DEPRECATION")
    private fun signingCert(): String? = cert ?: runCatching {
        val pm = appContext.packageManager
        val signature = if (Build.VERSION.SDK_INT >= 28) {
            pm.getPackageInfo(appContext.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                .signingInfo?.apkContentsSigners?.firstOrNull()
        } else {
            pm.getPackageInfo(appContext.packageName, PackageManager.GET_SIGNATURES).signatures?.firstOrNull()
        } ?: return@runCatching null
        MessageDigest.getInstance("SHA-1").digest(signature.toByteArray()).joinToString("") { "%02X".format(it) }
    }.getOrNull().also { cert = it }

    // --- whole books -------------------------------------------------------------------------

    /** Book id -> share of its text ready in the current Google voice (0..1). */
    private val _ready = MutableStateFlow<Map<String, Float>>(emptyMap())
    val ready: StateFlow<Map<String, Float>> = _ready

    /** Books being fetched now. */
    private val _downloading = MutableStateFlow<Set<String>>(emptySet())
    val downloading: StateFlow<Set<String>> = _downloading

    private val worker = Executors.newSingleThreadExecutor()
    private val cancel = ConcurrentHashMap<String, AtomicBoolean>()

    /** Recounts how much of [bookId] is ready (for the card); call off the main thread. */
    fun refreshReady(bookId: String) {
        val data = runCatching { OwnBooks.load(bookId) }.getOrNull() ?: return
        val key = key(lang = BookLanguage.of(bookId))
        val total = data.sentences.size.coerceAtLeast(1)
        val done = Paragraphs.groups(data.sentences).filter { isCached(key, Paragraphs.text(data.sentences, it)) }.sumOf { it.count() }
        _ready.update { it + (bookId to done.toFloat() / total) }
    }

    /** Recounts every own book (after start or a change of the Google voice); off the main thread. */
    fun refreshAll() {
        if (!::appContext.isInitialized) return
        dropOldCache()
        OwnBooks.entries.value.forEach { refreshReady(OwnBooks.bookId(it.id)) }
    }

    private fun groupFiles(data: OwnBookData, key: String) =
        Paragraphs.groups(data.sentences).map { fileFor(key, Paragraphs.text(data.sentences, it)) }

    /** Bytes the recordings of [bookId] take in the current voice. */
    fun sizeBytes(bookId: String): Long {
        val data = runCatching { OwnBooks.load(bookId) }.getOrNull() ?: return 0
        return groupFiles(data, key(lang = BookLanguage.of(bookId))).distinct().sumOf { it.length() }
    }

    /**
     * Fetches the whole of [bookId] in the background. [wifiOnly]: stops when the phone leaves Wi-Fi
     * (the automatic download; "Pobierz całą" from the card goes on over mobile data too).
     */
    fun download(bookId: String, wifiOnly: Boolean) {
        if (!hasKey || bookId in _downloading.value) return
        val stop = AtomicBoolean(false)
        cancel[bookId] = stop
        _downloading.update { it + bookId }
        worker.execute {
            try {
                val data = OwnBooks.load(bookId)
                val voice = Settings.googleVoice
                val rate = Settings.googleRate
                val lang = BookLanguage.of(bookId)
                val key = key(voice, rate, lang)
                val total = data.sentences.size.coerceAtLeast(1)
                var done = 0
                for ((n, group) in Paragraphs.groups(data.sentences).withIndex()) {
                    if (stop.get() || key != key(lang = lang)) break
                    if (wifiOnly && Offline.onMeteredNetwork(appContext)) break
                    val text = Paragraphs.text(data.sentences, group)
                    if (!isCached(key, text)) {
                        if (samples(key, voice, rate, text, lang) == null) break
                    }
                    done += group.count()
                    if (n % 5 == 0 || done == total) _ready.update { it + (bookId to done.toFloat() / total) }
                }
                Log.i(TAG, "Google TTS book $bookId: $done/$total ready")
            } catch (e: Exception) {
                Log.w(TAG, "Google TTS book $bookId download failed", e)
            } finally {
                cancel.remove(bookId)
                _downloading.update { it - bookId }
                refreshReady(bookId)
            }
        }
    }

    fun stop(bookId: String) {
        cancel[bookId]?.set(true)
    }

    /** Removes the recordings of [bookId] in the current voice (another book with the same sentence loses it too - rare). */
    fun delete(bookId: String) {
        stop(bookId)
        val data = runCatching { OwnBooks.load(bookId) }.getOrNull() ?: return
        groupFiles(data, key(lang = BookLanguage.of(bookId))).forEach { it.delete() }
        _ready.update { it + (bookId to 0f) }
    }
}

/**
 * The "Google" reader: Chirp 3 HD sentences (cached), and where Google cannot be asked (no signal,
 * allowance used up) the phone's own voice reads that sentence instead of silence.
 */
class GoogleVoice(private val context: Context, private val language: String = BookLanguage.POLISH) : ReadingVoice {
    private val voice = Settings.googleVoice
    private val rate = Settings.googleRate
    override val name: String = GoogleTts.key(voice, rate, language)
    override val sampleRate: Int = GoogleTts.SAMPLE_RATE
    private var fallback: SystemVoice? = null

    @Synchronized
    private fun fallback(): Synth? = (fallback ?: runCatching { SystemVoice(context, language) }.getOrNull()?.also { fallback = it })?.asSynth()

    // The paragraph read last, already cut into its sentences (the next ones come from it).
    private var lastGroup: IntRange? = null
    private var lastSentences: List<Sentence>? = null
    private var lastPieces: List<FloatArray> = emptyList()

    override fun asSynth(): Synth = object : ContextSynth {
        override val sampleRate: Int get() = GoogleTts.SAMPLE_RATE

        override fun generateAt(sentences: List<Sentence>, i: Int, threads: Int): Piece {
            val group = Paragraphs.groupOf(sentences, i)
            val s = sentences[i]
            val pause = when {
                i < group.last -> 0 // Google's own pause between sentences is kept
                s.paragraphEnd -> SpeechStream.PARAGRAPH_PAUSE_MS
                else -> SpeechStream.SENTENCE_PAUSE_MS
            }
            synchronized(this@GoogleVoice) {
                if (lastGroup == group && lastSentences === sentences) return Piece(lastPieces[i - group.first], pause)
            }
            val text = Paragraphs.text(sentences, group)
            val whole = fetchOrWait(text)
            if (whole == null) {
                // No Google now: the backup voice reads this sentence alone, with a normal pause.
                return Piece(backup(s.text, threads), if (s.paragraphEnd) SpeechStream.PARAGRAPH_PAUSE_MS else SpeechStream.SENTENCE_PAUSE_MS)
            }
            val pieces = Paragraphs.split(whole, group.map { sentences[it].text.length }, GoogleTts.SAMPLE_RATE)
            synchronized(this@GoogleVoice) {
                lastGroup = group
                lastSentences = sentences
                lastPieces = pieces
            }
            return Piece(pieces[i - group.first], pause)
        }

        override fun generate(text: String, threads: Int): FloatArray = fetchOrWait(text) ?: backup(text, threads)
    }

    /** Google's audio for [text], waiting out a short gap in signal while enough is made ahead; null = read it otherwise. */
    private fun fetchOrWait(text: String): FloatArray? {
        while (true) {
            GoogleTts.samples(name, voice, rate, text, language)?.let { return it }
            if (!GoogleTts.hasKey || !GoogleTts.withinLimit(text.length)) break
            // No signal (a tunnel): wait while enough is made ahead; the backup voice reads only
            // when the made part is running out, so it does not fill the whole reserve.
            val ahead = BookAudio.bufferAheadMs() ?: break
            if (ahead < WAIT_WHILE_AHEAD_MS) break
            try {
                Thread.sleep(3_000)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw java.io.InterruptedIOException("Google voice wait cancelled")
            }
        }
        return null
    }

    private fun backup(text: String, threads: Int): FloatArray {
        val f = fallback() ?: throw IOException("Brak zasięgu i głosu zapasowego")
        val s = f.generate(text, threads)
        return if (f.sampleRate == GoogleTts.SAMPLE_RATE) s else SystemVoice.resample(s, f.sampleRate, GoogleTts.SAMPLE_RATE)
    }

    override fun close() {
        fallback?.close()
        fallback = null
    }

    private companion object {
        const val WAIT_WHILE_AHEAD_MS = 60_000L
    }
}
