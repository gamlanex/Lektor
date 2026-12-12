package pl.caraudio.pipertest

import android.app.Activity
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Bundle
import android.os.PowerManager
import android.view.WindowManager
import android.widget.ScrollView
import android.widget.TextView
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.io.RandomAccessFile
import kotlin.concurrent.thread

/**
 * Measures Piper voices on the phone, the way Lektor would use them: sentence by sentence, as if
 * reading a book with a buffer ahead. For each voice in files/voices/<dir>
 * (pushed to /data/local/tmp, copied with run-as) load time, time to the first sentence, generation speed vs. audio length, battery temperature.
 * Writes files/report.txt and one WAV sample per voice.
 */
class MainActivity : Activity() {

    private lateinit var out: TextView
    private val report = StringBuilder()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        out = TextView(this).apply { textSize = 13f; setPadding(24, 24, 24, 24) }
        setContentView(ScrollView(this).apply { addView(out) })
        thread(name = "piper-test") { runAll() }
    }

    private fun log(line: String) {
        report.appendLine(line)
        runOnUiThread { out.append(line + "\n") }
    }

    private fun batteryTemp(): Float {
        val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return (i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
    }

    private fun thermal(): Int = (getSystemService(POWER_SERVICE) as PowerManager).currentThermalStatus

    private fun runAll() {
        val root = getExternalFilesDir(null)!!
        // Voices in internal storage (copied in with run-as): files pushed by adb into Android/data are not readable by the app.
        val voicesDir = File(filesDir, "voices")
        val voices = voicesDir.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }.orEmpty()
        log("Piper test, ${android.os.Build.MODEL}, ${Runtime.getRuntime().availableProcessors()} cores")
        log("Text: ${TEXT.length} chars, ${sentences().size} sentences")
        if (voices.isEmpty()) log("No voices in $voicesDir")
        val threads = intent.getIntExtra("threads", 0).takeIf { it > 0 }?.let { listOf(it) } ?: listOf(THREADS)
        for (voice in voices) for (n in threads) {
            runCatching { testVoice(voice, root, n) }.onFailure { log("${voice.name}: FAILED ${it}") }
        }
        log("DONE")
        File(root, "report.txt").writeText(report.toString())
    }

    private fun testVoice(dir: File, root: File, threads: Int) {
        val model = dir.listFiles()!!.first { it.name.endsWith(".onnx") }
        log("")
        log("== ${dir.name} (${model.length() / 1_000_000} MB), $threads threads")
        val tempBefore = batteryTemp()

        var start = System.nanoTime()
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = model.absolutePath,
                    tokens = File(dir, "tokens.txt").absolutePath,
                    dataDir = File(dir, "espeak-ng-data").absolutePath,
                ),
                numThreads = threads,
                debug = false,
                provider = "cpu",
            ),
        )
        val tts = OfflineTts(null, config)
        val loadMs = ms(start)
        val rate = tts.sampleRate()

        val all = ArrayList<FloatArray>()
        var firstMs = 0L
        var maxSentenceMs = 0L
        start = System.nanoTime()
        sentences().forEachIndexed { index, sentence ->
            val t = System.nanoTime()
            val audio = tts.generate(sentence, 0, 1.0f)
            val took = ms(t)
            if (index == 0) firstMs = took
            maxSentenceMs = maxOf(maxSentenceMs, took)
            all += audio.samples
        }
        val genMs = ms(start)
        tts.release()

        val samples = all.sumOf { it.size }
        val audioSec = samples.toDouble() / rate
        val rtf = genMs / 1000.0 / audioSec
        log("load ${loadMs} ms, first sentence ${firstMs} ms, slowest sentence ${maxSentenceMs} ms")
        log("audio ${"%.1f".format(audioSec)} s generated in ${"%.1f".format(genMs / 1000.0)} s")
        log("speed: ${"%.1f".format(1 / rtf)}x real time (1 min of audio in ${"%.1f".format(60 * rtf)} s)")
        log("battery ${tempBefore}°C -> ${batteryTemp()}°C, thermal status ${thermal()}")
        writeWav(File(root, "${dir.name}.wav"), all, rate)
    }

    private fun ms(startNs: Long) = (System.nanoTime() - startNs) / 1_000_000

    private fun sentences(): List<String> =
        TEXT.split(Regex("(?<=[.!?…])\\s+")).map { it.trim() }.filter { it.isNotEmpty() }

    /** 16-bit mono WAV with a short pause between sentences. */
    private fun writeWav(file: File, parts: List<FloatArray>, rate: Int) {
        val gap = rate / 4
        val total = parts.sumOf { it.size + gap }
        RandomAccessFile(file, "rw").use { f ->
            f.setLength(0)
            val header = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray()).putInt(36 + total * 2).put("WAVE".toByteArray())
            header.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2)
                .putShort(2).putShort(16)
            header.put("data".toByteArray()).putInt(total * 2)
            f.write(header.array())
            val buf = java.nio.ByteBuffer.allocate(total * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (p in parts) {
                for (s in p) buf.putShort((s.coerceIn(-1f, 1f) * 32767).toInt().toShort())
                repeat(gap) { buf.putShort(0) }
            }
            f.write(buf.array())
        }
    }

    private companion object {
        const val THREADS = 4

        // Own test passage: narration, dialogue, numbers, names, a question and an exclamation.
        val TEXT = """
            Pociąg zatrzymał się na małej stacji tuż po północy. Marek wysiadł jako jedyny pasażer, postawił walizkę na peronie i rozejrzał się dookoła. Nad budynkiem dworca paliła się tylko jedna lampa, a jej żółte światło drżało na mokrym asfalcie.
            – Pan do Zawady? – zapytał niski mężczyzna w płaszczu, który nagle wyłonił się z cienia.
            – Tak. Ktoś miał na mnie czekać o wpół do pierwszej.
            – No to czeka. Nazywam się Kowalczyk, prowadzę jedyną taksówkę w promieniu dwudziestu kilometrów.
            Jechali wąską drogą przez las. Kowalczyk mówił dużo i szybko: o pogodzie, o cenach paliwa, o tym, że w tysiąc dziewięćset osiemdziesiątym siódmym roku spadł tu śnieg w maju. Marek słuchał jednym uchem. Myślał o liście, który dostał tydzień wcześniej, bez podpisu i bez adresu zwrotnego.
            Dom stał na końcu wsi, za starym młynem. W oknach było ciemno, ale drzwi okazały się otwarte. Na stole w kuchni leżała koperta z jego imieniem, a obok niej klucz i kartka z trzema słowami: „Nie ufaj nikomu”.
            Marek usiadł ciężko na krześle. Jeszcze wczoraj był zwykłym nauczycielem historii w Krakowie! Teraz siedział w obcym domu, w środku nocy, i zastanawiał się, kto i dlaczego go tu ściągnął.
        """.trimIndent().replace("\n", " ")
    }
}
