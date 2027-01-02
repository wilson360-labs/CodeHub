package com.codehub.app.weather

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.View
import android.view.animation.DecelerateInterpolator

/** Recorrido del sol entre el amanecer y el atardecer. Horas en formato HH:mm. */
class SunArcView(
    context: Context,
    private val sunrise: String,
    private val sunset: String,
    now: String,
    private val p: WeatherDesign.Palette,
    private val animate: Boolean,
) : View(context) {
    private val d = resources.displayMetrics.density
    private val target: Float
    private val daytime: Boolean
    private var progress = 0f
    private var animator: ValueAnimator? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12f * resources.displayMetrics.scaledDensity }

    init {
        fun minutes(v: String) = v.substringBefore(':').toIntOrNull()?.times(60)?.plus(v.substringAfter(':').toIntOrNull() ?: 0) ?: 0
        val a = minutes(sunrise); val b = minutes(sunset); val n = minutes(now)
        target = ((n - a).toFloat() / (b - a).coerceAtLeast(1)).coerceIn(0f, 1f)
        daytime = n in a until b
        progress = if (animate) 0f else target
        contentDescription = "Amanecer $sunrise, atardecer $sunset"
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animate) return
        animator = ValueAnimator.ofFloat(0f, target).apply {
            duration = 1400L; startDelay = 300L
            interpolator = DecelerateInterpolator()
            addUpdateListener { progress = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() { animator?.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        val left = 20f * d; val right = width - 20f * d
        val base = height - 24f * d
        val arc = RectF(left, 14f * d, right, base * 2 - 14f * d)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 2f * d
        paint.color = p.muted; paint.alpha = 110
        paint.pathEffect = DashPathEffect(floatArrayOf(5f * d, 5f * d), 0f)
        canvas.drawArc(arc, 180f, 180f, false, paint)
        paint.pathEffect = null
        paint.color = 0xFFFFD36A.toInt(); paint.strokeWidth = 3f * d
        canvas.drawArc(arc, 180f, 180f * progress, false, paint)
        paint.color = p.glassBorder; paint.strokeWidth = d
        canvas.drawLine(0f, base, width.toFloat(), base, paint)

        val angle = Math.toRadians(180.0 + 180.0 * progress)
        val x = arc.centerX() + (arc.width() / 2f) * kotlin.math.cos(angle).toFloat()
        val y = arc.centerY() + (arc.height() / 2f) * kotlin.math.sin(angle).toFloat()
        paint.style = Paint.Style.FILL
        paint.color = 0xFFFFD36A.toInt()
        if (daytime) { paint.alpha = 70; canvas.drawCircle(x, y, 13f * d, paint) }
        paint.alpha = if (daytime) 255 else 110
        canvas.drawCircle(x, y, 7f * d, paint)

        label.color = p.text
        label.textAlign = Paint.Align.LEFT; canvas.drawText("↑ $sunrise", 0f, height - 5f * d, label)
        label.textAlign = Paint.Align.RIGHT; canvas.drawText("↓ $sunset", width.toFloat(), height - 5f * d, label)
    }
}
