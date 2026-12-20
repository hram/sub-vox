package dev.hram.subvox

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

internal enum class SubtitleLayoutKind {
    NONE,
    SINGLE_LINE,
    ONE_PHRASE,
    TWO_SPEAKERS,
    DIALOGUE_WITH_OBJECTIVE,
}

internal data class SubtitleLine(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val glyphCount: Int,
    val ink: Int,
    val coloredPrefixFraction: Double,
    val objective: Boolean = false,
    val confidence: Double = 0.0,
) {
    val width get() = right - left + 1
    val height get() = bottom - top + 1
}

internal data class SubtitleLayout(
    val kind: SubtitleLayoutKind,
    val lines: List<SubtitleLine>,
) {
    val hasText get() = lines.isNotEmpty()
    val lineCount get() = lines.size
}

/**
 * Express text-presence and line-layout detector: it works on the same hysteresis glyph mask as OCR,
 * but does not invoke Tesseract.
 */
internal class SubtitleLayoutAnalyzer(private val profile: AlgorithmProfile) {
    fun analyze(frame: PixelSource, region: Region): SubtitleLayout {
        val rect = region.pixels(frame.width, frame.height)
        val pixels = frame.regionPixels(rect.left, rect.top, rect.width, rect.height)
        return analyzePixels(frame.height, rect.width, rect.height, pixels)
    }

    fun hasText(frame: PixelSource, region: Region): Boolean = analyze(frame, region).hasText

    internal fun analyzePixels(
        frameHeight: Int,
        width: Int,
        height: Int,
        pixels: IntArray,
        accept: (SubtitleLine) -> Boolean = { true },
    ): SubtitleLayout {
        val glyphs = SubtitleMask(frameHeight, width, height, pixels, profile).glyphs()
        if (glyphs.isEmpty()) return SubtitleLayout(SubtitleLayoutKind.NONE, emptyList())
        val lines = groupLines(glyphs, pixels, width, max(4, frameHeight / 125), accept)
        if (lines.isEmpty()) return SubtitleLayout(SubtitleLayoutKind.NONE, emptyList())
        return classify(lines)
    }

    private fun groupLines(
        glyphs: List<SubtitleGlyph>,
        pixels: IntArray,
        width: Int,
        minHeight: Int,
        accept: (SubtitleLine) -> Boolean,
    ): List<SubtitleLine> {
        val remaining = glyphs.filter { glyph ->
            val height = glyphHeight(glyph)
            val glyphWidth = glyph.right - glyph.left + 1
            height >= minHeight && glyphWidth <= height * 3 && glyph.ink >= height
        }.sortedBy { it.left }.toMutableList()
        val lines = ArrayList<SubtitleLine>()
        // Prefer taller seeds, so dots and descenders cannot split an established baseline.
        for (seed in remaining.sortedByDescending(::glyphHeight)) {
            if (seed !in remaining) continue
            val height = glyphHeight(seed)
            val aligned = remaining.filter {
                glyphHeight(it) >= height * 0.52 && abs(glyphCenter(it) - glyphCenter(seed)) <= height * 0.36
            }
            val chains = ArrayList<MutableList<SubtitleGlyph>>()
            var right = Int.MIN_VALUE
            for (glyph in aligned) {
                if (chains.isEmpty() || glyph.left - right > height * 2.4) {
                    chains.add(ArrayList())
                    right = glyph.right
                }
                chains.last().add(glyph)
                right = max(right, glyph.right)
            }
            val chain = chains.first { seed in it }
            // A valid line has several similarly sized, horizontally connected glyphs.
            if (chain.size < 2) continue
            val typicalHeight = chain.map(::glyphHeight).sorted()[chain.size / 2]
            val left = chain.first().left
            val top = chain.minOf { it.top }
            val end = chain.maxOf { it.right }
            val bottom = chain.maxOf { it.bottom }
            val minAspect = if (chain.size == 2) 1.0 else 1.4
            if (end - left + 1 < typicalHeight * minAspect) continue
            val ink = chain.sumOf { it.ink }
            if (ink < profile.mask.minInkPixels) continue
            val confidence = (chain.size / 12.0).coerceAtMost(1.0) * 0.5 +
                (typicalHeight.toDouble() / (bottom - top + 1)) * 0.5
            val line = SubtitleLine(left, top, end, bottom, chain.size, ink,
                coloredPrefixFraction(chain, pixels, width, left, end), confidence = confidence)
            if (accept(line)) lines.add(line)
            remaining.removeAll(chain.toHashSet())
        }
        // Competing chains in the same vertical band are fragments or background, not extra rows.
        val selected = ArrayList<SubtitleLine>()
        for (line in lines.sortedByDescending { it.glyphCount * it.confidence }) {
            if (selected.none {
                val overlap = minOf(it.bottom, line.bottom) - maxOf(it.top, line.top) + 1
                overlap > minOf(it.height, line.height) * 0.35
            }) selected.add(line)
        }
        return selected.sortedBy { it.top }
    }

    internal fun classify(
        lines: List<SubtitleLine>,
        isObjective: ((SubtitleLine) -> Boolean)? = null,
    ): SubtitleLayout {
        if (lines.isEmpty()) return SubtitleLayout(SubtitleLayoutKind.NONE, lines)
        val last = lines.last()
        val objective = isObjective?.invoke(last) ?: (lines.size > 1 &&
            last.height <= lines.maxOf { it.height } * OBJECTIVE_HEIGHT_RATIO &&
            last.width < lines.dropLast(1).maxOf { it.width })
        if (objective) {
            val marked = lines.dropLast(1) + last.copy(objective = true)
            val kind = if (lines.size == 1) SubtitleLayoutKind.SINGLE_LINE else SubtitleLayoutKind.DIALOGUE_WITH_OBJECTIVE
            return SubtitleLayout(kind, marked)
        }
        if (lines.size == 1) return SubtitleLayout(SubtitleLayoutKind.SINGLE_LINE, lines)
        if (lines.all { it.coloredPrefixFraction >= COLOR_PREFIX_THRESHOLD }) {
            return SubtitleLayout(SubtitleLayoutKind.TWO_SPEAKERS, lines)
        }
        return SubtitleLayout(SubtitleLayoutKind.ONE_PHRASE, lines)
    }

    private fun coloredPrefixFraction(
        cluster: List<SubtitleGlyph>,
        pixels: IntArray,
        width: Int,
        left: Int,
        right: Int,
    ): Double {
        val prefixRight = left + ((right - left + 1) * PREFIX_WIDTH_FRACTION).roundToInt()
        var total = 0
        var colored = 0
        for (glyph in cluster) {
            for (index in glyph.pixels) {
                val x = index % width
                if (x > prefixRight) continue
                total++
                val color = pixels[index]
                val red = color shr 16 and 255
                val green = color shr 8 and 255
                val blue = color and 255
                val high = maxOf(red, green, blue)
                val low = minOf(red, green, blue)
                if (high >= COLOR_MIN_BRIGHTNESS && high - low >= COLOR_MIN_CHROMA) colored++
            }
        }
        return if (total == 0) 0.0 else colored.toDouble() / total
    }

    private fun glyphCenter(glyph: SubtitleGlyph) = (glyph.top + glyph.bottom) / 2.0

    private fun glyphHeight(glyph: SubtitleGlyph) = glyph.bottom - glyph.top + 1

    private companion object {
        const val OBJECTIVE_HEIGHT_RATIO = 0.82
        const val PREFIX_WIDTH_FRACTION = 0.35
        const val COLOR_PREFIX_THRESHOLD = 0.05
        const val COLOR_MIN_BRIGHTNESS = 120
        const val COLOR_MIN_CHROMA = 30
    }
}
