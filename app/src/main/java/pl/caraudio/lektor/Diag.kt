package pl.caraudio.lektor

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Small persistent log of what the car sends (buttons, controller packages), for checking a real
 * car afterwards: logcat on the phone rotates within minutes, this file survives the drive.
 * Read with: adb shell run-as pl.caraudio.lektor cat files/diag.log
 */
object Diag {
    private const val TAG = "Lektor"
    private const val MAX_BYTES = 64L * 1024

    private var file: File? = null

    fun init(context: Context) {
        file = File(context.filesDir, "diag.log")
    }

    @Synchronized
    fun log(message: String) {
        // runCatching: plain unit tests have no android.util.Log.
        runCatching { Log.i(TAG, message) }
        val f = file ?: return
        runCatching {
            // Keep only the newer half once the file grows too big.
            if (f.length() > MAX_BYTES) f.writeText(f.readText().takeLast((MAX_BYTES / 2).toInt()))
            val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.ROOT).format(Date())
            f.appendText("$time $message\n")
        }
    }
}
