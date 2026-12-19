package dev.hram.subvox

import android.content.Context
import org.json.JSONObject

internal data class AlgorithmProfile(
    val id: String,
    val title: String,
    val description: String,
    val ocr: Ocr,
    val mask: Mask,
    val gate: Gate,
    val camera: Camera,
) {
    data class Ocr(
        val language: String,
        val pageSegMode: String,
        val scaleWidth: Float,
        val maxScale: Float,
        val padding: Int,
        val maxCharacters: Int,
    ) {
        init {
            require(language.isNotBlank()) { "Не указан язык OCR" }
            require(pageSegMode.isNotBlank()) { "Не указан режим сегментации OCR" }
            require(scaleWidth > 0f && scaleWidth.isFinite()) { "scaleWidth должен быть положительным" }
            require(maxScale > 0f && maxScale.isFinite()) { "maxScale должен быть положительным" }
            require(padding >= 0) { "padding не может быть отрицательным" }
            require(maxCharacters > 0) { "maxCharacters должен быть положительным" }
        }

        fun json() = JSONObject()
            .put("language", language).put("pageSegMode", pageSegMode)
            .put("scaleWidth", scaleWidth).put("maxScale", maxScale).put("padding", padding)
            .put("maxCharacters", maxCharacters)
    }

    data class Mask(
        val maxGlyphRatio: Double,
        val maxGlyphMin: Int,
        val maxGlyphMax: Int,
        val maxWidthFactor: Double,
        val channel: String,
        val highThreshold: Int,
        val lowThreshold: Int,
        val smallComponentHeight: Int,
        val minComponentPixels: Int,
        val minInkPixels: Int,
    ) {
        init {
            require(maxGlyphRatio > 0.0 && maxGlyphRatio.isFinite()) { "maxGlyphRatio должен быть положительным" }
            require(maxGlyphMin > 0) { "maxGlyphMin должен быть положительным" }
            require(maxGlyphMax >= maxGlyphMin) { "maxGlyphMax не может быть меньше maxGlyphMin" }
            require(maxWidthFactor > 0.0 && maxWidthFactor.isFinite()) { "maxWidthFactor должен быть положительным" }
            require(channel in setOf("max", "luma")) { "channel должен быть max или luma" }
            require(highThreshold in 0..255 && lowThreshold in 0..255) { "Пороги маски должны быть в диапазоне 0..255" }
            require(highThreshold >= lowThreshold) { "highThreshold не может быть меньше lowThreshold" }
            require(smallComponentHeight >= 0) { "smallComponentHeight не может быть отрицательным" }
            require(minComponentPixels >= 1) { "minComponentPixels должен быть положительным" }
            require(minInkPixels >= 0) { "minInkPixels не может быть отрицательным" }
        }

        fun json() = JSONObject()
            .put("maxGlyphRatio", maxGlyphRatio).put("maxGlyphMin", maxGlyphMin)
            .put("maxGlyphMax", maxGlyphMax).put("maxWidthFactor", maxWidthFactor)
            .put("channel", channel)
            .put("highThreshold", highThreshold).put("lowThreshold", lowThreshold)
            .put("smallComponentHeight", smallComponentHeight)
            .put("minComponentPixels", minComponentPixels).put("minInkPixels", minInkPixels)
    }

    data class Gate(
        val consecutiveReadings: Int,
        val blankFramesToReset: Int,
        val minFuzzyLength: Int,
        val editDistanceDivisor: Int,
        val maxEditDistance: Int,
    ) {
        init {
            require(consecutiveReadings >= 1) { "consecutiveReadings должен быть положительным" }
            require(blankFramesToReset >= 1) { "blankFramesToReset должен быть положительным" }
            require(minFuzzyLength >= 2) { "minFuzzyLength должен быть не меньше 2" }
            require(editDistanceDivisor >= 1) { "editDistanceDivisor должен быть положительным" }
            require(maxEditDistance >= 0) { "maxEditDistance не может быть отрицательным" }
        }

        fun json() = JSONObject()
            .put("consecutiveReadings", consecutiveReadings)
            .put("blankFramesToReset", blankFramesToReset)
            .put("minFuzzyLength", minFuzzyLength)
            .put("editDistanceDivisor", editDistanceDivisor)
            .put("maxEditDistance", maxEditDistance)
    }

    data class Camera(
        val analysisWidth: Int,
        val analysisHeight: Int,
        val frameIntervalMs: Long,
        val minFrameIntervalMs: Long,
        val readIntervalMs: Long,
    ) {
        init {
            require(analysisWidth > 0 && analysisHeight > 0) { "Размер кадра анализа должен быть положительным" }
            require(frameIntervalMs > 0) { "frameIntervalMs должен быть положительным" }
            require(minFrameIntervalMs >= 0) { "minFrameIntervalMs не может быть отрицательным" }
            require(readIntervalMs > 0) { "readIntervalMs должен быть положительным" }
        }

        fun json() = JSONObject()
            .put("analysisWidth", analysisWidth).put("analysisHeight", analysisHeight)
            .put("frameIntervalMs", frameIntervalMs).put("minFrameIntervalMs", minFrameIntervalMs)
            .put("readIntervalMs", readIntervalMs)
    }

    fun json() = JSONObject()
        .put("id", id).put("title", title).put("description", description)
        .put("ocr", ocr.json()).put("mask", mask.json())
        .put("gate", gate.json()).put("camera", camera.json())

    companion object {
        const val DEFAULT_ID = "gta6"
        private const val ASSET_DIR = "profiles"

        fun load(context: Context, id: String = DEFAULT_ID): AlgorithmProfile {
            require(id.matches(Regex("[a-z0-9_-]+"))) { "Некорректный идентификатор профиля: $id" }
            val raw = context.assets.open("$ASSET_DIR/$id.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val profile = parse(JSONObject(raw))
            require(profile.id == id) { "Профиль $id содержит другой идентификатор: ${profile.id}" }
            return profile
        }

        fun parse(input: JSONObject): AlgorithmProfile {
            val ocr = input.requireSection("ocr")
            val mask = input.requireSection("mask")
            val gate = input.requireSection("gate")
            val camera = input.requireSection("camera")
            return AlgorithmProfile(
                id = input.getString("id"),
                title = input.getString("title"),
                description = input.optString("description"),
                ocr = Ocr(
                    language = ocr.getString("language"),
                    pageSegMode = ocr.getString("pageSegMode"),
                    scaleWidth = ocr.getDouble("scaleWidth").toFloat(),
                    maxScale = ocr.getDouble("maxScale").toFloat(),
                    padding = ocr.getInt("padding"),
                    maxCharacters = ocr.getInt("maxCharacters"),
                ),
                mask = Mask(
                    maxGlyphRatio = mask.getDouble("maxGlyphRatio"),
                    maxGlyphMin = mask.getInt("maxGlyphMin"),
                    maxGlyphMax = mask.getInt("maxGlyphMax"),
                    maxWidthFactor = mask.getDouble("maxWidthFactor"),
                    channel = mask.getString("channel"),
                    highThreshold = mask.getInt("highThreshold"),
                    lowThreshold = mask.getInt("lowThreshold"),
                    smallComponentHeight = mask.getInt("smallComponentHeight"),
                    minComponentPixels = mask.getInt("minComponentPixels"),
                    minInkPixels = mask.getInt("minInkPixels"),
                ),
                gate = Gate(
                    consecutiveReadings = gate.getInt("consecutiveReadings"),
                    blankFramesToReset = gate.getInt("blankFramesToReset"),
                    minFuzzyLength = gate.getInt("minFuzzyLength"),
                    editDistanceDivisor = gate.getInt("editDistanceDivisor"),
                    maxEditDistance = gate.getInt("maxEditDistance"),
                ),
                camera = Camera(
                    analysisWidth = camera.getInt("analysisWidth"),
                    analysisHeight = camera.getInt("analysisHeight"),
                    frameIntervalMs = camera.getLong("frameIntervalMs"),
                    minFrameIntervalMs = camera.getLong("minFrameIntervalMs"),
                    readIntervalMs = camera.getLong("readIntervalMs"),
                ),
            )
        }

        private fun JSONObject.requireSection(name: String): JSONObject =
            requireNotNull(optJSONObject(name)) { "В профиле отсутствует секция $name" }
    }
}
