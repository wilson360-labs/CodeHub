package com.codehub.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import kotlin.math.min

/** Lightweight determinate/indeterminate rail for APK transfers. */
class NativeProgressRail(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bounds = RectF()
    private val density = resources.displayMetrics.density
    private var progress = -1f
    var trackColor: Int = 0xFF223A37.toInt()
    var indicatorColor: Int = 0xFF80DBCB.toInt()

    init {
        contentDescription = "Progreso de descarga"
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** A negative value shows a moving segment; otherwise the value is 0..100. */
    fun setProgress(value: Int) {
        progress = if (value < 0) -1f else value.coerceIn(0, 100) / 100f
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredHeight = (5f * density + .5f).toInt()
        setMeasuredDimension(
            resolveSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(desiredHeight, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val h = height.toFloat()
        if (width <= 0 || h <= 0f) return
        val radius = h / 2f
        bounds.set(0f, 0f, width.toFloat(), h)
        paint.color = trackColor
        canvas.drawRoundRect(bounds, radius, radius, paint)

        if (progress >= 0f) {
            bounds.right = width * progress
            paint.color = indicatorColor
            canvas.drawRoundRect(bounds, radius, radius, paint)
            return
        }

        val segmentWidth = min(width * .28f, 76f * density).coerceAtLeast(h * 2f)
        val cycle = width + segmentWidth
        val phase = (SystemClock.uptimeMillis() % 1_250L) / 1_250f
        val left = phase * cycle - segmentWidth
        canvas.save()
        canvas.clipRect(0f, 0f, width.toFloat(), h)
        paint.color = indicatorColor
        bounds.set(left, 0f, left + segmentWidth, h)
        canvas.drawRoundRect(bounds, radius, radius, paint)
        canvas.restore()
        if (isAttachedToWindow) postInvalidateOnAnimation()
    }
}
