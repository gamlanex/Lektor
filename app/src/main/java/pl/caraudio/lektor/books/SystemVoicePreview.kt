package pl.caraudio.lektor.books

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * For Settings: the Polish voices of the phone's TTS engine that work offline, and a short sample
 * of each (Android does not say which one is male, so the user listens). Create off the main thread.
 */
class SystemVoicePreview(context: Context) : AutoCloseable {
    private val ready = CountDownLatch(1)
    private var ok = false
    private val tts = TextToSpeech(context.applicationContext) { status ->
        ok = status == TextToSpeech.SUCCESS
        ready.countDown()
    }

    /** Engine voice names, offline and installed only, in a stable order. */
    fun polishVoices(): List<String> {
        if (!ready.await(10, TimeUnit.SECONDS) || !ok) return emptyList()
        return runCatching {
            tts.voices.orEmpty()
                .filter { v ->
                    v.locale.language == "pl" && !v.isNetworkConnectionRequired &&
                        TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in v.features
                }
                .map { it.name }
                .sorted()
        }.getOrDefault(emptyList())
    }

    fun say(voiceName: String?, rate: Float) {
        if (!ok) return
        tts.language = Locale("pl", "PL")
        SystemVoice.applyChoice(tts, voiceName, rate)
        tts.speak(SAMPLE, TextToSpeech.QUEUE_FLUSH, null, "preview")
    }

    override fun close() {
        tts.stop()
        tts.shutdown()
    }

    companion object {
        private const val SAMPLE = "Pociąg zatrzymał się na małej stacji w środku lasu. Tak brzmi ten lektor."
    }
}
