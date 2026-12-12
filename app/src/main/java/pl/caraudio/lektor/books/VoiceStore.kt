package pl.caraudio.lektor.books

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit

/**
 * The Piper voice is not in the app (110 MB): it is downloaded once, on first use, from the
 * sherpa-onnx releases on GitHub (k2-fsa/sherpa-onnx, tag tts-models) into files/piper/<voice>.
 */
object VoiceStore {

    sealed class State {
        data object Missing : State()
        data class Downloading(val fraction: Float) : State()
        data object Ready : State()
        data class Failed(val message: String) : State()
    }

    const val VOICE = PiperVoice.DEFAULT_VOICE
    const val SIZE_MB = 110
    private const val URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-$VOICE.tar.bz2"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<State>(State.Missing)
    val state: StateFlow<State> = _state

    fun dir(context: Context) = File(context.filesDir, "piper/$VOICE")

    fun refresh(context: Context) {
        if (_state.value is State.Downloading) return
        _state.value = if (PiperVoice.isInstalled(dir(context))) State.Ready else State.Missing
    }

    fun download(context: Context) {
        if (_state.value is State.Downloading || _state.value is State.Ready) return
        val app = context.applicationContext
        _state.value = State.Downloading(0f)
        scope.launch {
            val target = dir(app)
            val tmp = File(app.filesDir, "piper/.download").apply { deleteRecursively(); mkdirs() }
            try {
                val client = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
                client.newCall(Request.Builder().url(URL).build()).execute().use { response ->
                    if (!response.isSuccessful) throw Exception("HTTP ${response.code}")
                    val body = response.body ?: throw Exception("Pusta odpowiedź")
                    val total = body.contentLength().takeIf { it > 0 } ?: (SIZE_MB * 1_000_000L)
                    val counting = Counting(body.byteStream()) { read ->
                        _state.value = State.Downloading((read.toFloat() / total).coerceIn(0f, 0.99f))
                    }
                    TarArchiveInputStream(BZip2CompressorInputStream(counting.buffered())).use { tar ->
                        while (true) {
                            val entry = tar.nextEntry ?: break
                            // "vits-piper-pl_PL-bass-high/espeak-ng-data/..." -> "espeak-ng-data/..."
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
                _state.value = State.Ready
            } catch (e: Exception) {
                tmp.deleteRecursively()
                _state.value = State.Failed(e.message ?: e.toString())
            }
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
