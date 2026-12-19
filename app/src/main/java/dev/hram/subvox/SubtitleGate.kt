package dev.hram.subvox

/** Require two consecutive readings and allow a repeated line after a sustained gap. */
internal class SubtitleGate {
    private var candidate = ""
    private var spokenKeys = emptySet<String>()
    private var blankFrames = 0

    fun accept(text: String): String? {
        if (text.isEmpty()) {
            candidate = ""
            if (++blankFrames >= 3) spokenKeys = emptySet()
            return null
        }
        blankFrames = 0
        val key = text.lowercase().filter(Char::isLetterOrDigit)
        val prior = candidate
        candidate = key
        if (key !in spokenKeys && prior !in spokenKeys && matches(key, prior)) {
            spokenKeys = setOf(prior, key)
            return text
        }
        return null
    }

    private fun matches(a: String, b: String): Boolean {
        if (a == b) return a.isNotEmpty()
        val length = minOf(a.length, b.length)
        if (length < 12) return false
        val limit = (length / 12).coerceAtMost(3)
        if (maxOf(a.length, b.length) - length > limit) return false
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in a.indices) {
            current[0] = i + 1
            for (j in b.indices) {
                val changed = if (a[i] == b[j]) 0 else 1
                current[j + 1] = minOf(previous[j + 1] + 1, current[j] + 1, previous[j] + changed)
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length] <= limit
    }
}

