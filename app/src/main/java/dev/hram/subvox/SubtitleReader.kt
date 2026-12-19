package dev.hram.subvox

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import kotlin.math.roundToInt

/** All native OCR calls run on the OCR worker. */
internal class SubtitleReader(context: Context) : AutoCloseable {
    private data class Reading(val text: String, val confidence: Int, val letterCount: Int) {
        val score get() = confidence + minOf(letterCount, 40) / 2
        val strong get() = confidence >= 85 && letterCount >= 6
    }
    private val context = context.applicationContext
    private var engine: TessBaseAPI? = null

    fun prepare() {
        if (engine != null) return
        val directory = File(context.noBackupFilesDir, "ocr-v1")
        val data = File(directory, "tessdata/rus.traineddata")
        if (!data.isFile) {
            check(data.parentFile!!.isDirectory || data.parentFile!!.mkdirs())
            val temporary = File(data.parentFile, "rus.tmp")
            context.assets.open("tessdata/rus.traineddata").use { source ->
                temporary.outputStream().use { source.copyTo(it) }
            }
            check(temporary.renameTo(data))
        }
        val api = TessBaseAPI()
        try {
            check(api.init(directory.absolutePath, "rus")) { "Не удалось загрузить модель русского OCR" }
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK)
            engine = api
        } catch (failure: Exception) {
            api.recycle()
            throw failure
        }
    }

    fun read(frame: Bitmap, region: Region): String {
        val api = checkNotNull(engine)
        val rect = region.pixels(frame.width, frame.height)
        val mask = SubtitleMask(frame, rect)
        var best: Reading? = null
        for (threshold in intArrayOf(160, 205, 145)) {
            val image = mask.at(threshold) ?: continue
            val result = try {
                recognize(api, image, Rect(0, 0, image.width, image.height))
            } finally {
                image.recycle()
            }
            if (result != null && result.score > (best?.score ?: 0)) best = result
            if (best?.strong == true) return best.text
        }
        val raw = recognize(api, frame, rect)
        if (raw != null && raw.score > (best?.score ?: 0)) best = raw
        return best?.text.orEmpty()
    }

    private fun recognize(api: TessBaseAPI, bitmap: Bitmap, rect: Rect): Reading? {
        val scale = (2400f / rect.width()).coerceAtMost(2f)
        val width = (rect.width() * scale).roundToInt().coerceAtLeast(1)
        val height = (rect.height() * scale).roundToInt().coerceAtLeast(1)
        val padded = Bitmap.createBitmap(width + 24, height + 24, Bitmap.Config.ARGB_8888)
        return try {
            Canvas(padded).apply {
                drawColor(Color.WHITE)
                drawBitmap(bitmap, rect, Rect(12, 12, 12 + width, 12 + height), Paint(Paint.FILTER_BITMAP_FLAG))
            }
            api.setImage(padded)
            val text = api.utF8Text.orEmpty().replace(Regex("\\s+"), " ").trim().trimStart {
                !it.isLetterOrDigit() && it !in "—–-«\""
            }.take(400)
            val letters = text.count { it in 'А'..'я' || it == 'Ё' || it == 'ё' }
            if (letters >= 2) Reading(text, api.meanConfidence(), letters) else null
        } finally {
            api.clear()
            padded.recycle()
        }
    }

    override fun close() {
        engine?.recycle()
        engine = null
    }
}

