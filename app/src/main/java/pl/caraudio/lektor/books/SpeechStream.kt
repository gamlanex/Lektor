package pl.caraudio.lektor.books

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min

/** What turns text into audio: [PiperVoice] or [SystemVoice] on the phone, a fake in unit tests. */
interface Synth {
    val sampleRate: Int
    fun generate(text: String, threads: Int): FloatArray

    /** Pauses between sentences grow with a slower pace (Piper), so slow reading does not feel rushed. */
    val pauseScale: Float get() = 1f
}

/** A voice that reads sentence [i] together with its neighbours (Google: whole paragraphs). */
interface ContextSynth : Synth {
    /** Sentence [i] of the book and the pause after it. */
    fun generateAt(sentences: List<Sentence>, i: Int, threads: Int): Piece
}

/** Audio of one sentence and the silence to put after it. */
class Piece(val samples: FloatArray, val pauseMs: Int)

/** A reading voice for own books, loaded once and released when another one is chosen. */
interface ReadingVoice : Closeable {
    /** Id as in VoiceStore.VOICES (also names its per-voice timing file). */
    val name: String
    val sampleRate: Int
    fun asSynth(): Synth
}

/**
 * A chapter read out live: a background thread turns sentences into 16-bit mono PCM a little ahead of
 * the reader (the player), into a cache file, so the reader can also go back and re-read.
 *
 * - Ahead limit: generation pauses [aheadMs] ahead of what was read (or asked for), so pausing the book
 *   does not keep the phone working.
 * - Threads: [PiperVoice.BURST_THREADS] for the first [burstMs] after a start and whenever the reader
 *   waits for audio not made yet (a jump); [PiperVoice.NORMAL_THREADS] otherwise (keeps the phone cool).
 */
class SpeechStream(
    private val synth: Synth,
    private val sentences: List<Sentence>,
    val startIndex: Int,
    private val file: File,
    aheadMs: Long = 120_000,
    burstMs: Long = 60_000,
    private val normalThreads: Int = PiperVoice.NORMAL_THREADS,
    private val burstThreads: Int = PiperVoice.BURST_THREADS,
    /** Called (on the generator thread) with each sentence's index and its real length in bytes. */
    private val onSentence: (index: Int, bytes: Int) -> Unit = { _, _ -> },
) : Closeable {

    val sampleRate = synth.sampleRate
    val bytesPerSecond = sampleRate * 2L
    private val aheadBytes = aheadMs * bytesPerSecond / 1000
    private val burstBytes = burstMs * bytesPerSecond / 1000

    private val lock = Object()
    private val offsets = LongArray(max(0, sentences.size - startIndex))
    private var generated = 0
    private var written = 0L
    private var demand = 0L // furthest byte read or asked for
    private var finished = false
    private var closed = false
    private var failure: Throwable? = null
    private var generatedChars = 0L
    private val raf = RandomAccessFile(file, "rw").apply { setLength(0) }

    /** Threads used for the latest sentence (for logs). */
    @Volatile
    var lastThreads = 0
        private set

    private val worker = thread(name = "piper-stream", isDaemon = true) { produce() }

    private fun produce() {
        try {
            for (i in startIndex until sentences.size) {
                val waitingReader: Boolean
                synchronized(lock) {
                    while (!closed && written - demand > aheadBytes) lock.wait()
                    if (closed) return
                    waitingReader = demand > written
                }
                val threads = if (written < burstBytes || waitingReader) burstThreads else normalThreads
                lastThreads = threads
                val sentence = sentences[i]
                val piece = (synth as? ContextSynth)?.generateAt(sentences, i, threads)
                    ?: Piece(synth.generate(sentence.text, threads), (sentence.pauseMs() * synth.pauseScale).toInt())
                val bytes = pcm16(piece.samples, (sampleRate * piece.pauseMs / 1000).toInt())
                synchronized(lock) {
                    if (closed) return
                    raf.seek(written)
                    raf.write(bytes)
                    offsets[generated++] = written
                    written += bytes.size
                    generatedChars += sentence.text.length
                    lock.notifyAll()
                }
                onSentence(i, bytes.size)
            }
        } catch (t: Throwable) {
            synchronized(lock) { failure = t }
        } finally {
            synchronized(lock) {
                finished = true
                lock.notifyAll()
            }
        }
    }

    /**
     * Reads PCM bytes at [position] (from the start of this stream), waiting until they are made.
     * Returns -1 at the end of the chapter.
     */
    fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int = try {
        readBlocking(position, buffer, offset, length)
    } catch (e: InterruptedException) {
        // The player cancels a load (seek, stop) by interrupting its loading thread.
        Thread.currentThread().interrupt()
        throw java.io.InterruptedIOException("Speech read interrupted")
    }

    private fun readBlocking(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        synchronized(lock) {
            demand = max(demand, position + 1)
            lock.notifyAll()
            while (!closed && !finished && position >= written) lock.wait(500)
            if (closed) throw IOException("Speech stream closed")
            if (position >= written) {
                failure?.let { throw IOException("Speech generation failed", it) }
                return -1
            }
            val n = min(length.toLong(), written - position).toInt()
            raf.seek(position)
            raf.readFully(buffer, offset, n)
            demand = max(demand, position + n)
            lock.notifyAll()
            return n
        }
    }

    /** Index (into the chapter's sentences) of the sentence playing at byte [position]. */
    fun sentenceAt(position: Long): Int = synchronized(lock) {
        var lo = 0
        var hi = generated - 1
        var found = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (offsets[mid] <= position) {
                found = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        startIndex + found
    }

    /** Bytes made so far, and whether the chapter is complete. */
    val progress: Pair<Long, Boolean> get() = synchronized(lock) { written to finished }

    /**
     * Expected length of the whole stream: what is made plus the rest estimated from the speaking rate
     * measured so far (about 15 characters a second before any sentence is made).
     */
    fun estimatedBytes(): Long = synchronized(lock) {
        val remainingChars = sentences.drop(startIndex + generated).sumOf { it.text.length + 1 }
        val bytesPerChar = if (generatedChars > 0) written.toDouble() / generatedChars else bytesPerSecond / 15.0
        written + (remainingChars * bytesPerChar).toLong()
    }

    /** Closed (replaced by a stream from another place, or released): a reader must get a new one. */
    val isClosed: Boolean get() = synchronized(lock) { closed }

    override fun close() {
        synchronized(lock) {
            closed = true
            lock.notifyAll()
        }
        // Called from the player's loading thread too, which it interrupts to cancel a load:
        // the file must still be let go of.
        try {
            worker.join(3_000)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        synchronized(lock) { runCatching { raf.close() } }
        file.delete()
    }

    companion object {
        const val SENTENCE_PAUSE_MS = 250
        const val PARAGRAPH_PAUSE_MS = 550
        const val HEADING_PAUSE_MS = 1_000
        const val CHAPTER_PAUSE_MS = 2_000

        fun pcm16(samples: FloatArray, silence: Int): ByteArray {
            val out = ByteArray((samples.size + silence) * 2)
            var j = 0
            for (s in samples) {
                val v = (s.coerceIn(-1f, 1f) * 32767).toInt()
                out[j++] = (v and 0xFF).toByte()
                out[j++] = (v shr 8 and 0xFF).toByte()
            }
            return out
        }
    }
}
