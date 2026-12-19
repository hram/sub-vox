package dev.hram.subvox

import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.floor

internal data class PixelRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
}

internal data class Region(val x: Double, val y: Double, val w: Double, val h: Double) {
    init {
        require(x in 0.0..1.0 && y in 0.0..1.0 && w in MIN_EDGE..1.0 && h in MIN_EDGE..1.0
            && x + w <= 1.0 && y + h <= 1.0) { "Некорректная область субтитров" }
    }

    fun pixels(width: Int, height: Int) = PixelRect(
        floor(x * width).toInt(), floor(y * height).toInt(),
        ceil((x + w) * width).toInt().coerceAtMost(width),
        ceil((y + h) * height).toInt().coerceAtMost(height)
    )

    fun json() = JSONObject().put("x", x).put("y", y).put("w", w).put("h", h)

    companion object {
        const val MIN_EDGE = 0.02
        fun parse(json: JSONObject) = Region(
            (json.get("x") as Number).toDouble(), (json.get("y") as Number).toDouble(),
            (json.get("w") as Number).toDouble(), (json.get("h") as Number).toDouble()
        )
    }
}

