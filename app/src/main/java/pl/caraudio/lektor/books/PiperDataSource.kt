package pl.caraudio.lektor.books

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Serves an own book ("lektorbook://<id>") to ExoPlayer as one WAV file, made live by [BookAudio].
 * The header declares a length a bit above the estimate (the real end comes as end of input, so it
 * is never cut short); seeking maps to a byte offset on the book's timeline.
 *
 * Reads are held back to [PLAYER_AHEAD_MS] past the playing position, so the player's long buffer
 * (set for YouTube streams) does not make the phone generate the whole book at once.
 */
@OptIn(UnstableApi::class)
class PiperDataSource : BaseDataSource(true) {

    private var uri: Uri? = null
    private var bookId = ""
    private var stream: SpeechStream? = null
    private var base = 0L
    private var position = 0L
    private var header = ByteArray(0)
    private var bytesPerSecond = 0L

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        val id = dataSpec.uri.host ?: throw IOException("Bad own book uri ${dataSpec.uri}")
        val rate = BookAudio.sampleRate()
        bytesPerSecond = rate * 2L
        val total = BookAudio.totalBytes(id)
        val declared = BookTimeline.evenOf(minOf(MAX_DATA, total + total / 7 + 60 * bytesPerSecond))
        header = wavHeader(rate, declared)
        position = dataSpec.position
        val (s, b) = BookAudio.streamFor(id, maxOf(0L, position - HEADER_SIZE))
        stream = s
        base = b
        bookId = id
        uri = dataSpec.uri
        transferStarted(dataSpec)
        return C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (position < HEADER_SIZE) {
            val n = minOf(length.toLong(), HEADER_SIZE - position).toInt()
            System.arraycopy(header, position.toInt(), buffer, offset, n)
            position += n
            bytesTransferred(n)
            return n
        }
        val dataPosition = position - HEADER_SIZE
        holdBack(dataPosition)
        val s = stream ?: throw IOException("Not opened")
        val streamPosition = dataPosition - base
        val n = if (streamPosition < 0) {
            // Before this stream's start (should not happen): silence keeps the timeline intact.
            val gap = minOf(length.toLong(), -streamPosition).toInt()
            java.util.Arrays.fill(buffer, offset, offset + gap, 0)
            gap
        } else {
            s.read(streamPosition, buffer, offset, length)
        }
        if (n < 0) return C.RESULT_END_OF_INPUT
        position += n
        bytesTransferred(n)
        return n
    }

    /** Waits while the player reads far ahead of what is playing (interrupted when it cancels the load). */
    private fun holdBack(dataPosition: Long) {
        while (true) {
            val playhead = BookAudio.playheadMs
            if (playhead < 0 || BookAudio.playheadBook != bookId) return
            if (dataPosition <= (playhead + PLAYER_AHEAD_MS) * bytesPerSecond / 1000) return
            try {
                Thread.sleep(250)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException("Own book read cancelled")
            }
        }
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
        const val SCHEME = "lektorbook"
        const val HEADER_SIZE = 44L
        private const val PLAYER_AHEAD_MS = 90_000L

        /** The largest data size a WAV header can hold (~27 h of this voice). */
        private const val MAX_DATA = 0xFFFF_FFF0L - 36

        fun wavHeader(sampleRate: Int, dataSize: Long): ByteArray =
            ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()); putInt((dataSize + 36).toInt()); put("WAVE".toByteArray())
                put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1); putInt(sampleRate)
                putInt(sampleRate * 2); putShort(2); putShort(16)
                put("data".toByteArray()); putInt(dataSize.toInt())
            }.array()
    }
}

/**
 * Sends "lektorbook://" to [PiperDataSource] and everything else to the normal (cached) source.
 */
@OptIn(UnstableApi::class)
class RoutingDataSource(
    private val normal: DataSource.Factory,
    private val books: DataSource.Factory = PiperDataSource.Factory(),
) : DataSource {
    private var active: DataSource? = null
    private val listeners = mutableListOf<androidx.media3.datasource.TransferListener>()

    override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {
        listeners += transferListener
    }

    override fun open(dataSpec: DataSpec): Long {
        val source = if (dataSpec.uri.scheme == PiperDataSource.SCHEME) books.createDataSource() else normal.createDataSource()
        listeners.forEach { source.addTransferListener(it) }
        active = source
        return source.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        active?.read(buffer, offset, length) ?: throw IOException("Not opened")

    override fun getUri(): Uri? = active?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders ?: emptyMap()

    override fun close() {
        active?.close()
        active = null
    }

    class Factory(private val normal: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = RoutingDataSource(normal)
    }
}
