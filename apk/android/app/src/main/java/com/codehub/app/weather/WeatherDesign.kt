package com.codehub.app.weather

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import kotlin.math.max

object WeatherDesign {
    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density + .5f).toInt()
    fun dpF(ctx: Context, v: Int): Float = v * ctx.resources.displayMetrics.density

    data class Palette(
        val bgTop: Int,
        val bgBottom: Int,
        val edgeA: Int,
        val edgeB: Int,
        val edgeC: Int,
        val glass: Int,
        val glassStrong: Int,
        val glassBorder: Int,
        val glassHighlight: Int,
        val text: Int,
        val text2: Int,
        val muted: Int,
        val accent: Int,
        val ok: Int,
        val warn: Int,
        val danger: Int,
        val chip: Int,
    )

    /** Cielos saturados y oscuros para que el texto blanco y las tarjetas translúcidas se lean siempre. */
    fun palette(condition: WeatherCondition, isNight: Boolean? = null): Palette {
        val night = isNight ?: (condition == WeatherCondition.CLEAR_NIGHT)
        val (top, bottom) = when (condition) {
            WeatherCondition.CLEAR_DAY, WeatherCondition.CLEAR_NIGHT ->
                if (night) 0xFF090F2B to 0xFF2A2458 else 0xFF1565B0 to 0xFF0E3A6B
            WeatherCondition.CLOUDY -> if (night) 0xFF121A2C to 0xFF2A3447 else 0xFF40688F to 0xFF223A56
            WeatherCondition.RAIN -> if (night) 0xFF0C1622 to 0xFF1E3142 else 0xFF2F4B63 to 0xFF172A3A
            WeatherCondition.STORM -> 0xFF17142B to 0xFF2D2745
            WeatherCondition.SNOW -> if (night) 0xFF1B2740 to 0xFF34486A else 0xFF48668A to 0xFF2A405E
            WeatherCondition.FOG -> if (night) 0xFF1D242C to 0xFF343F49 else 0xFF566775 to 0xFF313E49
        }
        return Palette(
            bgTop = top.toInt(), bgBottom = bottom.toInt(),
            edgeA = Color.TRANSPARENT, edgeB = Color.TRANSPARENT, edgeC = Color.TRANSPARENT,
            glass = 0x38000814, glassStrong = 0x52000814,
            glassBorder = 0x2EFFFFFF, glassHighlight = 0x2EFFFFFF,
            text = 0xFFFFFFFF.toInt(), text2 = 0xFFE4ECF5.toInt(), muted = 0xFFC8D5E4.toInt(),
            accent = if (night) 0xFF9FC4FF.toInt() else 0xFFFFD27A.toInt(),
            ok = 0xFFA6E3B8.toInt(), warn = 0xFFFFCC80.toInt(), danger = 0xFFFFA69B.toInt(),
            chip = 0x42000814
        )
    }

    fun applyGlass(view: View, p: Palette, radiusDp: Int = 28, strong: Boolean = false) {
        val r = dpF(view.context, radiusDp.coerceAtMost(20))
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = r
            setColor(if (strong) p.glassStrong else p.glass)
            setStroke(max(1, dp(view.context, 1)), p.glassBorder)
        }
        view.background = bg
        view.elevation = 0f
        view.clipToOutline = true
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, r)
            }
        }
    }

    fun applyChip(view: View, p: Palette, radiusDp: Int = 999) {
        val r = dpF(view.context, radiusDp)
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = r
            setColor(p.chip)
            setStroke(max(1, dp(view.context, 1)), p.glassBorder)
        }
        view.clipToOutline = true
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) { outline.setRoundRect(0, 0, v.width, v.height, r) }
        }
    }

    fun metricTone(p: Palette, tone: WeatherMetric.Tone): Int = when (tone) {
        WeatherMetric.Tone.OK -> p.ok
        WeatherMetric.Tone.WARN -> p.warn
        WeatherMetric.Tone.DANGER -> p.danger
        WeatherMetric.Tone.ACCENT -> p.accent
    }
}
