package pl.caraudio.lektor.books

import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File

/**
 * One Piper voice on the phone (sherpa-onnx 1.13.x: 2.x dropped the built-in espeak phonemizer
 * that Polish Piper voices need). [dir] holds <name>.onnx, tokens.txt and espeak-ng-data/.
 *
 * Thread count is fixed per engine instance, so a change (burst after a start or jump, then back to
 * the cool setting) reloads the model: ~0.6 s for pl_PL-bass-high, done rarely.
 */
class PiperVoice(private val dir: File, private val rate: Float = 1f) : ReadingVoice {

    private var tts: OfflineTts? = null
    private var threads = 0

    override val name: String get() = key(dir.name, rate)

    override fun asSynth(): Synth = object : Synth {
        override val sampleRate: Int get() = this@PiperVoice.sampleRate
        override fun generate(text: String, threads: Int) = this@PiperVoice.generate(text, threads, rate)
        override val pauseScale: Float get() = 1f / rate
    }

    @get:Synchronized
    override val sampleRate: Int
        get() = engine(threads.takeIf { it > 0 } ?: NORMAL_THREADS).sampleRate()

    /** Float samples (-1..1) for [text]; empty for text the voice cannot say. */
    @Synchronized
    fun generate(text: String, threads: Int, speed: Float = 1f): FloatArray =
        engine(threads).generate(text, 0, speed).samples

    private fun engine(wanted: Int): OfflineTts {
        tts?.let { if (wanted == threads) return it }
        tts?.release()
        val model = dir.listFiles()?.firstOrNull { it.name.endsWith(".onnx") }
            ?: throw IllegalStateException("No Piper model in $dir")
        val created = OfflineTts(
            null,
            OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = model.absolutePath,
                        tokens = File(dir, "tokens.txt").absolutePath,
                        dataDir = File(dir, "espeak-ng-data").absolutePath,
                    ),
                    numThreads = wanted,
                    debug = false,
                    provider = "cpu",
                ),
            ),
        )
        tts = created
        threads = wanted
        return created
    }

    @Synchronized
    override fun close() {
        tts?.release()
        tts = null
        threads = 0
    }

    companion object {
        /** Measured on the S26 Ultra with bass-high: 2 threads = 2.1x real time without warming up. */
        const val NORMAL_THREADS = 2

        /** 8 threads = 4.7x real time, but the phone warms up: only to fill the buffer quickly. */
        const val BURST_THREADS = 8

        /** Voice chosen by the user (test 2026-12-12): darkman sounded foreign, bass-high best. */
        const val DEFAULT_VOICE = "pl_PL-bass-high"

        /** Timings differ per pace, so each pace has its own name (and durations file); 1 keeps the old one. */
        fun key(id: String, rate: Float): String = if (rate == 1f) id else "$id-r${Math.round(rate * 100)}"

        fun isInstalled(dir: File) =
            dir.listFiles()?.any { it.name.endsWith(".onnx") } == true && File(dir, "tokens.txt").exists() &&
                File(dir, "espeak-ng-data").isDirectory
    }
}
