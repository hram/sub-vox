package dev.hram.subvox

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View

internal class RegionView(context: Context, private val onRegion: (Region) -> Unit) : View(context) {
    var frame: Bitmap? = null
        set(value) { field = value; invalidate() }
    var region: Region? = null
        set(value) { field = value; invalidate() }

    private val imageBounds = RectF()
    private val savedBounds = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var start: Pair<Double, Double>? = null
    private var selection: RectF? = null

    init {
        isClickable = true
        contentDescription = "Кадр камеры. Обведите область субтитров"
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.rgb(13, 16, 20))
        val bitmap = frame ?: return
        val scale = minOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
        val w = bitmap.width * scale
        val h = bitmap.height * scale
        imageBounds.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
        canvas.drawBitmap(bitmap, null, imageBounds, paint)
        val area = selection ?: region?.let {
            savedBounds.apply { set(it.x.toFloat(), it.y.toFloat(), (it.x + it.w).toFloat(), (it.y + it.h).toFloat()) }
        } ?: return
        val left = imageBounds.left + area.left * w
        val right = imageBounds.left + area.right * w
        val top = imageBounds.top + area.top * h
        val bottom = imageBounds.top + area.bottom * h
        paint.color = 0x66000000
        canvas.drawRect(imageBounds.left, imageBounds.top, imageBounds.right, top, paint)
        canvas.drawRect(imageBounds.left, bottom, imageBounds.right, imageBounds.bottom, paint)
        canvas.drawRect(imageBounds.left, top, left, bottom, paint)
        canvas.drawRect(right, top, imageBounds.right, bottom, paint)
        paint.color = 0xffc7fa67.toInt()
        paint.strokeWidth = 2 * resources.displayMetrics.density
        paint.style = Paint.Style.STROKE
        canvas.drawRect(left, top, right, bottom, paint)
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (frame == null || imageBounds.isEmpty) return false
        val x = ((event.x - imageBounds.left) / imageBounds.width()).toDouble().coerceIn(0.0, 1.0)
        val y = ((event.y - imageBounds.top) / imageBounds.height()).toDouble().coerceIn(0.0, 1.0)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!imageBounds.contains(event.x, event.y)) return false
                start = x to y
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                val (sx, sy) = start ?: return false
                val left = minOf(x, sx)
                val top = minOf(y, sy)
                val right = maxOf(x, sx)
                val bottom = maxOf(y, sy)
                selection = RectF(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    start = null
                    selection = null
                    val w = right - left
                    val h = bottom - top
                    if (w >= Region.MIN_EDGE && h >= Region.MIN_EDGE) onRegion(Region(left, top, w, h))
                    performClick()
                }
            }
            MotionEvent.ACTION_CANCEL -> { start = null; selection = null }
        }
        invalidate()
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

