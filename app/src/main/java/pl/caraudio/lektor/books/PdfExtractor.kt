package pl.caraudio.lektor.books

import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions
import androidx.annotation.RequiresExtension
import java.io.File

/**
 * Text of each PDF page with Android's own PDF engine (text extraction: Android 15+, PDF extension 13).
 * No library needed; scans (images only) give (almost) no text and are refused by the caller.
 */
object PdfExtractor {

    fun isSupported(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM &&
            SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13

    fun pages(file: File): List<PdfText.Page> {
        if (!isSupported()) throw BookParser.UnsupportedBook("Czytanie PDF wymaga Androida 15 lub nowszego.")
        return try {
            read(file)
        } catch (e: SecurityException) {
            throw BookParser.UnsupportedBook("Ten PDF jest zabezpieczony hasłem – nie mogę go odczytać.")
        } catch (e: java.io.IOException) {
            throw BookParser.UnsupportedBook("Uszkodzony albo nietypowy plik PDF.")
        }
    }

    @RequiresExtension(extension = Build.VERSION_CODES.S, version = 13)
    private fun read(file: File): List<PdfText.Page> =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { renderer ->
                (0 until renderer.pageCount).map { i ->
                    renderer.openPage(i).use { page ->
                        val lines = mutableListOf<PdfText.Line>()
                        for (content in page.textContents) {
                            val texts = content.text.split('\n')
                            val bounds = content.bounds
                            // One rectangle per printed line: keep where each line starts and ends (indents,
                            // centred titles and "* * *"). If they do not pair up, the text alone.
                            if (bounds.size == texts.size) {
                                texts.forEachIndexed { k, t -> lines += PdfText.Line(t, bounds[k].left, bounds[k].right) }
                            } else {
                                texts.forEach { lines += PdfText.Line(it) }
                            }
                        }
                        PdfText.Page(page.width.toFloat(), lines)
                    }
                }
            }
        }
}
