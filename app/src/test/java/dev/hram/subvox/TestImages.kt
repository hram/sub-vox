package dev.hram.subvox

import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min

internal object TestImages {
    class Image(val width: Int, val height: Int, val pixels: IntArray)

    fun readBmp(input: InputStream): Image {
        val data = input.readBytes()
        require(data.size >= 54 && data[0] == 'B'.code.toByte() && data[1] == 'M'.code.toByte()) { "Некорректный BMP" }
        val buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val offset = buffer.getInt(10)
        val width = buffer.getInt(18)
        val rawHeight = buffer.getInt(22)
        val bitsPerPixel = buffer.getShort(28).toInt() and 0xffff
        val compression = buffer.getInt(30)
        require(width > 0 && rawHeight != 0 && bitsPerPixel == 24 && compression == 0) {
            "Поддерживается только несжатый 24-битный BMP"
        }
        val bottomUp = rawHeight > 0
        val height = abs(rawHeight)
        val rowSize = (width * 3 + 3) / 4 * 4
        require(offset + rowSize * height <= data.size) { "BMP обрезан" }
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val sourceRow = if (bottomUp) height - 1 - y else y
            val rowStart = offset + sourceRow * rowSize
            for (x in 0 until width) {
                val index = rowStart + x * 3
                val blue = data[index].toInt() and 255
                val green = data[index + 1].toInt() and 255
                val red = data[index + 2].toInt() and 255
                pixels[y * width + x] = (0xff shl 24) or (red shl 16) or (green shl 8) or blue
            }
        }
        return Image(width, height, pixels)
    }

    fun writePaddedBmp(width: Int, height: Int, pixels: IntArray, targetWidth: Int, targetHeight: Int, padding: Int, file: File) {
        val outputWidth = targetWidth + padding * 2
        val outputHeight = targetHeight + padding * 2
        val output = IntArray(outputWidth * outputHeight) { 0xffffffff.toInt() }
        for (dy in 0 until targetHeight) {
            val sourceY = ((dy + 0.5) * height / targetHeight - 0.5).coerceIn(0.0, height - 1.0)
            val y0 = floor(sourceY).toInt()
            val y1 = min(y0 + 1, height - 1)
            val fy = sourceY - y0
            for (dx in 0 until targetWidth) {
                val sourceX = ((dx + 0.5) * width / targetWidth - 0.5).coerceIn(0.0, width - 1.0)
                val x0 = floor(sourceX).toInt()
                val x1 = min(x0 + 1, width - 1)
                val fx = sourceX - x0
                output[(dy + padding) * outputWidth + dx + padding] =
                    blend(pixels, width, x0, y0, x1, y1, fx, fy)
            }
        }
        val rowSize = (outputWidth * 3 + 3) / 4 * 4
        val imageSize = rowSize * outputHeight
        val fileSize = 54 + imageSize
        val data = ByteArray(fileSize)
        val header = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        header.put('B'.code.toByte()).put('M'.code.toByte())
        header.putInt(fileSize).putInt(0).putInt(54)
        header.putInt(40).putInt(outputWidth).putInt(outputHeight)
        header.putShort(1).putShort(24)
        header.putInt(0).putInt(imageSize)
        header.putInt(2835).putInt(2835).putInt(0).putInt(0)
        for (y in 0 until outputHeight) {
            val sourceRow = outputHeight - 1 - y
            var index = 54 + y * rowSize
            for (x in 0 until outputWidth) {
                val color = output[sourceRow * outputWidth + x]
                data[index++] = (color and 255).toByte()
                data[index++] = (color shr 8 and 255).toByte()
                data[index++] = (color shr 16 and 255).toByte()
            }
        }
        file.writeBytes(data)
    }

    private fun blend(pixels: IntArray, width: Int, x0: Int, y0: Int, x1: Int, y1: Int, fx: Double, fy: Double): Int {
        val topLeft = pixels[y0 * width + x0]
        val topRight = pixels[y0 * width + x1]
        val bottomLeft = pixels[y1 * width + x0]
        val bottomRight = pixels[y1 * width + x1]
        fun channel(shift: Int): Int {
            val top = ((topLeft shr shift) and 255) * (1 - fx) + ((topRight shr shift) and 255) * fx
            val bottom = ((bottomLeft shr shift) and 255) * (1 - fx) + ((bottomRight shr shift) and 255) * fx
            return (top * (1 - fy) + bottom * fy).toInt().coerceIn(0, 255)
        }
        return (0xff shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }
}
