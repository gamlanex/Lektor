package pl.caraudio.lektor.books

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import pl.caraudio.lektor.Settings
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit

/**
 * Piper voices for own books. None ships with the app (60-110 MB each): a voice is downloaded once,
 * when first chosen, from the sherpa-onnx releases on GitHub (k2-fsa/sherpa-onnx, tag tts-models)
 * into files/piper/<voice>. The chosen one is [Settings.bookVoice].
 */
object VoiceStore {

    sealed class State {
        data object Missing : State()
        data class Downloading(val fraction: Float) : State()
        data object Ready : State()
        data class Failed(val message: String) : State()
    }

    data class Voice(val id: String, val label: String, val spoken: String, val sizeMb: Int)

    /** Who reads own books now, for "czyta …" under the title (stored subtitles say "czyta Piper"). */
    fun readerLabel(language: String = BookLanguage.POLISH): String = when (current.id) {
        GoogleTts.ID -> "czyta Google (${pl.caraudio.lektor.Settings.googleVoice})"
        SystemVoice.ID -> if (language == BookLanguage.ENGLISH) "czyta głos telefonu (angielski)" else "czyta głos systemowy"
        else -> if (language != BookLanguage.ENGLISH) "czyta Piper"
            else if (isReady(englishPiper().id)) "czyta Piper (angielski)" else "czyta głos telefonu (angielski)"
    }

    /**
     * Piper voices for English books (the Polish ones cannot read English). Not in the picker: an
     * English book with a Piper voice chosen offers the one of the same kind. Open
     * licences: Joe CC0, LJSpeech public domain.
     */
    val ENGLISH_PIPER = listOf(
        Voice("en_US-joe-medium", "Angielski męski (Joe)", "angielski męski", 64),
        Voice("en_US-ljspeech-high", "Angielski kobiecy (Linda)", "angielski kobiecy", 110),
    )

    /** The English Piper voice of the kind the user picked (male for Bass, female for Gosia). */
    fun englishPiper(): Voice = if (SystemVoice.wantsMale()) ENGLISH_PIPER[0] else ENGLISH_PIPER[1]

    /** A Piper voice is chosen and this English book is read by the phone's voice until the English one is downloaded. */
    fun needsEnglishPiper(language: String): Boolean =
        language == BookLanguage.ENGLISH && current.id != SystemVoice.ID && current.id != GoogleTts.ID && !isReady(englishPiper().id)

    /** Picked by the user after listening (2026-12-12); darkman was rejected (foreign accent). */
    val VOICES = listOf(
        Voice("pl_PL-bass-high", "Męski (Bass)", "męski", 110),
        Voice("pl_PL-gosia-medium", "Kobiecy (Gosia)", "kobiecy", 64),
        // Newer Polish voices by WitoldG (MIT, ~10 h of speech each), to compare by ear (2026-12-21).
        Voice("pl_PL-meski_wg_glos-medium", "Męski WG", "męski WG", 64),
        Voice("pl_PL-zenski_wg_glos-medium", "Kobiecy WG", "kobiecy WG", 64),
        Voice("pl_PL-jarvis_wg_glos-medium", "Męski (Jarvis)", "Jarvis", 64),
        Voice("pl_PL-justyna_wg_glos-medium", "Kobiecy (Justyna)", "Justyna", 64),
        // The phone's own TTS (nothing to download): a backup for words Piper says oddly.
        Voice(SystemVoice.ID, "Systemowy (Android)", "systemowy", 0),
        // Google Cloud Chirp 3 HD from the user's private project: ready once its key is entered.
        Voice(GoogleTts.ID, "Google (chmura)", "Google", 0),
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _states = MutableStateFlow<Map<String, State>>(emptyMap())
    val states: StateFlow<Map<String, State>> = _states

    fun voice(id: String) = VOICES.find { it.id == id } ?: ENGLISH_PIPER.find { it.id == id } ?: VOICES.first()

    /** The voice books are read with now. */
    val current: Voice get() = voice(Settings.bookVoice)

    fun dir(context: Context, id: String = current.id) = File(context.filesDir, "piper/$id")

    fun state(id: String): State = _states.value[id] ?: State.Missing

    fun isReady(id: String = current.id) = state(id) is State.Ready

    private fun set(id: String, state: State) = _states.update { it + (id to state) }

    fun refresh(context: Context) {
        (VOICES + ENGLISH_PIPER).forEach { v ->
            if (state(v.id) !is State.Downloading) {
                val ready = when (v.id) {
                    SystemVoice.ID -> true
                    GoogleTts.ID -> Settings.googleTtsKey.isNotBlank()
                    else -> PiperVoice.isInstalled(dir(context, v.id))
                }
                set(v.id, if (ready) State.Ready else State.Missing)
            }
        }
    }

    fun download(context: Context, id: String = current.id) {
        val s = state(id)
        if (s is State.Downloading || s is State.Ready || id == SystemVoice.ID || id == GoogleTts.ID) return
        val app = context.applicationContext
        val voice = voice(id)
        set(id, State.Downloading(0f))
        scope.launch {
            val target = dir(app, id)
            val tmp = File(app.filesDir, "piper/.download-$id").apply { deleteRecursively(); mkdirs() }
            try {
                val url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-$id.tar.bz2"
                val client = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
                client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    // pl_PL-bass-high left the GitHub release (found 2026-12-29); the same files
                    // stay on Hugging Face, one by one.
                    if (response.code == 404) {
                        fromHuggingFace(client, id, tmp, File(app.filesDir, "piper"))
                        return@use
                    }
                    if (!response.isSuccessful) throw Exception("HTTP ${response.code}")
                    val body = response.body ?: throw Exception("Pusta odpowiedź")
                    val total = body.contentLength().takeIf { it > 0 } ?: (voice.sizeMb * 1_000_000L)
                    val counting = Counting(body.byteStream()) { read ->
                        set(id, State.Downloading((read.toFloat() / total).coerceIn(0f, 0.99f)))
                    }
                    TarArchiveInputStream(BZip2CompressorInputStream(counting.buffered())).use { tar ->
                        while (true) {
                            val entry = tar.nextEntry ?: break
                            // "vits-piper-pl_PL-gosia-medium/espeak-ng-data/..." -> "espeak-ng-data/..."
                            val name = entry.name.substringAfter('/', "")
                            if (name.isEmpty() || name.contains("..")) continue
                            val out = File(tmp, name)
                            if (entry.isDirectory) {
                                out.mkdirs()
                            } else {
                                out.parentFile?.mkdirs()
                                out.outputStream().use { tar.copyTo(it) }
                            }
                        }
                    }
                }
                if (!PiperVoice.isInstalled(tmp)) throw Exception("Niepełny plik głosu")
                target.deleteRecursively()
                target.parentFile?.mkdirs()
                if (!tmp.renameTo(target)) throw Exception("Nie mogę zapisać głosu")
                set(id, State.Ready)
            } catch (e: Exception) {
                tmp.deleteRecursively()
                set(id, State.Failed(e.message ?: e.toString()))
            }
        }
    }

    /**
     * The voice's files from the sherpa-onnx copy on Hugging Face (model, tokens, espeak-ng-data).
     * espeak-ng-data (~350 small files, slow one by one) is the same for every voice: copied from a
     * voice already on the phone when there is one.
     */
    private fun fromHuggingFace(client: OkHttpClient, id: String, tmp: File, voicesDir: File) {
        val localEspeak = voicesDir.listFiles()
            ?.filter { !it.name.startsWith(".") && PiperVoice.isInstalled(it) }
            ?.firstNotNullOfOrNull { File(it, "espeak-ng-data").takeIf { d -> d.isDirectory } }
        localEspeak?.copyRecursively(File(tmp, "espeak-ng-data"), overwrite = true)
        val repo = "csukuangfj2/vits-piper-$id"
        val listing = client.newCall(Request.Builder().url("https://huggingface.co/api/models/$repo?blobs=true").build()).execute().use { r ->
            if (!r.isSuccessful) throw Exception("Głosu nie ma już do pobrania (HTTP ${r.code})")
            r.body?.string() ?: throw Exception("Pusta odpowiedź")
        }
        val siblings = org.json.JSONObject(listing).getJSONArray("siblings")
        val files = (0 until siblings.length()).map { siblings.getJSONObject(it) }
            .map { it.getString("rfilename") to it.optLong("size", 0) }
            .filter { (name, _) -> !name.startsWith(".") && name != "MODEL_CARD" && !name.contains("..") }
            .filter { (name, _) -> localEspeak == null || !name.startsWith("espeak-ng-data/") }
        val total = files.sumOf { it.second }.coerceAtLeast(1)
        var done = 0L
        for ((name, size) in files) {
            val out = File(tmp, name).apply { parentFile?.mkdirs() }
            client.newCall(Request.Builder().url("https://huggingface.co/$repo/resolve/main/$name").build()).execute().use { r ->
                if (!r.isSuccessful) throw Exception("HTTP ${r.code}")
                val base = done
                val counting = Counting(r.body?.byteStream() ?: throw Exception("Pusta odpowiedź")) { read ->
                    set(id, State.Downloading(((base + read).toFloat() / total).coerceIn(0f, 0.99f)))
                }
                out.outputStream().use { counting.copyTo(it) }
            }
            done += size
            set(id, State.Downloading((done.toFloat() / total).coerceIn(0f, 0.99f)))
        }
    }

    private class Counting(input: InputStream, private val onProgress: (Long) -> Unit) : FilterInputStream(input) {
        private var count = 0L
        private var reported = 0L

        override fun read(): Int = super.read().also { if (it >= 0) add(1) }

        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) add(it.toLong()) }

        private fun add(n: Long) {
            count += n
            if (count - reported > 512 * 1024) {
                reported = count
                onProgress(count)
            }
        }
    }
}
