package pl.caraudio.lektor.books

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import pl.caraudio.lektor.Settings
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The phone's own text-to-speech (Google / Samsung, Polish) as a reading voice: a backup for words
 * Piper says oddly. Each sentence is synthesized to a WAV file and handed over as samples, so it plays
 * through the same live stream as Piper. Must not be created on the main thread (it waits for the engine).
 */
class SystemVoice(context: Context, private val language: String = BookLanguage.POLISH) : ReadingVoice {

    /** Includes the chosen engine voice and pace: each has its own timing (and timing file). */
    override val name: String = key(language)

    private val dir = File(context.cacheDir, "system_tts").apply { mkdirs() }
    private val pending = ConcurrentHashMap<String, CountDownLatch>()
    private val failed = ConcurrentHashMap.newKeySet<String>()
    private val tts: TextToSpeech
    private var counter = 0

    override val sampleRate: Int

    init {
        val english = language == BookLanguage.ENGLISH
        val locale = if (english) Locale.US else Locale("pl", "PL")
        // The phone's default engine; when it cannot start or has no voice for the language
        // (Samsung's on the S23, 2026-12-29), Google's engine if the phone has it.
        tts = open(context, null, locale) ?: open(context, GOOGLE_ENGINE, locale)
            ?: throw IOException(if (english) "Systemowy lektor nie ma angielskiego głosu" else "Systemowy lektor nie ma polskiego głosu")
        // The voice picked in settings is a Polish one: an English book keeps the engine's English voice.
        applyChoice(tts, if (english) englishVoice(tts) else Settings.systemVoiceName, Settings.systemVoiceRate)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) = Unit
            override fun onDone(utteranceId: String) {
                pending.remove(utteranceId)?.countDown()
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String) {
                failed += utteranceId
                pending.remove(utteranceId)?.countDown()
            }

            override fun onError(utteranceId: String, errorCode: Int) {
                failed += utteranceId
                pending.remove(utteranceId)?.countDown()
            }
        })
        // The engine decides the format: learn it from a short probe.
        sampleRate = synthesize(if (english) "Good morning." else "Dzień dobry.").first.takeIf { it > 0 }
            ?: run { tts.shutdown(); throw IOException("Systemowy lektor nie mówi") }
    }

    /** A started engine ([engine] null = the phone's default) speaking [locale], or null. */
    private fun open(context: Context, engine: String?, locale: Locale): TextToSpeech? {
        val ready = CountDownLatch(1)
        var status = TextToSpeech.ERROR
        val listener = TextToSpeech.OnInitListener { s ->
            status = s
            ready.countDown()
        }
        val t = if (engine == null) TextToSpeech(context.applicationContext, listener)
            else TextToSpeech(context.applicationContext, listener, engine)
        if (!ready.await(10, TimeUnit.SECONDS) || status != TextToSpeech.SUCCESS) {
            t.shutdown()
            return null
        }
        val lang = t.setLanguage(locale)
        if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) {
            t.shutdown()
            return null
        }
        return t
    }

    override fun asSynth(): Synth = object : Synth {
        override val sampleRate: Int get() = this@SystemVoice.sampleRate
        override fun generate(text: String, threads: Int): FloatArray {
            val (rate, samples) = synthesize(text)
            return if (rate == sampleRate || rate == 0) samples else resample(samples, rate, sampleRate)
        }
    }

    /** One utterance to a WAV file, then its samples (mono floats) and their sample rate. */
    @Synchronized
    private fun synthesize(text: String): Pair<Int, FloatArray> {
        val id = "s${counter++}"
        val file = File(dir, "$id.wav")
        val done = CountDownLatch(1)
        pending[id] = done
        try {
            if (tts.synthesizeToFile(text, null, file, id) != TextToSpeech.SUCCESS) throw IOException("TTS refused the text")
            if (!done.await(60, TimeUnit.SECONDS)) throw IOException("TTS timed out")
            if (failed.remove(id)) return 0 to FloatArray(0)
            return readWav(file.readBytes())
        } finally {
            pending.remove(id)
            file.delete()
        }
    }

    override fun close() {
        tts.stop()
        tts.shutdown()
        dir.listFiles()?.forEach { it.delete() }
    }

    companion object {
        const val ID = "system"
        private const val GOOGLE_ENGINE = "com.google.android.tts"

        /** Name of the system reader as now chosen in Settings (voice + pace). */
        // Google's engine voices (the names stay the same across versions).
        private val MALE_ENGLISH = listOf("en-us-x-iom-local", "en-us-x-iol-local", "en-us-x-tpd-local", "en-gb-x-gbd-local", "en-gb-x-rjs-local")
        private val FEMALE_ENGLISH = listOf("en-us-x-sfg-local", "en-us-x-tpc-local", "en-us-x-iog-local", "en-gb-x-gba-local")
        private val FEMALE_POLISH = setOf("pl-pl-x-oda-local", "pl-pl-x-zfg-local", "pl-pl-x-afb-local", "pl-pl-x-oda-network", "pl-pl-x-zfg-network", "pl-pl-x-afb-network")

        /** An English book keeps the reader the user picked male or female: Gosia or a female system voice -> female. */
        fun wantsMale(): Boolean = when (Settings.bookVoice) {
            "pl_PL-gosia-medium", "pl_PL-zenski_wg_glos-medium", "pl_PL-justyna_wg_glos-medium" -> false
            ID -> Settings.systemVoiceName !in FEMALE_POLISH
            else -> true
        }

        /** Name of an installed English voice of the wanted kind, or null for the engine's own choice. */
        private fun englishVoice(tts: TextToSpeech): String? {
            val installed = runCatching { tts.voices?.filter { !it.isNetworkConnectionRequired }?.map { it.name }?.toSet() }.getOrNull().orEmpty()
            return (if (wantsMale()) MALE_ENGLISH else FEMALE_ENGLISH).firstOrNull { it in installed }
        }

        fun key(language: String = BookLanguage.POLISH): String {
            if (language == BookLanguage.ENGLISH) return "$ID-en-${if (wantsMale()) "m" else "f"}-${Math.round(Settings.systemVoiceRate * 100)}"
            val voice = Settings.systemVoiceName?.replace(Regex("[^A-Za-z0-9]"), "_") ?: "default"
            return "$ID-$voice-${Math.round(Settings.systemVoiceRate * 100)}"
        }

        fun applyChoice(tts: TextToSpeech, voiceName: String?, rate: Float) {
            voiceName?.let { n -> runCatching { tts.voices?.firstOrNull { it.name == n } }.getOrNull()?.let { tts.voice = it } }
            tts.setSpeechRate(rate)
        }

        /** PCM WAV (16-bit or float, any channels) -> mono floats and the sample rate. */
        fun readWav(bytes: ByteArray): Pair<Int, FloatArray> {
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            if (bytes.size < 12 || String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF") throw IOException("Not a WAV file")
            var pos = 12
            var format = 1
            var channels = 1
            var rate = 22050
            var bits = 16
            while (pos + 8 <= bytes.size) {
                val id = String(bytes, pos, 4, Charsets.US_ASCII)
                val size = b.getInt(pos + 4)
                val body = pos + 8
                if (id == "fmt ") {
                    format = b.getShort(body).toInt() and 0xFFFF
                    channels = b.getShort(body + 2).toInt().coerceAtLeast(1)
                    rate = b.getInt(body + 4)
                    bits = b.getShort(body + 14).toInt()
                } else if (id == "data") {
                    // Some engines leave the size at 0 or too big: take what is there.
                    val end = if (size <= 0 || body + size > bytes.size) bytes.size else body + size
                    return rate to samples(b, body, end, format, channels, bits)
                }
                pos = body + size + (size and 1)
                if (size < 0) break
            }
            throw IOException("WAV without data")
        }

        private fun samples(b: ByteBuffer, start: Int, end: Int, format: Int, channels: Int, bits: Int): FloatArray {
            val frameBytes = channels * bits / 8
            val frames = (end - start) / frameBytes
            return FloatArray(frames) { f ->
                var sum = 0f
                for (c in 0 until channels) {
                    val at = start + f * frameBytes + c * bits / 8
                    sum += when {
                        format == 3 && bits == 32 -> b.getFloat(at)
                        bits == 16 -> b.getShort(at) / 32768f
                        bits == 8 -> ((b.get(at).toInt() and 0xFF) - 128) / 128f
                        else -> 0f
                    }
                }
                sum / channels
            }
        }

        /** Linear resampling; only for an engine that changes its rate mid-way (rare). */
        fun resample(samples: FloatArray, from: Int, to: Int): FloatArray {
            if (samples.isEmpty() || from == to) return samples
            val out = FloatArray((samples.size.toLong() * to / from).toInt())
            for (i in out.indices) {
                val src = i.toDouble() * from / to
                val j = src.toInt().coerceAtMost(samples.size - 1)
                val k = (j + 1).coerceAtMost(samples.size - 1)
                val t = (src - j).toFloat()
                out[i] = samples[j] * (1 - t) + samples[k] * t
            }
            return out
        }
    }
}
