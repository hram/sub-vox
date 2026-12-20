package dev.hram.subvox

import java.io.File
import kotlin.math.roundToInt

internal class TesseractCliEngine(
    private val tessdataDir: String,
    private val ompThreadLimit: Int? = null,
) : OcrEngine {
    private var language = "rus"
    private var pageSegMode = "6"

    override fun prepare(profile: AlgorithmProfile) {
        language = profile.ocr.language
        pageSegMode = when (profile.ocr.pageSegMode) {
            "single_block" -> "6"
            "single_line" -> "7"
            "single_word" -> "8"
            "sparse_text" -> "11"
            else -> error("Неизвестный pageSegMode: ${profile.ocr.pageSegMode}")
        }
        check(File(tessdataDir, "$language.traineddata").isFile) { "Нет модели $language в $tessdataDir" }
    }

    override fun recognize(image: PixelFrame, targetWidth: Int, targetHeight: Int, padding: Int): OcrText {
        val file = File.createTempFile("subvox-ocr-", ".bmp")
        try {
            TestImages.writePaddedBmp(image.width, image.height, image.pixels, targetWidth, targetHeight, padding, file)
            val builder = ProcessBuilder(
                "tesseract", file.absolutePath, "stdout",
                "-l", language, "--psm", pageSegMode, "--tessdata-dir", tessdataDir,
                "-c", "tessedit_create_tsv=1",
            )
            if (ompThreadLimit != null) builder.environment()["OMP_THREAD_LIMIT"] = ompThreadLimit.toString()
            val process = builder.start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            process.errorStream.bufferedReader().use { it.readText() }
            check(process.waitFor() == 0) { "tesseract завершился с ошибкой" }
            return parseTsv(output)
        } finally {
            file.delete()
        }
    }

    private fun parseTsv(output: String): OcrText {
        val lines = ArrayList<String>()
        val lineWords = ArrayList<String>()
        val confidences = ArrayList<Double>()
        var lineKey: String? = null
        output.lineSequence().drop(1).forEach { row ->
            val parts = row.split('\t')
            if (parts.size >= 12) {
                val word = parts[11].trim()
                if (word.isNotEmpty()) {
                    val key = parts.drop(1).take(4).joinToString("/")
                    if (lineKey != null && key != lineKey) {
                        lines.add(lineWords.joinToString(" "))
                        lineWords.clear()
                    }
                    lineKey = key
                    lineWords.add(word)
                    parts[10].toDoubleOrNull()?.let { confidences.add(it) }
                }
            }
        }
        if (lineWords.isNotEmpty()) lines.add(lineWords.joinToString(" "))
        val confidence = if (confidences.isEmpty()) 0 else confidences.average().roundToInt()
        return OcrText(lines.joinToString("\n"), confidence)
    }

    override fun close() = Unit
}
