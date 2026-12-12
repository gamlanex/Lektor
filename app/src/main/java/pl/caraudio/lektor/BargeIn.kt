package pl.caraudio.lektor

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Experiment: notices the driver starting to talk while an AI answer is read out, so the answer can
 * be cut off. Mic with the platform echo canceller; the loudest echo of the answer's first half second sets a fixed
 * threshold, and a clearly louder, sustained sound counts as speech.
 *
 * Levels are logged to diag.log so the thresholds can be tuned on a real phone / car.
 */
class BargeIn(private val onSpeech: () -> Unit) {

    @Volatile
    private var running = false
    private var thread: Thread? = null

    val isRunning: Boolean get() = running

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "barge-in").apply { start() }
    }

    /** Stops and waits until the mic is released (so the recognizer can take it right after). */
    fun stop() {
        running = false
        val t = thread ?: return
        thread = null
        if (t != Thread.currentThread()) runCatching { t.join(700) }
    }

    @SuppressLint("MissingPermission")
    private fun loop() {
        val minBuffer = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                max(minBuffer, RATE),
            )
        } catch (e: Exception) {
            Diag.log("Barge-in: no mic (${e.message})")
            running = false
            return
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            Diag.log("Barge-in: mic not initialized")
            record.release()
            running = false
            return
        }
        val aec = if (AcousticEchoCanceler.isAvailable()) {
            runCatching { AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true } }.getOrNull()
        } else null
        val ns = if (NoiseSuppressor.isAvailable()) {
            runCatching { NoiseSuppressor.create(record.audioSessionId)?.apply { enabled = true } }.getOrNull()
        } else null

        val frame = ShortArray(RATE / 50) // 20 ms
        var frames = 0
        var baseline = 0.0
        var loud = 0
        var peak = 0.0
        var maxLoud = 0
        var lastLog = System.currentTimeMillis()
        try {
            record.startRecording()
            Diag.log("Barge-in: on (echo canceller ${if (aec != null) "yes" else "no"})")
            while (running) {
                val n = record.read(frame, 0, frame.size)
                if (n <= 0) continue
                var sum = 0.0
                for (i in 0 until n) sum += frame[i].toDouble() * frame[i]
                val rms = sqrt(sum / n)
                frames++
                peak = max(peak, rms)

                // First moments of the answer: learn how loud its echo is.
                if (frames <= WARMUP_FRAMES) {
                    baseline = max(baseline, rms)
                    continue
                }
                // Fixed for the whole answer: adapting it let the driver's own voice raise it out of reach
                // (first test: voice peaks 2500-4900 never beat a threshold that had climbed with them).
                val threshold = (baseline * RATIO).coerceIn(MIN_LEVEL, MAX_LEVEL)
                if (rms > threshold) {
                    loud++
                    maxLoud = max(maxLoud, loud)
                } else {
                    loud = max(0, loud - 1)
                }

                val now = System.currentTimeMillis()
                if (now - lastLog > 2_000) {
                    Diag.log("Barge-in: level peak=${peak.toInt()} echo=${baseline.toInt()} threshold=${threshold.toInt()} loud=$maxLoud/$TRIGGER_FRAMES")
                    peak = 0.0
                    maxLoud = 0
                    lastLog = now
                }
                if (loud >= TRIGGER_FRAMES) {
                    Diag.log("Barge-in: speech (rms=${rms.toInt()}, echo=${baseline.toInt()})")
                    running = false
                    onSpeech()
                }
            }
        } catch (e: Exception) {
            Diag.log("Barge-in: failed (${e.message})")
        } finally {
            runCatching { record.stop() }
            record.release()
            aec?.release()
            ns?.release()
            running = false
        }
    }

    private companion object {
        const val RATE = 16_000
        const val WARMUP_FRAMES = 25 // 0.5 s
        const val TRIGGER_FRAMES = 8 // ~0.16 s of speech (net); 6 let background talk in
        const val RATIO = 2.0 // ~6 dB above the loudest echo at the start
        // Test 3: a loud start once set 2464, out of reach of normal speech (~1000-1900).
        const val MAX_LEVEL = 2000.0
        const val MIN_LEVEL = 1200.0 // 900 let background talk in; test 2: echo peaks ~300-800, voice ~1500-1900
    }
}
