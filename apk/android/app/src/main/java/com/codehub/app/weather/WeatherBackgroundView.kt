package com.codehub.app.weather

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * Cielo animado a pantalla completa según el clima: sol, luna, estrellas, nubes,
 * lluvia, nieve, niebla y relámpagos. Se dibuja a ~30 fps y solo mientras la pantalla está activa.
 */
class WeatherBackgroundView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private var condition = WeatherCondition.CLEAR_DAY
    private var night = false
    private var wind = 8f
    private var cover = 0
    private var time = 0f
    private var lastFrame = 0L
    private var resumed = false

    /** Desplazamiento de la lista, para un paralaje leve del cielo. */
    var scrollShift = 0f

    var animationsEnabled: Boolean = true
        set(value) { field = value; schedule() }

    // [x, y, tamaño, fase] en rango 0..1; semilla fija para que el cielo no "salte".
    private val seeds = Random(7).let { r -> Array(110) { floatArrayOf(r.nextFloat(), r.nextFloat(), r.nextFloat(), r.nextFloat()) } }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val skyPaint = Paint()
    private val puff = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(0f, 0f, 1f, intArrayOf(-1, 0xB0FFFFFF.toInt(), 0x00FFFFFF), floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
    }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    private val frame = object : Runnable {
        override fun run() {
            if (!resumed || !animationsEnabled) return
            val now = SystemClock.uptimeMillis()
            time += (now - lastFrame).coerceIn(0L, 100L) / 1000f
            lastFrame = now
            invalidate()
            postOnAnimationDelayed(this, 33L)
        }
    }

    fun setWeather(condition: WeatherCondition, isDaytime: Boolean? = null, windKmh: Float = 8f, cloudCover: Int = -1) {
        this.condition = condition
        night = isDaytime?.not() ?: (condition == WeatherCondition.CLEAR_NIGHT)
        wind = if (windKmh.isFinite()) windKmh.coerceIn(0f, 80f) else 8f
        cover = cloudCover
        rebuildShaders()
        invalidate()
    }

    fun start() { resumed = true; schedule() }
    fun stop() { resumed = false; removeCallbacks(frame) }

    private fun schedule() {
        removeCallbacks(frame)
        lastFrame = SystemClock.uptimeMillis()
        if (resumed && animationsEnabled) postOnAnimation(frame)
        invalidate()
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); schedule() }
    override fun onDetachedFromWindow() { removeCallbacks(frame); super.onDetachedFromWindow() }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { rebuildShaders() }

    private fun orbX() = width * .76f
    private fun orbY() = height * .17f - scrollShift * .12f
    private fun orbRadius() = 34f * density

    private fun rebuildShaders() {
        if (width == 0 || height == 0) return
        val p = WeatherDesign.palette(condition, night)
        skyPaint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), p.bgTop, p.bgBottom, Shader.TileMode.CLAMP)
        val tint = if (night) 0x00BFD4FF else 0x00FFD98A
        glow.shader = RadialGradient(0f, 0f, orbRadius() * 4f, intArrayOf(tint or (0x66 shl 24), tint or (0x22 shl 24), tint),
            floatArrayOf(0f, .4f, 1f), Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        canvas.drawRect(0f, 0f, w, h, skyPaint)
        val clear = condition == WeatherCondition.CLEAR_DAY || condition == WeatherCondition.CLEAR_NIGHT
        if (night && (clear || condition == WeatherCondition.CLOUDY)) drawStars(canvas, w, h)
        if (clear || (condition == WeatherCondition.CLOUDY && cover in 0..84)) {
            if (night) drawMoon(canvas) else drawSun(canvas)
        }
        when (condition) {
            WeatherCondition.CLEAR_DAY, WeatherCondition.CLEAR_NIGHT -> if (cover >= 10) drawClouds(canvas, w, h, 3, 42)
            WeatherCondition.CLOUDY -> drawClouds(canvas, w, h, 7, 58)
            WeatherCondition.FOG -> { drawClouds(canvas, w, h, 4, 44); drawFog(canvas, w, h) }
            WeatherCondition.RAIN -> { drawClouds(canvas, w, h, 6, 54); drawRain(canvas, w, h, 70) }
            WeatherCondition.STORM -> { drawClouds(canvas, w, h, 7, 50); drawRain(canvas, w, h, 100); drawLightning(canvas, w, h) }
            WeatherCondition.SNOW -> { drawClouds(canvas, w, h, 5, 50); drawSnow(canvas, w, h) }
        }
    }

    private fun drawSun(canvas: Canvas) {
        val r = orbRadius()
        val breathe = 1f + sin(time * 1.4f) * .05f
        canvas.save()
        canvas.translate(orbX(), orbY())
        canvas.save(); canvas.scale(breathe, breathe); canvas.drawCircle(0f, 0f, r * 4f, glow); canvas.restore()
        canvas.rotate(time * 9f)
        stroke.color = 0x88FFE2A0.toInt(); stroke.strokeWidth = 3f * density
        for (i in 0 until 12) {
            val len = if (i % 2 == 0) 1.95f else 1.65f
            canvas.drawLine(r * 1.35f, 0f, r * (len + sin(time * 2f + i) * .1f), 0f, stroke)
            canvas.rotate(30f)
        }
        fill.color = 0xFFFFD36A.toInt()
        canvas.drawCircle(0f, 0f, r * breathe, fill)
        canvas.restore()
    }

    private fun drawMoon(canvas: Canvas) {
        val r = orbRadius() * .85f
        canvas.save()
        canvas.translate(orbX(), orbY() + sin(time * .6f) * 3f * density)
        canvas.drawCircle(0f, 0f, orbRadius() * 4f, glow)
        path.reset()
        path.addCircle(0f, 0f, r, Path.Direction.CW)
        val bite = Path().apply { addCircle(r * .55f, -r * .35f, r * .9f, Path.Direction.CW) }
        path.op(bite, Path.Op.DIFFERENCE)
        fill.color = 0xFFF6EBC4.toInt()
        canvas.drawPath(path, fill)
        canvas.restore()
    }

    private fun drawStars(canvas: Canvas, w: Float, h: Float) {
        fill.color = Color.WHITE
        for (i in 0 until 60) {
            val s = seeds[i]
            val twinkle = (sin(time * (.8f + s[2] * 2f) + s[3] * 6.28f) + 1f) / 2f
            fill.alpha = (40 + 180 * twinkle).toInt()
            canvas.drawCircle(s[0] * w, s[1] * h * .6f, (.6f + s[2]) * density, fill)
        }
        // Estrella fugaz ocasional.
        val cycle = time % 9f
        if (animationsEnabled && cycle < .8f) {
            val p = cycle / .8f
            val x = w * (.15f + p * .55f); val y = h * (.07f + p * .13f)
            stroke.color = Color.WHITE; stroke.alpha = (220 * (1f - p)).toInt(); stroke.strokeWidth = 1.5f * density
            canvas.drawLine(x, y, x - 48f * density, y - 16f * density, stroke)
        }
    }

    private fun drawClouds(canvas: Canvas, w: Float, h: Float, count: Int, alpha: Int) {
        for (i in 0 until count) {
            val s = seeds[i + 60]
            val depth = .55f + s[2] * .75f
            val size = 46f * density * depth
            val span = w + size * 6f
            val x = (s[0] * span + time * (4f + wind * .5f) * depth * density) % span - size * 3f
            val y = h * (.05f + (i.toFloat() / count) * .42f + s[1] * .06f) - scrollShift * .08f * depth
            puff.alpha = (alpha * depth).toInt().coerceIn(0, 110)
            puffAt(canvas, x - size, y + size * .2f, size * .9f)
            puffAt(canvas, x, y - size * .15f, size * 1.25f)
            puffAt(canvas, x + size * 1.1f, y + size * .15f, size)
        }
    }

    private fun puffAt(canvas: Canvas, x: Float, y: Float, r: Float) {
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(r, r * .65f)
        canvas.drawCircle(0f, 0f, 1f, puff)
        canvas.restore()
    }

    private fun drawRain(canvas: Canvas, w: Float, h: Float, count: Int) {
        val slant = (wind / 80f) * .45f + .08f
        for (i in 0 until count) {
            val s = seeds[i % seeds.size]
            val depth = .45f + s[2] * .55f
            val len = 20f * density * depth
            val y = (s[1] * h + time * 620f * density * depth) % (h + len) - len
            val x = (s[0] * w * 1.4f - y * slant + i * 3f * density) % (w * 1.2f)
            stroke.color = 0xFFBFE3FF.toInt(); stroke.alpha = (50 + 110 * depth).toInt(); stroke.strokeWidth = 1.6f * density * depth
            canvas.drawLine(x, y, x - len * slant, y + len, stroke)
        }
    }

    private fun drawSnow(canvas: Canvas, w: Float, h: Float) {
        fill.color = Color.WHITE
        for (i in 0 until 90) {
            val s = seeds[i]
            val depth = .4f + s[2] * .6f
            val y = (s[1] * h + time * 55f * density * depth) % h
            val x = s[0] * w + sin(time * depth * 1.6f + s[3] * 6.28f) * 16f * density
            fill.alpha = (90 + 150 * depth).toInt()
            canvas.drawCircle(x, y, 3f * density * depth, fill)
        }
    }

    private fun drawFog(canvas: Canvas, w: Float, h: Float) {
        for (i in 0 until 6) {
            val size = w * .55f
            val x = w * .5f + sin(time * (.12f + i * .02f) + i * PI.toFloat() / 2f) * w * .4f
            val y = h * (.16f + i * .14f)
            puff.alpha = 52
            canvas.save()
            canvas.translate(x, y)
            canvas.scale(size, 38f * density)
            canvas.drawCircle(0f, 0f, 1f, puff)
            canvas.restore()
        }
    }

    private fun drawLightning(canvas: Canvas, w: Float, h: Float) {
        if (!animationsEnabled) return
        val cycle = time % 7f
        if (cycle > .35f) return
        val a = 1f - cycle / .35f
        canvas.drawColor(Color.argb((50 * a).toInt(), 225, 230, 255))
        val strike = (time / 7f).toInt()
        var x = w * (.25f + seeds[strike % seeds.size][0] * .6f)
        var y = h * .08f
        path.reset(); path.moveTo(x, y)
        for (i in 0 until 6) {
            x += (seeds[(strike + i) % seeds.size][1] - .5f) * 50f * density
            y += h * .05f
            path.lineTo(x, y)
        }
        stroke.color = 0xFFFFF1B8.toInt(); stroke.alpha = (255 * a).toInt(); stroke.strokeWidth = 2.5f * density
        canvas.drawPath(path, stroke)
    }
}
