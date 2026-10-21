package pl.caraudio.lektor

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Polish text-to-speech rendered into a WAV file. The file is then played by ExoPlayer,
 * so AI replies go through the normal media channel (car speakers, Now Playing shows the text).
 */
class Speech(context: Context) {
    private val ready = CompletableDeferred<Boolean>()
    private val tts = TextToSpeech(context.applicationContext) { status ->
        ready.complete(status == TextToSpeech.SUCCESS)
    }

    /** Returns false when no TTS engine / Polish voice is available. */
    suspend fun toFile(text: String, file: File): Boolean {
        if (!ready.await()) return false
        val lang = tts.setLanguage(Locale("pl", "PL"))
        if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) return false

        return suspendCancellableCoroutine { cont ->
            val id = UUID.randomUUID().toString()
            val finished = AtomicBoolean(false)
            fun finish(ok: Boolean) {
                if (finished.compareAndSet(false, true)) cont.resume(ok)
            }
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    if (utteranceId == id) finish(true)
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    if (utteranceId == id) finish(false)
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    if (utteranceId == id) finish(false)
                }
            })
            if (tts.synthesizeToFile(text, Bundle(), file, id) != TextToSpeech.SUCCESS) finish(false)
        }
    }

    fun shutdown() {
        tts.shutdown()
    }
}
