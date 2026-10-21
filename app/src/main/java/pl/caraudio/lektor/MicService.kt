package pl.caraudio.lektor

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Foreground service of type "microphone", alive only while recording.
 * Android grants mic access to background apps only through such a service,
 * and whether Android Auto lets us start it is exactly what the prototype tests.
 */
class MicService : Service() {

    companion object {
        private const val CHANNEL = "mic"
        private const val NOTIFICATION_ID = 2

        /** True while the service is in the foreground: a conversation keeps it up between questions. */
        @Volatile
        var running = false
            private set

        @Volatile
        private var status = ""
        @Volatile
        private var started: CountDownLatch? = null

        /** Starts the service and waits for it to enter foreground. Must not be called on the main thread. */
        fun startAndWait(context: Context): String {
            val latch = CountDownLatch(1)
            started = latch
            status = "brak odpowiedzi"
            try {
                ContextCompat.startForegroundService(context, Intent(context, MicService::class.java))
            } catch (e: Exception) {
                return "odmowa startu (${e.javaClass.simpleName})"
            }
            latch.await(2, TimeUnit.SECONDS)
            return status
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MicService::class.java))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.mic_channel), NotificationManager.IMPORTANCE_LOW)
            )
            val notification = NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_mic)
                .setContentTitle(getString(R.string.mic_notification))
                .setOngoing(true)
                .build()
            // With location allowed, the same service also lets the car read where we are (for the chat).
            val withLocation = Where.granted(this)
            val type = when {
                Build.VERSION.SDK_INT < Build.VERSION_CODES.R -> 0
                withLocation -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            try {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
            } catch (e: SecurityException) {
                // Location not allowed from here after all: the microphone alone is what matters.
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            }
            if (withLocation) Thread { Where.refresh(applicationContext) }.start()
            running = true
            status = "OK"
        } catch (e: Exception) {
            status = "odmowa (${e.javaClass.simpleName})"
            stopSelf()
        }
        started?.countDown()
        return START_NOT_STICKY
    }
}
