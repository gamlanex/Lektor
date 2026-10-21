package pl.caraudio.lektor

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Outcome of one test recording, shown as a row in "Wyniki" so it can be read on the car screen. */
data class MicReport(
    val file: File?,
    val peakPercent: Int,
    val device: String,
    val fgs: String,
    val error: String?,
) {
    fun toEntry(): Entry {
        val time = SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date())
        val verdict = when {
            error != null -> "BŁĄD"
            peakPercent < 1 -> "CISZA – mikrofon zablokowany?"
            else -> "poziom $peakPercent%"
        }
        val details = buildString {
            append(device).append(" · FGS mikrofonu: ").append(fgs)
            if (error != null) append(" · ").append(error)
        }
        return Entry(
            id = "rec:${System.currentTimeMillis()}",
            title = "Nagranie $time – $verdict",
            subtitle = details,
            uri = file?.let { Uri.fromFile(it).toString() } ?: "",
        )
    }
}

/** Records a few seconds of 16 kHz mono PCM into a WAV file (format later usable for speech-to-text). */
object MicRecorder {
    private const val SAMPLE_RATE = 16_000

    /** Blocking; call from a background thread. */
    @SuppressLint("MissingPermission")
    fun record(context: Context, seconds: Int = 5): MicReport {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            return MicReport(null, 0, "-", "-", "brak uprawnienia – otwórz Lektora na telefonie")
        }

        val fgs = MicService.startAndWait(context)
        var recorder: AudioRecord? = null
        try {
            val minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                max(minBuffer, SAMPLE_RATE),
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                return MicReport(null, 0, "-", fgs, "AudioRecord się nie zainicjował")
            }

            val pcm = ByteArrayOutputStream()
            val buffer = ShortArray(1024)
            val total = SAMPLE_RATE * seconds
            var read = 0
            var peak = 0

            recorder.startRecording()
            val device = describe(recorder.routedDevice)
            while (read < total) {
                val n = recorder.read(buffer, 0, min(buffer.size, total - read))
                if (n <= 0) break
                for (i in 0 until n) {
                    val sample = buffer[i].toInt()
                    peak = max(peak, abs(sample))
                    pcm.write(sample and 0xff)
                    pcm.write((sample shr 8) and 0xff)
                }
                read += n
            }
            recorder.stop()

            val file = File(context.cacheDir, "talk_${System.currentTimeMillis()}.wav")
            writeWav(file, pcm.toByteArray())
            return MicReport(file, min(100, peak * 100 / Short.MAX_VALUE), device, fgs, null)
        } catch (e: Exception) {
            return MicReport(null, 0, "-", fgs, "${e.javaClass.simpleName}: ${e.message}")
        } finally {
            recorder?.release()
            MicService.stop(context)
        }
    }

    private fun describe(device: AudioDeviceInfo?): String {
        if (device == null) return "mikrofon: nieznany"
        val kind = when (device.type) {
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> "telefon"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth"
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "słuchawki"
            else -> "typ ${device.type}"
        }
        return "mikrofon: $kind (${device.productName})"
    }

    private fun writeWav(file: File, pcm: ByteArray) {
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + pcm.size)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)                 // PCM chunk size
            putShort(1.toShort())      // PCM format
            putShort(1.toShort())      // mono
            putInt(SAMPLE_RATE)
            putInt(SAMPLE_RATE * 2)    // byte rate
            putShort(2.toShort())      // block align
            putShort(16.toShort())     // bits per sample
            put("data".toByteArray())
            putInt(pcm.size)
        }
        FileOutputStream(file).use {
            it.write(header.array())
            it.write(pcm)
        }
    }
}
