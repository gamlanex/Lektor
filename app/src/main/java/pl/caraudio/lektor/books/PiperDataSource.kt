package pl.caraudio.lektor.books

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Live streams by URI ("lektorbook://..."), registered by whoever starts a chapter. Only the current one
 * (and the previous, while the player lets go of it) is kept: each holds a cache file and a thread.
 */
object SpeechStreams {
    const val SCHEME = "lektorbook"

    private val streams = LinkedHashMap<String, SpeechStream>()

    @Synchronized
    fun register(uri: Uri, stream: SpeechStream) {
        streams.remove(uri.toString())?.close()
        streams[uri.toString()] = stream
        while (streams.size > 2) {
            val oldest = streams.keys.first()
            streams.remove(oldest)?.close()
        }
    }

    @Synchronized
    fun get(uri: Uri): SpeechStream? = streams[uri.toString()]

    @Synchronized
    fun releaseAll() {
        streams.values.forEach { it.close() }
        streams.clear()
    }
}

/**
 * Serves a [SpeechStream] to ExoPlayer as a WAV file that grows while it is read. The header declares
 * the maximum data size (the real end comes as end of input), so the player plays to the true end.
 * Seeking maps to a byte offset: inside what is made it is instant; further on, the stream generates on.
 */
@OptIn(UnstableApi::class)
class PiperDataSource : BaseDataSource(true) {

    private var stream: SpeechStream? = null
    private var uri: Uri? = null
    private var position = 0L
    private var header = ByteArray(0)

    override fun open(dataSpec: DataSpec): Long {
        val s = SpeechStreams.get(dataSpec.uri) ?: throw IOException("No speech stream for ${dataSpec.uri}")
        transferInitializing(dataSpec)
        stream = s
        uri = dataSpec.uri
        header = wavHeader(s.sampleRate)
        position = dataSpec.position
        transferStarted(dataSpec)
        return C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val s = stream ?: throw IOException("Not opened")
        if (position < HEADER_SIZE) {
            val n = minOf(length.toLong(), HEADER_SIZE - position).toInt()
            System.arraycopy(header, position.toInt(), buffer, offset, n)
            position += n
            bytesTransferred(n)
            return n
        }
        val n = s.read(position - HEADER_SIZE, buffer, offset, length)
        if (n < 0) return C.RESULT_END_OF_INPUT
        position += n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        if (stream != null) {
            stream = null
            transferEnded()
        }
        uri = null
    }

    class Factory : DataSource.Factory {
        override fun createDataSource(): DataSource = PiperDataSource()
    }

    companion object {
        const val HEADER_SIZE = 44L

        /** 16-bit mono PCM; data size = the largest a WAV can declare (the stream ends earlier). */
        fun wavHeader(sampleRate: Int): ByteArray {
            val dataSize = 0x7FFF_FF00
            return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()); putInt(dataSize + 36); put("WAVE".toByteArray())
                put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1); putInt(sampleRate)
                putInt(sampleRate * 2); putShort(2); putShort(16)
                put("data".toByteArray()); putInt(dataSize)
            }.array()
        }
    }
}
