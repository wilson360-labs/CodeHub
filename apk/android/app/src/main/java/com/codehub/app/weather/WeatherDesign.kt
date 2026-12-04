package com.codehub.app.weather

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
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

    fun palette(condition: WeatherCondition, dark: Boolean, isNight: Boolean? = null): Palette {
        val night = isNight ?: (condition == WeatherCondition.CLEAR_NIGHT || dark)
        if (night) {
            val rain = condition == WeatherCondition.RAIN || condition == WeatherCondition.STORM
            val top = when {
                condition == WeatherCondition.STORM -> 0xFF191D24.toInt()
                rain -> 0xFF172128.toInt()
                condition == WeatherCondition.SNOW || condition == WeatherCondition.FOG -> 0xFF20262B.toInt()
                condition == WeatherCondition.CLOUDY -> 0xFF1C232A.toInt()
                else -> 0xFF171E27.toInt()
            }
            return Palette(
                bgTop = top, bgBottom = top,
                edgeA = Color.TRANSPARENT, edgeB = Color.TRANSPARENT, edgeC = Color.TRANSPARENT,
                glass = 0xFF222A32.toInt(), glassStrong = 0xFF29323B.toInt(),
                glassBorder = 0xFF3A454F.toInt(), glassHighlight = 0xFF3A454F.toInt(),
                text = 0xFFF2F3F2.toInt(), text2 = 0xFFD0D6D8.toInt(), muted = 0xFFADB7BB.toInt(),
                accent = if (rain) 0xFF9BCBD3.toInt() else 0xFFE0AD72.toInt(),
                ok = 0xFF9DB99E.toInt(), warn = 0xFFE2B48F.toInt(), danger = 0xFFFF9385.toInt(),
                chip = 0xFF303943.toInt()
            )
        }

        val surface = when (condition) {
            WeatherCondition.CLEAR_DAY -> 0xFFF3F2EC.toInt()
            WeatherCondition.CLOUDY -> 0xFFF0F2F0.toInt()
            WeatherCondition.RAIN -> 0xFFEDF2F3.toInt()
            WeatherCondition.STORM -> 0xFFEEF0EF.toInt()
            WeatherCondition.SNOW, WeatherCondition.FOG -> 0xFFF4F5F2.toInt()
            WeatherCondition.CLEAR_NIGHT -> 0xFFF3F2EC.toInt()
        }
        return Palette(
            bgTop = surface, bgBottom = surface,
            edgeA = Color.TRANSPARENT, edgeB = Color.TRANSPARENT, edgeC = Color.TRANSPARENT,
            glass = 0xFFFFFFFF.toInt(), glassStrong = 0xFFFFFEFB.toInt(),
            glassBorder = 0xFFD9E0DC.toInt(), glassHighlight = 0xFFD9E0DC.toInt(),
            text = 0xFF1C292D.toInt(), text2 = 0xFF405156.toInt(), muted = 0xFF58696B.toInt(),
            accent = 0xFF95562E.toInt(), ok = 0xFF426E51.toInt(), warn = 0xFF8E5C1D.toInt(), danger = 0xFF9D352F.toInt(),
            chip = 0xFFF0F2EE.toInt()
        )
    }

    fun glassBg(p: Palette, radiusDp: Int = 28, strong: Boolean = false): Drawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusDp.coerceAtMost(20).toFloat()
        setColor(if (strong) p.glassStrong else p.glass)
        setStroke(1, p.glassBorder)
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
        view.elevation = dpF(view.context, 1)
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
