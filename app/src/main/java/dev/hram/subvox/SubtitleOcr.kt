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

internal class SubtitleOcr(private val profile: AlgorithmProfile, private val engine: OcrEngine) : AutoCloseable {
    private val settings = profile.ocr

    fun prepare() = engine.prepare(profile)

    fun read(frame: PixelSource, region: Region): String {
        val rect = region.pixels(frame.width, frame.height)
        val width = rect.width
        val height = rect.height
        val pixels = frame.regionPixels(rect.left, rect.top, width, height)
        val mask = SubtitleMask(frame.height, width, height, pixels, profile).build()
        return recognize(mask) ?: recognize(PixelFrame(width, height, pixels)).orEmpty()
    }

    private fun recognize(bitmap: PixelFrame?): String? {
        if (bitmap == null) return null
        val scale = (settings.scaleWidth / bitmap.width).coerceAtMost(settings.maxScale)
        val width = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
        val height = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
        val output = engine.recognize(bitmap, width, height, settings.padding)
        val text = output.text.replace(Regex("\\s+"), " ").trim().trimStart {
            !it.isLetterOrDigit() && it !in "—–-«\""
        }.take(settings.maxCharacters)
        val letters = text.count { it in 'А'..'я' || it == 'Ё' || it == 'ё' }
        return if (letters >= 2) text else null
    }

    override fun close() = engine.close()
}
