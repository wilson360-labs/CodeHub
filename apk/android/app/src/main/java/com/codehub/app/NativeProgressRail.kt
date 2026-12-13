package com.codehub.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.min
import kotlin.math.sin

/**
 * Barra de descarga de APK con efecto wave: avance suave interpolado, borde de avance ondulado,
 * brillo que recorre la parte llena y pulso al llegar a 100%. Se anima con el reloj del sistema
 * (uptimeMillis), así que NO depende de la escala de animaciones del dispositivo.
 */
class NativeProgressRail(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bounds = RectF()
    private val path = Path()
    private val density = resources.displayMetrics.density
    private var target = -1f
    private var shown = 0f
    private var lastFrame = 0L
    private var doneAt = 0L
    var trackColor: Int = 0xFF223A37.toInt()
    var indicatorColor: Int = 0xFF80DBCB.toInt()

    init {
        contentDescription = "Progreso de descarga"
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** A negative value shows a moving segment; otherwise the value is 0..100. */
    fun setProgress(value: Int) {
        val next = if (value < 0) -1f else value.coerceIn(0, 100) / 100f
        if (next >= 1f && target < 1f) doneAt = SystemClock.uptimeMillis()
        if (next >= 0f && target < 0f) shown = 0f
        target = next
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
        val w = width.toFloat()
        val radius = h / 2f
        val now = SystemClock.uptimeMillis()
        bounds.set(0f, 0f, w, h)
        paint.shader = null
        paint.color = trackColor
        canvas.drawRoundRect(bounds, radius, radius, paint)

        if (target >= 0f) {
            val dt = if (lastFrame == 0L) 16f else min(now - lastFrame, 50L).toFloat()
            lastFrame = now
            // avance suave tipo resorte amortiguado, independiente del ritmo de llegada de bytes
            shown += (target - shown) * (1f - Math.pow(.992, dt.toDouble()).toFloat())
            if (target - shown < .0008f) shown = target
            val fillW = (w * shown).coerceAtLeast(0f)
            if (fillW > 0f) {
                val amp = h * .22f * (if (shown >= 1f) 0f else 1f)
                val phase = (now % 900L) / 900f * (Math.PI * 2).toFloat()
                canvas.save()
                path.reset()
                path.addRoundRect(bounds, radius, radius, Path.Direction.CW)
                canvas.clipPath(path)
                // cuerpo con borde ondulado
                path.reset()
                path.moveTo(0f, 0f)
                path.lineTo(fillW - h, 0f)
                val steps = 8
                for (i in 0..steps) {
                    val y = h * i / steps
                    val x = fillW - h * .45f + amp * sin(phase + y / h * 5f) + h * .45f
                    path.lineTo(minOf(x, fillW + amp), y)
                }
                path.lineTo(0f, h)
                path.close()
                paint.color = indicatorColor
                canvas.drawPath(path, paint)
                // brillo que recorre la parte llena
                val sw = maxOf(h * 6f, 40f * density)
                val sx = ((now % 1400L) / 1400f) * (fillW + sw) - sw
                shinePaint.shader = LinearGradient(
                    sx, 0f, sx + sw, 0f,
                    intArrayOf(0x00FFFFFF, 0x66FFFFFF, 0x00FFFFFF), null, Shader.TileMode.CLAMP,
                )
                canvas.drawRect(0f, 0f, fillW, h, shinePaint)
                canvas.restore()
            }
            if (doneAt != 0L) {
                val t = (now - doneAt) / 520f
                if (t < 1f) {
                    paint.color = indicatorColor
                    paint.alpha = (110 * (1f - t)).toInt()
                    val grow = h * 1.6f * t
                    bounds.set(-grow, -grow, w + grow, h + grow)
                    canvas.drawRoundRect(bounds, radius + grow, radius + grow, paint)
                    paint.alpha = 255
                }
            }
            val busy = shown < target || target < 1f || (doneAt != 0L && now - doneAt < 520L)
            if (isAttachedToWindow && busy) postInvalidateOnAnimation()
            return
        }

        val segmentWidth = min(w * .28f, 76f * density).coerceAtLeast(h * 2f)
        val cycle = w + segmentWidth
        val phase = (now % 1_250L) / 1_250f
        val left = phase * cycle - segmentWidth
        canvas.save()
        canvas.clipRect(0f, 0f, w, h)
        paint.color = indicatorColor
        bounds.set(left, 0f, left + segmentWidth, h)
        canvas.drawRoundRect(bounds, radius, radius, paint)
        canvas.restore()
        if (isAttachedToWindow) postInvalidateOnAnimation()
    }
}
