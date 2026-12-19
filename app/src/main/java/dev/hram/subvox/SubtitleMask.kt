package dev.hram.subvox

import android.graphics.Bitmap
import android.graphics.Rect

/** Separate light glyph interiors from the black outline and from large bright areas. */
internal class SubtitleMask(frame: Bitmap, rect: Rect) {
    val width = rect.width()
    val height = rect.height()
    private val luma = ByteArray(width * height)
    private val pending = BooleanArray(luma.size)
    private val component = IntArray(luma.size)
    private val output = IntArray(luma.size)
    private val maxGlyph = (frame.height * 0.04).toInt().coerceIn(12, 72)

    init {
        frame.getPixels(output, 0, width, rect.left, rect.top, width, height)
        for (i in output.indices) {
            val color = output[i]
            val red = color shr 16 and 255
            val green = color shr 8 and 255
            val blue = color and 255
            luma[i] = ((77 * red + 150 * green + 29 * blue + 128) shr 8).toByte()
        }
    }

    fun at(threshold: Int): Bitmap? {
        for (i in luma.indices) pending[i] = (luma[i].toInt() and 255) >= threshold
        output.fill(-1)
        var ink = 0
        for (i in pending.indices) {
            if (pending[i]) ink += glyph(i)
        }
        return if (ink >= 12) Bitmap.createBitmap(output, width, height, Bitmap.Config.ARGB_8888) else null
    }

    private fun glyph(start: Int): Int {
        var left = start % width
        var right = left
        var top = start / width
        var bottom = top
        var size = 0
        fun enqueue(index: Int) {
            if (pending[index]) {
                pending[index] = false
                component[size++] = index
            }
        }
        enqueue(start)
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
        if (size < 2 || bottom - top >= maxGlyph || (right - left) * 5 >= maxGlyph * 8 ||
            left == 0 || top == 0 || right == width - 1 || bottom == height - 1
        ) return 0
        repeat(size) { output[component[it]] = 0xff000000.toInt() }
        return size
    }
}
