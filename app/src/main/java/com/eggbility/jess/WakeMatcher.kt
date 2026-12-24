package com.eggbility.jess

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Matches a speech transcript against the wake phrase.
 * - Always ignores case and punctuation.
 * - Short phrases (like "yo") need the exact word, to keep false triggers low.
 * - Longer phrases accept small differences when sensitivity is medium or high.
 */
object WakeMatcher {

    private val nonWord = Regex("[^\\p{L}\\p{N}\\s]")
    private val spaces = Regex("\\s+")

    fun normalize(s: String): String =
        s.lowercase().replace(nonWord, " ").replace(spaces, " ").trim()

    private fun tokens(s: String): List<String> =
        normalize(s).split(" ").filter { it.isNotEmpty() }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = min(min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            prev = cur
        }
        return prev[b.length]
    }

    private fun containsSequence(hay: List<String>, needle: List<String>): Boolean {
        if (needle.isEmpty() || needle.size > hay.size) return false
        for (i in 0..hay.size - needle.size) {
            var ok = true
            for (j in needle.indices) {
                if (hay[i + j] != needle[j]) {
                    ok = false
                    break
                }
            }
            if (ok) return true
        }
        return false
    }

    /**
     * @param sensitivity 0 = low, 1 = medium, 2 = high
     */
    fun matches(transcript: String, phrase: String, sensitivity: Int): Boolean {
        val pToks = tokens(phrase)
        if (pToks.isEmpty()) return false
        val tToks = tokens(transcript)
        if (tToks.isEmpty()) return false

        // Exact phrase (one or more words) anywhere in the transcript.
        if (containsSequence(tToks, pToks)) return true

        // Single word phrase.
        if (pToks.size == 1) {
            val w = pToks[0]
            // Very short words ("yo") must match exactly. No fuzzy matches.
            if (w.length <= 2) return false
            val maxD = when (sensitivity) {
                0 -> 0
                1 -> 1
                else -> 2
            }
            if (maxD == 0) return false
            val limit = if (w.length >= 5 && maxD >= 1) max(1, maxD) else maxD
            return tToks.any { t ->
                abs(t.length - w.length) <= limit && levenshtein(t, w) <= limit
            }
        }

        // Multi-word phrase: only at high sensitivity, allow one small difference per word.
        if (sensitivity >= 2) {
            for (i in 0..tToks.size - pToks.size) {
                var ok = true
                for (j in pToks.indices) {
                    val t = tToks[i + j]
                    val w = pToks[j]
                    val allowed = if (w.length <= 2) 0 else 1
                    if (levenshtein(t, w) > allowed) {
                        ok = false
                        break
                    }
                }
                if (ok) return true
            }
        }
        return false
    }
}
