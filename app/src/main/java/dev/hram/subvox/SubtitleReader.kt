package dev.hram.subvox

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File

/** All native OCR calls run on the OCR worker. */
internal class SubtitleReader(context: Context, profile: AlgorithmProfile) : AutoCloseable {
    private val core = SubtitleOcr(profile, AndroidOcrEngine(context.applicationContext))

    fun prepare() = core.prepare()

    fun read(frame: Bitmap, region: Region): String = core.read(BitmapPixelSource(frame), region)

    override fun close() = core.close()

    private class BitmapPixelSource(private val frame: Bitmap) : PixelSource {
        override val width get() = frame.width
        override val height get() = frame.height
        override fun regionPixels(left: Int, top: Int, width: Int, height: Int): IntArray {
            val pixels = IntArray(width * height)
            frame.getPixels(pixels, 0, width, left, top, width, height)
            return pixels
        }
    }

    private class AndroidOcrEngine(private val context: Context) : OcrEngine {
        private var api: TessBaseAPI? = null

        override fun prepare(profile: AlgorithmProfile) {
            if (api != null) return
            val settings = profile.ocr
            val directory = File(context.noBackupFilesDir, "ocr-v1")
            val data = File(directory, "tessdata/${settings.language}.traineddata")
            if (!data.isFile) {
                check(data.parentFile!!.isDirectory || data.parentFile!!.mkdirs())
                val temporary = File(data.parentFile, "${settings.language}.tmp")
                context.assets.open("tessdata/${settings.language}.traineddata").use { source ->
                    temporary.outputStream().use { source.copyTo(it) }
                }
                check(temporary.renameTo(data))
            }
            val engine = TessBaseAPI()
            try {
                check(engine.init(directory.absolutePath, settings.language)) { "Не удалось загрузить модель ${settings.language} OCR" }
                engine.setPageSegMode(pageSegMode(settings.pageSegMode))
                api = engine
            } catch (failure: Exception) {
                engine.recycle()
                throw failure
            }
        }

        override fun recognize(image: PixelFrame, targetWidth: Int, targetHeight: Int, padding: Int): OcrText {
            val engine = checkNotNull(api)
            val source = Bitmap.createBitmap(image.pixels, image.width, image.height, Bitmap.Config.ARGB_8888)
            val padded = Bitmap.createBitmap(targetWidth + padding * 2, targetHeight + padding * 2, Bitmap.Config.ARGB_8888)
            return try {
                Canvas(padded).apply {
                    drawColor(Color.WHITE)
                    drawBitmap(source, Rect(0, 0, image.width, image.height),
                        Rect(padding, padding, padding + targetWidth, padding + targetHeight), Paint(Paint.FILTER_BITMAP_FLAG))
                }
                engine.setImage(padded)
                OcrText(engine.utF8Text.orEmpty(), engine.meanConfidence())
            } finally {
                engine.clear()
                padded.recycle()
                source.recycle()
            }
        }

        override fun close() {
            api?.recycle()
            api = null
        }

        private fun pageSegMode(name: String): Int = when (name) {
            "single_block" -> TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK
            "single_line" -> TessBaseAPI.PageSegMode.PSM_SINGLE_LINE
            "single_word" -> TessBaseAPI.PageSegMode.PSM_SINGLE_WORD
            "sparse_text" -> TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT
            else -> error("Неизвестный pageSegMode: $name")
        }
    }
}
