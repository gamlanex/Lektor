package pl.caraudio.lektor.books

import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.io.File

/**
 * Debug-only check of the reading engine in a real ExoPlayer, without touching Lektor's player:
 *   adb shell am start -n pl.caraudio.lektor/.books.PiperCheckActivity --es book <file in files/books>
 *       [--ei chapter 0] [--ei seconds 90] [--ef volume 0.3]
 * Needs the voice in files/piper/pl_PL-bass-high. Writes the report to files (external)/piper_check.txt.
 */
@OptIn(UnstableApi::class)
class PiperCheckActivity : Activity() {

    private lateinit var out: TextView
    private val report = StringBuilder()
    private var player: ExoPlayer? = null
    private var voice: PiperVoice? = null
    private val t0 = System.currentTimeMillis()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        out = TextView(this).apply { textSize = 13f; setPadding(24, 24, 24, 24) }
        setContentView(ScrollView(this).apply { addView(out) })
        runCatching { start() }.onFailure { log("FAILED: $it"); finishReport() }
    }

    private fun log(line: String) {
        val l = "[${(System.currentTimeMillis() - t0) / 100 / 10.0}s] $line"
        report.appendLine(l)
        out.append(l + "\n")
    }

    private fun start() {
        val bookName = intent.getStringExtra("book") ?: "test.epub"
        val chapterIndex = intent.getIntExtra("chapter", 0)
        val seconds = intent.getIntExtra("seconds", 90)
        val file = File(filesDir, "books/$bookName")
        val book = BookParser.parse(file.name, file.readBytes())
        log("Book: \"${book.title}\" by ${book.author.ifBlank { "?" }}, ${book.chapters.size} chapters")
        book.chapters.forEachIndexed { i, c -> log("  $i. ${c.title} (${c.text.length} chars)") }
        val chapter = book.chapters[chapterIndex]
        val sentences = Sentences.split(chapter.text)
        log("Chapter $chapterIndex: ${sentences.size} sentences, longest ${sentences.maxOf { it.text.length }} chars")

        val v = PiperVoice(File(filesDir, "piper/${PiperVoice.DEFAULT_VOICE}"))
        voice = v
        val uri = Uri.parse("${SpeechStreams.SCHEME}://check/$chapterIndex/0")
        val stream = SpeechStream(v.asSynth(), sentences, 0, File(cacheDir, "check.pcm"))
        SpeechStreams.register(uri, stream)

        val p = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(PiperDataSource.Factory()))
            .build()
        player = p
        p.volume = intent.getFloatExtra("volume", 0.3f)
        var readyAt = 0L
        var stalls = 0
        var stallSince = 0L
        var stalledMs = 0L
        var seekAt = 0L
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                val now = System.currentTimeMillis()
                when (state) {
                    Player.STATE_READY -> {
                        if (readyAt == 0L) {
                            readyAt = now
                            log("READY after ${now - t0} ms, player duration ${p.duration / 1000}s")
                        } else if (seekAt > 0) {
                            log("READY after seek in ${now - seekAt} ms at ${p.currentPosition / 1000}s")
                            seekAt = 0
                        } else if (stallSince > 0) {
                            stalledMs += now - stallSince
                            stallSince = 0
                        }
                    }
                    Player.STATE_BUFFERING -> if (readyAt > 0 && seekAt == 0L) {
                        stalls++
                        stallSince = now
                        log("STALL at ${p.currentPosition / 1000}s")
                    }
                    Player.STATE_ENDED -> log("ENDED at ${p.currentPosition / 1000}s")
                }
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                log("PLAYER ERROR: ${error.errorCodeName} ${error.cause}")
            }
        })
        p.setMediaItem(MediaItem.fromUri(uri))
        p.prepare()
        p.play()

        val h = out.handler ?: android.os.Handler(mainLooper)
        // Progress every 15 s: position, made audio, threads.
        val tick = object : Runnable {
            override fun run() {
                val (made, done) = stream.progress
                val pos = p.currentPosition
                log(
                    "pos ${pos / 1000}s, made ${made / stream.bytesPerSecond}s${if (done) " (all)" else ""}, " +
                        "sentence ${stream.sentenceAt(pos * stream.bytesPerSecond / 1000)}, threads ${stream.lastThreads}",
                )
                if (player != null) h.postDelayed(this, 15_000)
            }
        }
        h.postDelayed(tick, 15_000)
        // A jump 60 s ahead in the middle of the run, then the end of the check.
        h.postDelayed({
            seekAt = System.currentTimeMillis()
            log("SEEK +60s from ${p.currentPosition / 1000}s")
            p.seekTo(p.currentPosition + 60_000)
        }, seconds * 1000L / 2)
        h.postDelayed({
            log("Stalls: $stalls, stalled ${stalledMs} ms; estimated chapter ${stream.estimatedBytes() / stream.bytesPerSecond}s")
            finishReport()
        }, seconds * 1000L)
    }

    private fun finishReport() {
        player?.release()
        player = null
        SpeechStreams.releaseAll()
        voice?.close()
        log("DONE")
        File(getExternalFilesDir(null), "piper_check.txt").writeText(report.toString())
    }

    override fun onDestroy() {
        if (player != null) finishReport()
        super.onDestroy()
    }
}
