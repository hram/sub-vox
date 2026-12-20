package dev.hram.subvox

import kotlin.math.roundToInt

internal data class PixelFrame(val width: Int, val height: Int, val pixels: IntArray)

internal interface PixelSource {
    val width: Int
    val height: Int
    fun regionPixels(left: Int, top: Int, width: Int, height: Int): IntArray
}

internal data class OcrText(val text: String, val confidence: Int)

internal interface OcrEngine : AutoCloseable {
    fun prepare(profile: AlgorithmProfile)
    fun recognize(image: PixelFrame, targetWidth: Int, targetHeight: Int, padding: Int): OcrText
    override fun close()
}

internal class SubtitleOcr(
    private val profile: AlgorithmProfile,
    private val engine: OcrEngine,
    private val allowRawFallback: Boolean = true,
) : AutoCloseable {
    private val settings = profile.ocr

    fun prepare() = engine.prepare(profile)

    fun read(frame: PixelSource, region: Region): String = readDetailed(frame, region)?.text.orEmpty()

    fun readDetailed(frame: PixelSource, region: Region): OcrText? =
        readDetailed(frame, region.pixels(frame.width, frame.height))

    fun readDetailed(frame: PixelSource, rect: PixelRect): OcrText? {
        val width = rect.width
        val height = rect.height
        val pixels = frame.regionPixels(rect.left, rect.top, width, height)
        val mask = SubtitleMask(frame.height, width, height, pixels, profile).build()
        val masked = recognize(mask)
        if (masked != null || !allowRawFallback) return masked
        return recognize(PixelFrame(width, height, pixels))
    }

    private fun recognize(bitmap: PixelFrame?): OcrText? {
        if (bitmap == null) return null
        val scale = (settings.scaleWidth / bitmap.width).coerceAtMost(settings.maxScale)
        val width = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
        val height = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
        val output = engine.recognize(bitmap, width, height, settings.padding)
        val normalized = output.text.lines()
            .map { it.replace(Regex("[\\t ]+"), " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
        val text = normalized.trimStart {
            !it.isLetterOrDigit() && it !in "—–-«\""
        }.take(settings.maxCharacters)
        val letters = text.count { it in 'А'..'я' || it == 'Ё' || it == 'ё' }
        return if (letters >= 2) OcrText(text, output.confidence) else null
    }

    override fun close() = engine.close()
}
