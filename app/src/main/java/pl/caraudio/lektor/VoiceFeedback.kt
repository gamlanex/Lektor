package pl.caraudio.lektor

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * What the driver hears and feels during a voice turn, so nobody presses the button five times:
 * - sounds (through the car speakers too): rising "ding" = listening, falling "dong" = heard it,
 *   short "tick" = busy, ignored;
 * - phone: a short vibration, and a heads-up notification with the phase (also on the lock screen).
 */
object VoiceFeedback {
    private const val CHANNEL = "voice_phase"
    private const val NOTIFICATION_ID = 3
    private const val RATE = 22_050

    private val audio = Executors.newSingleThreadExecutor()

    /** LISTEN: listening now; HEARD: got the words; BUSY: press ignored; END: the dialog is over. */
    enum class Sound { LISTEN, HEARD, BUSY, END }

    fun play(sound: Sound) {
        audio.execute {
            when (sound) {
                Sound.LISTEN -> tones(listOf(880.0 to 110, 1320.0 to 170))
                Sound.HEARD -> tones(listOf(990.0 to 110, 660.0 to 170))
                Sound.BUSY -> tones(listOf(1500.0 to 45))
                Sound.END -> tones(listOf(660.0 to 120, 440.0 to 200))
            }
        }
    }

    /** Short sine tones with soft edges, as one media-usage clip (goes to the car like the audiobook). */
    private fun tones(parts: List<Pair<Double, Int>>) {
        val samples = parts.flatMap { (freq, ms) ->
            val n = RATE * ms / 1000
            val fade = min(n / 4, RATE / 200)
            (0 until n).map { i ->
                val edge = min(1.0, min(i, n - 1 - i).toDouble() / fade)
                (sin(2 * PI * freq * i / RATE) * edge * 0.6 * Short.MAX_VALUE).toInt().toShort()
            }
        }.toShortArray()
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .build()
        runCatching {
            track.write(samples, 0, samples.size)
            track.play()
            Thread.sleep(samples.size * 1000L / RATE + 60)
        }
        track.release()
    }

    /** One short buzz when listening starts, two when the words were heard. */
    fun vibrate(context: Context, twice: Boolean) {
        val vibrator = context.getSystemService(Vibrator::class.java) ?: return
        if (!vibrator.hasVibrator()) return
        val effect = if (twice) {
            VibrationEffect.createWaveform(longArrayOf(0, 40, 80, 40), -1)
        } else {
            VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE)
        }
        vibrator.vibrate(effect)
    }

    /**
     * Heads-up notification "Słucham… / Myślę… / Odpowiadam" while a turn runs; [title] null removes it.
     * It pops up once, later phases only change its text.
     */
    fun showPhase(context: Context, title: String?, text: String?) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (title == null) {
            manager.cancel(NOTIFICATION_ID)
            return
        }
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Rozmowa z Lektorem", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Pokazuje, czy Lektor słucha, myśli czy odpowiada"
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            }
        )
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(false)
            .setContentIntent(open)
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }
}
