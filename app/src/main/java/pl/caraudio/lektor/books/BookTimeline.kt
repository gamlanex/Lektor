package pl.caraudio.lektor.books

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The book as one long recording, in bytes of 16-bit PCM: sentence i takes the bytes it really took
 * once generated (remembered in durations.bin), otherwise an estimate from its length in characters at
 * the speaking rate measured so far. This is what positions, seeking and the progress bar run on, so a
 * jump anywhere starts generating at the right sentence instead of reading the whole book up to it.
 */
class BookTimeline(
    private val chars: IntArray,
    private val paragraphEnd: BooleanArray,
    private val known: IntArray,
    private val bytesPerSecond: Long,
) {
    private var knownBytes = 0L
    private var knownChars = 0L
    private var dirty = 0

    init {
        for (i in known.indices) if (known[i] >= 0) {
            knownBytes += known[i]
            knownChars += chars[i]
        }
    }

    val size: Int get() = chars.size

    /** Bytes per character of text (without pauses): measured, or ~66 ms a character to start with. */
    private fun bytesPerChar(): Double =
        if (knownChars > 200) knownBytes.toDouble() / knownChars else bytesPerSecond * DEFAULT_MS_PER_CHAR / 1000.0

    // Estimates fixed when a stream starts: the sentences before it must keep their lengths while it
    // plays, or every newly measured sentence (Google makes minutes ahead) would shift the whole
    // position and the reader's highlight would jump around. Not saved.
    private val pinned = LongArray(chars.size) { -1L }

    /** A stream starts at sentence [index]: estimates before it stay as they are now. */
    @Synchronized
    fun pinBefore(index: Int) {
        for (i in 0 until index.coerceAtMost(size)) if (known[i] < 0 && pinned[i] < 0) pinned[i] = estimate(i)
    }

    private fun estimate(i: Int): Long {
        val pauseMs = if (paragraphEnd[i]) SpeechStream.PARAGRAPH_PAUSE_MS else SpeechStream.SENTENCE_PAUSE_MS
        return evenOf((chars[i] * bytesPerChar()).toLong() + bytesPerSecond * pauseMs / 1000)
    }

    @Synchronized
    fun length(i: Int): Long {
        if (known[i] >= 0) return known[i].toLong()
        if (pinned[i] >= 0) return pinned[i]
        return estimate(i)
    }

    @Synchronized
    fun startByte(index: Int): Long {
        var sum = 0L
        for (i in 0 until index.coerceAtMost(size)) sum += length(i)
        return sum
    }

    /** The sentence playing at [byte] (the last one for a position past the end). */
    @Synchronized
    fun sentenceAt(byte: Long): Int {
        var sum = 0L
        for (i in 0 until size) {
            val next = sum + length(i)
            if (byte < next) return i
            sum = next
        }
        return size - 1
    }

    @Synchronized
    fun totalBytes(): Long = startByte(size)

    /** A sentence was generated: its real length replaces the estimate. */
    @Synchronized
    fun record(index: Int, bytes: Int) {
        if (index !in known.indices) return
        if (known[index] >= 0) {
            knownBytes -= known[index]
            knownChars -= chars[index]
        }
        known[index] = bytes
        knownBytes += bytes
        knownChars += chars[index]
        dirty++
    }

    /** Saved every few sentences and when playback stops, so a restart keeps the exact timeline. */
    @Synchronized
    fun saveIfNeeded(file: File, force: Boolean = false) {
        if (dirty == 0 || (!force && dirty < 10)) return
        val buffer = ByteBuffer.allocate(known.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        known.forEach { buffer.putInt(it) }
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(buffer.array())
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
        dirty = 0
    }

    companion object {
        const val DEFAULT_MS_PER_CHAR = 62.0

        fun evenOf(v: Long) = v and 1L.inv()

        fun load(data: OwnBookData, file: File, bytesPerSecond: Long): BookTimeline {
            val n = data.sentences.size
            val known = IntArray(n) { -1 }
            if (file.exists()) runCatching {
                val buffer = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until minOf(n, buffer.remaining() / 4)) known[i] = buffer.getInt()
            }
            return BookTimeline(
                IntArray(n) { data.sentences[it].text.length },
                BooleanArray(n) { data.sentences[it].paragraphEnd },
                known,
                bytesPerSecond,
            )
        }
    }
}
