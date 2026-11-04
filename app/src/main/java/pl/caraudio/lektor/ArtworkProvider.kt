package pl.caraudio.lektor

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.content.ContextCompat
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Serves cover images to Android Auto as content:// URIs (the car does not reliably load
 * http artwork). Remote thumbnails are downloaded once into the cache; app icons for the
 * voice tiles are rendered from vector drawables. Read-only, images from known hosts only.
 */
class ArtworkProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "pl.caraudio.lektor.art"

        private val ALLOWED_HOSTS = setOf("i.ytimg.com", "yt3.ggpht.com", "wolnelektury.pl", "i9.ytimg.com")

        /** content:// URI for a remote image; null when there is none. */
        fun forUrl(url: String?): Uri? {
            if (url.isNullOrBlank()) return null
            return Uri.Builder().scheme("content").authority(AUTHORITY)
                .appendPath("remote").appendPath(hash(url))
                .appendQueryParameter("u", url)
                .build()
        }

        /** content:// URI for a vector drawable rendered as a tile icon. */
        fun forIcon(name: String): Uri =
            Uri.Builder().scheme("content").authority(AUTHORITY).appendPath("icon").appendPath(name).build()

        private fun hash(s: String): String =
            MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
    }

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = if (uri.pathSegments.firstOrNull() == "icon") "image/png" else "image/jpeg"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val dir = File(context!!.cacheDir, "art").apply { mkdirs() }
        val file = when (uri.pathSegments.firstOrNull()) {
            "remote" -> remote(uri, dir)
            "icon" -> icon(uri.lastPathSegment.orEmpty(), dir)
            else -> null
        } ?: throw FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun remote(uri: Uri, dir: File): File? {
        val url = uri.getQueryParameter("u") ?: return null
        if (Uri.parse(url).host !in ALLOWED_HOSTS) return null
        val file = File(dir, hash(url) + ".jpg")
        if (file.length() > 0) return file
        return runCatching {
            http.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) return null
                val tmp = File(dir, file.name + ".tmp")
                tmp.outputStream().use { out -> response.body!!.byteStream().copyTo(out) }
                tmp.renameTo(file)
            }
            file
        }.getOrNull()
    }

    /** The three chat phases: listening (green), thinking (orange), answering (blue). */
    private val phases = listOf(
        Triple("listen", R.drawable.ic_mic, "#4ADE80"),
        Triple("think", R.drawable.ic_think, "#FFB547"),
        Triple("speak", R.drawable.ic_speak, "#7FA8FF"),
    )
    private val phaseLabels = mapOf("listen" to "Słucham", "think" to "Myślę", "speak" to "Odpowiadam")

    /** "tile_listen_on" etc.: one big Czat tile, lit in its color or dimmed. */
    private fun phaseTile(phase: String, on: Boolean, file: File): File? {
        val (_, res, color) = phases.find { it.first == phase } ?: return null
        val size = 256
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Color.parseColor(color)
        Canvas(bitmap).apply {
            drawColor(if (on) Color.argb(110, Color.red(c), Color.green(c), Color.blue(c)) else Color.parseColor("#1A2236"))
            val drawable = ContextCompat.getDrawable(context!!, res) ?: return null
            drawable.setTint(if (on) c else Color.parseColor("#4A5570"))
            drawable.setBounds(size / 4, size / 4, size * 3 / 4, size * 3 / 4)
            drawable.draw(this)
        }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    /**
     * "cover_listen" etc.: cover of the player screen - three circles, the active phase lit, labels below.
     * Wide (16:9) like the cover box on Android Auto's player screen, so nothing is cut off.
     */
    private fun phaseCover(active: String, file: File): File? {
        val width = 640
        val height = 360
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        val text = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 34f
            textAlign = android.graphics.Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        val canvas = Canvas(bitmap)
        canvas.apply {
            drawColor(Color.parseColor("#0D1524"))
            val radius = 62f
            phases.forEachIndexed { i, (phase, res, color) ->
                val on = phase == active
                val c = Color.parseColor(color)
                val cx = width / 6f + i * width / 3f
                val cy = height / 2f - 25f
                paint.style = android.graphics.Paint.Style.FILL
                paint.color = if (on) c else Color.parseColor("#1A2236")
                drawCircle(cx, cy, radius, paint)
                if (!on) {
                    paint.style = android.graphics.Paint.Style.STROKE
                    paint.strokeWidth = 4f
                    paint.color = Color.parseColor("#2C3D63")
                    drawCircle(cx, cy, radius, paint)
                }
                ContextCompat.getDrawable(context!!, res)?.apply {
                    setTint(if (on) Color.parseColor("#0D1524") else Color.parseColor("#4A5570"))
                    setBounds((cx - 38).toInt(), (cy - 38).toInt(), (cx + 38).toInt(), (cy + 38).toInt())
                    draw(canvas)
                }
                text.color = if (on) c else Color.parseColor("#5B6B8C")
                drawText(phaseLabels[phase].orEmpty(), cx, cy + radius + 44f, text)
            }
        }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    private fun icon(name: String, dir: File): File? {
        val file = File(dir, "icon_$name.png")
        if (file.length() > 0) return file
        Regex("tile_(listen|think|speak)_(on|off)").matchEntire(name)?.let { m ->
            return phaseTile(m.groupValues[1], m.groupValues[2] == "on", file)
        }
        Regex("cover_(listen|think|speak|idle)").matchEntire(name)?.let { m -> return phaseCover(m.groupValues[1], file) }
        // Icon, background and tint: mic in the search orange, playlists in the Moja lista green.
        val (res, background, tint) = when (name) {
            "mic" -> Triple(R.drawable.ic_mic, "#3A2A0A", "#FFB547")
            "playlists" -> Triple(R.drawable.ic_playlists, "#12301E", "#4ADE80")
            "bookmark" -> Triple(R.drawable.ic_bookmark, "#0F2A3A", "#5CC8FF")
            else -> return null
        }
        val drawable = ContextCompat.getDrawable(context!!, res) ?: return null
        val size = 256
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.parseColor(background))
            drawable.setTint(Color.parseColor(tint))
            drawable.setBounds(size / 4, size / 4, size * 3 / 4, size * 3 / 4)
            drawable.draw(this)
        }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?): Int = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?): Int = 0
}
