package dev.hram.subvox

import kotlin.math.roundToInt

internal class SubtitleGlyph(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val ink: Int,
    val pixels: IntArray,
)

/**
 * Extracts subtitle glyphs with hysteresis thresholding:
 * bright cores seed components, then grow through connected pixels above the low threshold.
 * This keeps glyph anti-aliasing while rejecting large background areas and coloured fills.
 */
internal class SubtitleMask(
    frameHeight: Int,
    val width: Int,
    val height: Int,
    regionPixels: IntArray,
    profile: AlgorithmProfile,
) {
    private class Piece(
        val pixels: IntArray,
        val size: Int,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    ) {
        fun contains(other: Piece) =
            left <= other.left && top <= other.top && right >= other.right && bottom >= other.bottom && size > other.size
    }

    private val brightness = ByteArray(width * height)
    private val candidate = BooleanArray(brightness.size)
    private val seed = BooleanArray(brightness.size)
    private val visited = BooleanArray(brightness.size)
    private val component = IntArray(brightness.size)
    private var cachedPieces: List<Piece>? = null
    private val settings = profile.mask
    private val maxGlyph = (frameHeight * settings.maxGlyphRatio).toInt()
        .coerceIn(settings.maxGlyphMin, settings.maxGlyphMax)
    private val maxGlyphWidth = maxGlyph * settings.maxWidthFactor

    init {
        require(regionPixels.size == width * height) { "Размер области не совпадает с пикселями кадра" }
        for (i in brightness.indices) {
            val color = regionPixels[i]
            val red = color shr 16 and 255
            val green = color shr 8 and 255
            val blue = color and 255
            val value = if (settings.channel == "max") {
                maxOf(red, green, blue)
            } else {
                (77 * red + 150 * green + 29 * blue + 128) shr 8
            }
            brightness[i] = value.toByte()
            candidate[i] = value >= settings.lowThreshold
            seed[i] = value >= settings.highThreshold
        }
    }

    fun glyphs(): List<SubtitleGlyph> {
        val pieces = keptPieces()
        if (pieces.sumOf { it.size } < settings.minInkPixels) return emptyList()
        return pieces.map { SubtitleGlyph(it.left, it.top, it.right, it.bottom, it.size, it.pixels) }
    }

    fun build(): PixelFrame? {
        val kept = keptPieces()
        val ink = kept.sumOf { it.size }
        if (ink < settings.minInkPixels) return null
        val output = IntArray(brightness.size) { -1 }
        val range = (255 - settings.lowThreshold).coerceAtLeast(1).toDouble()
        for (piece in kept) {
            val solid = piece.bottom - piece.top + 1 <= settings.smallComponentHeight
            for (index in piece.pixels) {
                val gray = if (solid) 0 else {
                    val level = brightness[index].toInt() and 255
                    val value = 255 - (level - settings.lowThreshold) * 255.0 / range
                    value.roundToInt().coerceIn(0, 255)
                }
                output[index] = (0xff shl 24) or (gray shl 16) or (gray shl 8) or gray
            }
        }
        return PixelFrame(width, height, output)
    }

    private fun keptPieces(): List<Piece> {
        cachedPieces?.let { return it }
        val pieces = ArrayList<Piece>()
        for (start in candidate.indices) {
            if (seed[start] && !visited[start]) collect(start)?.let(pieces::add)
        }
        if (pieces.isEmpty()) {
            cachedPieces = emptyList()
            return emptyList()
        }
        pieces.sortByDescending { it.size }
        val kept = ArrayList<Piece>()
        for (piece in pieces) {
            if (kept.any { it.contains(piece) }) continue
            kept.add(piece)
        }
        cachedPieces = kept
        return kept
    }

    private fun collect(start: Int): Piece? {
        var left = start % width
        var right = left
        var top = start / width
        var bottom = top
        var size = 0
        fun enqueue(index: Int) {
            if (candidate[index] && !visited[index]) {
                visited[index] = true
                component[size++] = index
            }
        }
        visited[start] = true
        component[size++] = start
        var next = 0
        while (next < size) {
            val index = component[next++]
            val x = index % width
            val y = index / width
            left = minOf(left, x)
            right = maxOf(right, x)
            top = minOf(top, y)
            bottom = maxOf(bottom, y)
            if (x > 0) enqueue(index - 1)
            if (x < width - 1) enqueue(index + 1)
            if (y > 0) enqueue(index - width)
            if (y < height - 1) enqueue(index + width)
        }
        if (size < settings.minComponentPixels || bottom - top >= maxGlyph || right - left >= maxGlyphWidth ||
            left == 0 || top == 0 || right == width - 1 || bottom == height - 1
        ) return null
        return Piece(component.copyOf(size), size, left, top, right, bottom)
    }
}
