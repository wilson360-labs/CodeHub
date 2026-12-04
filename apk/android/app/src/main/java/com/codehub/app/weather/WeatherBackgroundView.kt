package com.codehub.app.weather

import android.content.Context
import android.graphics.Canvas
import android.view.View

/** Solid weather surface; the forecast illustration carries the screen's color. */
class WeatherBackgroundView(context: Context) : View(context) {
    private var palette: WeatherDesign.Palette = WeatherDesign.palette(WeatherCondition.CLEAR_DAY, true)
    var animationsEnabled: Boolean = true
        set(value) { field = value; invalidate() }

    fun setWeather(condition: WeatherCondition, dark: Boolean, isDaytime: Boolean? = null) {
        palette = WeatherDesign.palette(condition, dark, isDaytime?.not())
        invalidate()
    }

    fun start() = invalidate()
    fun stop() = Unit

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(palette.bgTop)
    }
}
