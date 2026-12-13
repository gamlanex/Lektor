package pl.caraudio.lektor.books

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Google reads better with context: whole paragraphs go out in one request (up to [MAX_CHARS]), and
 * the audio is cut back into the book's sentences at the pauses between them, so the timeline, seeking
 * and chapters keep working per sentence.
 */
object Paragraphs {

    /** One request; Google allows 5000 bytes and Polish letters may take two. */
    const val MAX_CHARS = 1500

    /**
     * Sentences read together with sentence [i]: from the start of its paragraph, cut into runs of at
     * most [MAX_CHARS]. Depends only on that paragraph, so playback and the book download agree.
     */
    fun groupOf(sentences: List<Sentence>, i: Int): IntRange {
        var start = i
        while (start > 0 && !sentences[start - 1].paragraphEnd) start--
        var from = start
        while (true) {
            var to = from
            var chars = sentences[from].text.length
            while (!sentences[to].paragraphEnd && to + 1 < sentences.size &&
                chars + 1 + sentences[to + 1].text.length <= MAX_CHARS
            ) {
                to++
                chars += 1 + sentences[to].text.length
            }
            if (i <= to) return from..to
            from = to + 1
        }
    }

    /** Every group of the book, in order. */
    fun groups(sentences: List<Sentence>): List<IntRange> {
        val out = mutableListOf<IntRange>()
        var i = 0
        while (i < sentences.size) {
            val g = groupOf(sentences, i)
            out += g
            i = g.last + 1
        }
        return out
    }

    fun text(sentences: List<Sentence>, group: IntRange): String = group.joinToString(" ") { sentences[it].text }

    /**
     * Cuts [samples] (the whole group read at once) into one piece per sentence, of lengths [chars].
     * Each cut goes into the pause nearest to where that sentence should end by its share of letters.
     */
    fun split(samples: FloatArray, chars: List<Int>, sampleRate: Int): List<FloatArray> {
        if (chars.size <= 1) return listOf(samples)
        val frame = (sampleRate / 100).coerceAtLeast(1) // 10 ms
        val frames = samples.size / frame
        if (frames < chars.size * 4) return evenSplit(samples, chars)
        val rms = FloatArray(frames) { f ->
            var sum = 0.0
            for (k in f * frame until (f + 1) * frame) sum += samples[k] * samples[k]
            sqrt(sum / frame).toFloat()
        }
        val quiet = (rms.average() * 0.15).toFloat().coerceAtLeast(0.002f)
        val total = chars.sum().toDouble()
        val window = 150 // frames (1.5 s) each side
        val minGap = 20 // frames: no piece shorter than 0.2 s
        val cuts = mutableListOf<Int>()
        var cum = 0
        var last = 0
        for (j in 0 until chars.size - 1) {
            cum += chars[j]
            val expected = (frames * cum / total).toInt()
            val lo = maxOf(last + minGap, expected - window)
            val hi = minOf(frames - minGap * (chars.size - 1 - j), expected + window)
            if (lo >= hi) {
                cuts += expected.coerceIn(last + 1, frames - 1).also { last = it }
                continue
            }
            // Quiet runs in the window; the one nearest the expected place (longer runs preferred).
            var best = -1
            var bestScore = Double.MAX_VALUE
            var f = lo
            while (f < hi) {
                if (rms[f] >= quiet) { f++; continue }
                val runStart = f
                while (f < hi && rms[f] < quiet) f++
                val len = f - runStart
                if (len < 6) continue // under 60 ms: a consonant, not a pause
                val centre = runStart + len / 2
                val score = abs(centre - expected) - len * 2.0
                if (score < bestScore) { bestScore = score; best = centre }
            }
            val cut = if (best >= 0) best else expected.coerceIn(lo, hi)
            cuts += cut
            last = cut
        }
        val out = mutableListOf<FloatArray>()
        var from = 0
        for (c in cuts) {
            out += samples.copyOfRange(from, c * frame)
            from = c * frame
        }
        out += samples.copyOfRange(from, samples.size)
        return out
    }

    private fun evenSplit(samples: FloatArray, chars: List<Int>): List<FloatArray> {
        val total = chars.sum().toDouble()
        val out = mutableListOf<FloatArray>()
        var cum = 0
        var from = 0
        chars.forEachIndexed { j, c ->
            cum += c
            val to = if (j == chars.lastIndex) samples.size else (samples.size * cum / total).toInt()
            out += samples.copyOfRange(from, to)
            from = to
        }
        return out
    }
}
