package dev.hram.subvox

/** Require consecutive matching readings and allow a repeated line after a sustained gap. */
internal class SubtitleGate(profile: AlgorithmProfile) {
    private val settings = profile.gate
    private val recent = ArrayList<String>()
    private var spokenKeys = emptySet<String>()
    private var blankFrames = 0

    fun accept(text: String): String? {
        if (text.isEmpty()) {
            recent.clear()
            if (++blankFrames >= settings.blankFramesToReset) spokenKeys = emptySet()
            return null
        }
        blankFrames = 0
        val key = text.lowercase().filter(Char::isLetterOrDigit)
        if (recent.isEmpty() || !matches(recent.last(), key)) {
            recent.clear()
            recent.add(key)
        } else {
            recent.add(key)
            if (recent.size > settings.consecutiveReadings) recent.removeAt(0)
        }
        if (recent.size < settings.consecutiveReadings) return null
        val keys = recent.toSet()
        if (keys.any { it in spokenKeys }) return null
        spokenKeys = keys
        return text
    }

    private fun matches(a: String, b: String): Boolean {
        if (a == b) return a.isNotEmpty()
        val length = minOf(a.length, b.length)
        if (length < settings.minFuzzyLength) return false
        val limit = (length / settings.editDistanceDivisor).coerceAtMost(settings.maxEditDistance)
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
