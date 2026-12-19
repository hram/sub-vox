package dev.hram.subvox

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SubtitleReaderTest {
    @Test
    fun readsRussianOnlyInsideTheSelectedArea() {
        val frame = Bitmap.createBitmap(900, 420, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 58f; color = Color.WHITE }
        Canvas(frame).apply {
            drawColor(Color.BLACK)
            drawText("Эта строка вне области", 30f, 85f, paint)
            drawText("Мы уже почти дома", 30f, 325f, paint)
        }
        try {
            SubtitleReader(InstrumentationRegistry.getInstrumentation().targetContext).use { reader ->
                reader.prepare()
                assertEquals("Мы уже почти дома", reader.read(frame, Region(0.0, 0.55, 1.0, 0.4)))
            }
        } finally {
            frame.recycle()
        }
    }

    @Test
    fun repeatsOnlyAfterSubtitleDisappears() {
        val gate = SubtitleGate()
        val line = "Мы уже почти дома"
        assertNull(gate.accept(line))
        assertEquals(line, gate.accept(line))
        assertNull(gate.accept(line))
        repeat(3) { assertNull(gate.accept("")) }
        assertNull(gate.accept(line))
        assertEquals(line, gate.accept(line))
    }

    @Test
    fun toleratesOneChangingLetterInALongSubtitle() {
        val gate = SubtitleGate()
        val line = "Сегодня мы добрались до берега"
        val misread = "Сегодня мы добрапись до берега"
        assertNull(gate.accept(misread))
        assertEquals(line, gate.accept(line))
        assertNull(gate.accept(misread))
        assertNull(gate.accept(line))
    }

    @Test
    fun readsOutlinedTextAcrossLightAndDarkBackgrounds() {
        val frame = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(frame)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 25f }
        canvas.drawColor(0xffded8cb.toInt())
        paint.color = 0xff434044.toInt()
        canvas.drawRect(420f, 520f, 635f, 720f, paint)
        val line = "Сегодня мы добрались до берега"
        paint.color = Color.BLACK
        paint.strokeWidth = 3.5f
        paint.style = Paint.Style.STROKE
        canvas.drawText(line, 350f, 650f, paint)
        paint.color = Color.WHITE
        paint.style = Paint.Style.FILL
        canvas.drawText(line, 350f, 650f, paint)
        try {
            SubtitleReader(InstrumentationRegistry.getInstrumentation().targetContext).use { reader ->
                reader.prepare()
                val result = reader.read(frame, Region(0.25, 0.85, 0.46, 0.092))
                assertTrue(result, result.lowercase().contains("добрались до берега"))
            }
        } finally {
            frame.recycle()
        }
    }
}

