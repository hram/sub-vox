package dev.hram.subvox

import kotlin.math.roundToInt

/** Reads each confirmed row independently, leaving the tracker and OCR engine reusable. */
internal class SubtitleLineOcr(profile: AlgorithmProfile, engine: OcrEngine) : AutoCloseable {
    private val reader = SubtitleOcr(profile.copy(ocr = profile.ocr.copy(
        pageSegMode = "single_line",
        maxScale = maxOf(3f, profile.ocr.maxScale),
    )), engine)

    fun prepare() = reader.prepare()

    fun read(frame: PixelSource, lines: List<SubtitleLine>, search: PixelRect): List<OcrText?> =
        lines.mapIndexed { index, line ->
            // A weak first or last glyph may lie just beyond the detector's box.
            val sidePadding = (line.height * 1.15).roundToInt().coerceAtLeast(4)
            val verticalPadding = (line.height * 0.23).roundToInt().coerceAtLeast(2)
            val before = lines.getOrNull(index - 1)
            val after = lines.getOrNull(index + 1)
            val top = if (before == null) search.top else maxOf(search.top, (before.bottom + line.top + 1) / 2)
            val bottom = if (after == null) search.bottom else minOf(search.bottom, (line.bottom + after.top + 1) / 2)
            val crop = PixelRect(
                (line.left - sidePadding).coerceAtLeast(search.left),
                minOf(line.top, maxOf(top, line.top - verticalPadding)),
                (line.right + 1 + sidePadding).coerceAtMost(search.right),
                maxOf(line.bottom + 1, minOf(bottom, line.bottom + 1 + verticalPadding)),
            )
            reader.readDetailed(frame, crop)
        }

    override fun close() = reader.close()
}
