package com.codehub.app.weather

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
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
            val cold = condition == WeatherCondition.SNOW || condition == WeatherCondition.FOG
            val top = when {
                condition == WeatherCondition.STORM -> 0xFF17202E.toInt()
                rain -> 0xFF142536.toInt()
                cold -> 0xFF1A2733.toInt()
                condition == WeatherCondition.CLOUDY -> 0xFF1A2432.toInt()
                else -> 0xFF182438.toInt()
            }
            val bottom = if (condition == WeatherCondition.CLEAR_NIGHT) 0xFF0D1420.toInt() else 0xFF101820.toInt()
            return Palette(
                bgTop = top, bgBottom = bottom,
                edgeA = if (rain) 0x334A91B8.toInt() else 0x334A74B8.toInt(),
                edgeB = if (condition == WeatherCondition.CLEAR_NIGHT) 0x22D98A67.toInt() else 0x223D6D8A.toInt(),
                edgeC = 0x14000000.toInt(),
                glass = 0x20FFFFFF.toInt(), glassStrong = 0x2BFFFFFF.toInt(), glassBorder = 0x35FFFFFF.toInt(), glassHighlight = 0x42FFFFFF.toInt(),
                text = 0xFFF4F6F7.toInt(), text2 = 0xDCE5EBEF.toInt(), muted = 0xB4C0CDD2.toInt(),
                accent = if (rain) 0xFF8ECFE0.toInt() else 0xFFFFD68A.toInt(),
                ok = 0xFF9DB99E.toInt(), warn = 0xFFE2B48F.toInt(), danger = 0xFFFF9385.toInt(),
                chip = 0x33202838.toInt()
            )
        }

        val colors = when (condition) {
            WeatherCondition.CLEAR_DAY -> intArrayOf(0xFF9FCBD3.toInt(), 0xFFE7E5D7.toInt(), 0xFF2D7182.toInt())
            WeatherCondition.CLOUDY -> intArrayOf(0xFF9DB4BE.toInt(), 0xFFDDE2DF.toInt(), 0xFF486E7D.toInt())
            WeatherCondition.RAIN -> intArrayOf(0xFF85A9BA.toInt(), 0xFFD2E0E1.toInt(), 0xFF317A95.toInt())
            WeatherCondition.STORM -> intArrayOf(0xFF8499A7.toInt(), 0xFFD0D5D0.toInt(), 0xFF426A7B.toInt())
            WeatherCondition.SNOW, WeatherCondition.FOG -> intArrayOf(0xFFB6CCD2.toInt(), 0xFFF0F2EB.toInt(), 0xFF527E8A.toInt())
            WeatherCondition.CLEAR_NIGHT -> intArrayOf(0xFF182438.toInt(), 0xFF0D1420.toInt(), 0xFFD98A67.toInt())
        }
        return Palette(
            bgTop = colors[0], bgBottom = colors[1],
            edgeA = 0x66D7F0EA.toInt(), edgeB = 0x33E7B47E.toInt(), edgeC = 0x22FFFFFF.toInt(),
            glass = 0x68FFFFFF.toInt(), glassStrong = 0x82FFFFFF.toInt(), glassBorder = 0x7AFFFFFF.toInt(), glassHighlight = 0xA0FFFFFF.toInt(),
            text = 0xFF1C2B32.toInt(), text2 = 0xE02A414A.toInt(), muted = 0xCC405B64.toInt(),
            accent = colors[2], ok = 0xFF426E51.toInt(), warn = 0xFF9B641D.toInt(), danger = 0xFF9D352F.toInt(),
            chip = 0xA6FFFFFF.toInt()
        )
    }

    fun glassBg(p: Palette, radiusDp: Int = 28, strong: Boolean = false): Drawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusDp.toFloat()
        colors = intArrayOf(if (strong) p.glassStrong else p.glass, ColorUtils.setAlphaComponent(if (strong) p.glassStrong else p.glass, (Color.alpha(if (strong) p.glassStrong else p.glass) * .72f).toInt()))
        orientation = GradientDrawable.Orientation.TL_BR
        setStroke(1, p.glassBorder)
    }

    fun applyGlass(view: View, p: Palette, radiusDp: Int = 28, strong: Boolean = false) {
        val r = dpF(view.context, radiusDp)
        val bg = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(
            if (strong) p.glassStrong else p.glass,
            ColorUtils.setAlphaComponent(if (strong) p.glassStrong else p.glass, max(0, (Color.alpha(if (strong) p.glassStrong else p.glass) * .68f).toInt()))
        )).apply {
            cornerRadius = r
            setStroke(max(1, dp(view.context, 1)), p.glassBorder)
        }
        view.background = bg
        view.elevation = dpF(view.context, 6)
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
