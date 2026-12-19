package dev.hram.subvox

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.ImageProxy
import java.io.ByteArrayOutputStream

internal fun uprightBitmap(image: ImageProxy): Bitmap {
    val source = image.toBitmap()
    val rotation = image.imageInfo.rotationDegrees
    if (rotation == 0) return source
    val transform = Matrix().apply { setRotate(rotation.toFloat()) }
    return try {
        Bitmap.createBitmap(source, 0, 0, source.width, source.height, transform, false)
    } finally {
        source.recycle()
    }
}

internal fun Bitmap.toPreviewJpeg(): ByteArray = ByteArrayOutputStream().use { output ->
    check(compress(Bitmap.CompressFormat.JPEG, 75, output))
    output.toByteArray()
}
