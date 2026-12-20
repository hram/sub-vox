package dev.hram.subvox

import kotlin.math.abs
import kotlin.math.roundToInt

internal data class SubtitleRegionDetection(
    val region: PixelRect,
    val layout: SubtitleLayout,
)

/** One tracker per capture session. Call update in frame order. All returned coordinates are absolute. */
internal class SubtitleRegionTracker(profile: AlgorithmProfile, private val hint: Region) {
    private data class Row(var line: SubtitleLine, var lastFrame: Long)

    private val analyzer = SubtitleLayoutAnalyzer(profile)
    private val rows = ArrayList<Row>()
    private val recentBounds = ArrayDeque<PixelRect>()
    private var frameNumber = 0L
    private var size = 0 to 0
    private var learned: PixelRect? = null

    /** A bounded search stays open around the hint even after the output region shrinks. */
    fun searchRect(width: Int, height: Int): PixelRect {
        val seed = hint.pixels(width, height)
        val center = (hint.x + hint.w / 2).coerceIn(0.35, 0.65) * width
        val horizontal = (width * 0.39).roundToInt()
        val vertical = (height * 0.16).roundToInt()
        return PixelRect(
            minOf(seed.left, center.roundToInt() - horizontal, width / 9).coerceAtLeast(0),
            minOf(seed.top - vertical, (height * 0.75).roundToInt()).coerceAtLeast(0),
            maxOf(seed.right, center.roundToInt() + horizontal, width - width / 9).coerceAtMost(width),
            height,
        )
    }

    fun update(frame: PixelSource): SubtitleRegionDetection {
        val width = frame.width
        val height = frame.height
        if (size != (width to height)) {
            size = width to height
            rows.clear()
            recentBounds.clear()
            learned = null
        }
        frameNumber++
        rows.removeAll { frameNumber - it.lastFrame > 2 }
        val search = searchRect(width, height)
        val pixels = frame.regionPixels(search.left, search.top, search.width, search.height)
        val candidates = analyzer.analyzePixels(height, search.width, search.height, pixels) { line ->
            val center = (centerX(line) + search.left) / width
            val baseline = centerY(line) + search.top
            isNearSubtitleCenter(center) && hasEnoughSupport(line, center, baseline, height)
        }.lines
            .map { it.copy(left = it.left + search.left, right = it.right + search.left,
                top = it.top + search.top, bottom = it.bottom + search.top, objective = false) }

        val confirmed = ArrayList<SubtitleLine>()
        val observedBounds = ArrayList<PixelRect>()
        val previous = rows.toMutableList()
        for (line in candidates) {
            val row = previous.filter {
                abs(centerY(it.line) - centerY(line)) <= maxOf(3.0, minOf(it.line.height, line.height) * 0.55) &&
                    abs(centerX(it.line) - centerX(line)) <= width * 0.065
            }.minByOrNull { abs(centerY(it.line) - centerY(line)) }
            if (row == null) {
                rows.add(Row(line, frameNumber))
            } else {
                previous.remove(row)
                // Both observations must support an expansion of an edge.
                val left = maxOf(row.line.left, line.left)
                val top = maxOf(row.line.top, line.top)
                val right = minOf(row.line.right, line.right) + 1
                val bottom = minOf(row.line.bottom, line.bottom) + 1
                if (left < right && top < bottom) observedBounds.add(PixelRect(left, top, right, bottom))
                row.line = line
                row.lastFrame = frameNumber
                confirmed.add(line)
            }
        }

        if (observedBounds.isNotEmpty()) {
            val margin = (height * 0.012).roundToInt().coerceAtLeast(2)
            recentBounds.addLast(PixelRect(
                (observedBounds.minOf { it.left } - margin).coerceAtLeast(search.left),
                (observedBounds.minOf { it.top } - margin).coerceAtLeast(search.top),
                (observedBounds.maxOf { it.right } + margin).coerceAtMost(search.right),
                (observedBounds.maxOf { it.bottom } + margin).coerceAtMost(search.bottom),
            ))
            if (recentBounds.size > 24) recentBounds.removeFirst()
            learned = PixelRect(recentBounds.minOf { it.left }, recentBounds.minOf { it.top },
                recentBounds.maxOf { it.right }, recentBounds.maxOf { it.bottom })
        }
        val layout = analyzer.classify(confirmed) { centerY(it) >= height * 0.94 }
        return SubtitleRegionDetection(learned ?: hint.pixels(width, height), layout)
    }

    private fun isNearSubtitleCenter(center: Double): Boolean {
        val hintCenter = hint.x + hint.w / 2
        // GTA places subtitles centrally. Allow an off-center camera/hint without tracking side HUD.
        return center in 0.28..0.72 &&
            (abs(center - 0.5) <= 0.095 || abs(center - hintCenter) <= 0.085)
    }

    private fun hasEnoughSupport(line: SubtitleLine, center: Double, baseline: Double, height: Int): Boolean {
        if (line.confidence >= 0.64) return true
        // A short reply can have fewer glyphs. Require the usual lower band or a known baseline.
        val knownBaseline = baseline >= height * 0.86 || rows.any {
            it.line.confidence >= 0.64 && abs(centerY(it.line) - baseline) <= line.height * 0.55
        }
        return line.glyphCount <= 4 && line.confidence >= 0.54 &&
            line.width in line.height..(4 * line.height) && abs(center - 0.5) <= 0.028 && knownBaseline
    }

    private fun centerX(line: SubtitleLine) = (line.left + line.right) / 2.0
    private fun centerY(line: SubtitleLine) = (line.top + line.bottom) / 2.0
}
