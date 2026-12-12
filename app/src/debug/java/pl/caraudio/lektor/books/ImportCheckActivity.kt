package pl.caraudio.lektor.books

import android.app.Activity
import android.os.Bundle
import android.util.Log
import java.io.File

/**
 * Debug check: `adb shell am start -n pl.caraudio.lektor/.books.ImportCheckActivity --es book test.epub`
 * imports files/books/<book> the same way the file picker does, logs the result and closes.
 */
class ImportCheckActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val name = intent.getStringExtra("book") ?: "test.epub"
        OwnBooks.init(this)
        Thread {
            val result = runCatching {
                val file = File(filesDir, "books/$name")
                val started = System.currentTimeMillis()
                val entry = OwnBooks.add(file.name, file.readBytes())
                "imported ${entry.id} \"${entry.title}\" in ${System.currentTimeMillis() - started} ms, info=${OwnBooks.info(entry.id)}"
            }.getOrElse { "import failed: $it" }
            Log.i("LektorImport", result)
            runOnUiThread { finish() }
        }.start()
    }
}
