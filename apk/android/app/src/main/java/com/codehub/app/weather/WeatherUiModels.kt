package com.codehub.app.weather

enum class WeatherCondition { CLEAR_DAY, CLEAR_NIGHT, RAIN, CLOUDY, SNOW, STORM, FOG }

data class HourPoint(
    val label: String,
    val temp: Int,
    val precip: Int,
    val code: Int,
    val isDay: Boolean,
)

data class DayForecast(
    val label: String,
    val min: Int,
    val max: Int,
    val code: Int,
    val precip: Int,
)

data class WeatherMetric(
    val label: String,
    val value: String,
    val hint: String,
    val tone: Tone = Tone.ACCENT,
) {
    enum class Tone { ACCENT, OK, WARN, DANGER }
}

data class WeatherAlert(
    val title: String,
    val body: String,
    val tone: WeatherMetric.Tone = WeatherMetric.Tone.ACCENT,
)

data class WeatherUiState(
    val location: String,
    val temp: Int,
    val feelsLike: Int,
    val description: String,
    val condition: WeatherCondition,
    val high: Int?,
    val low: Int?,
    val hourly: List<HourPoint>,
    val days: List<DayForecast>,
    val metrics: List<WeatherMetric>,
    val alert: WeatherAlert?,
    val backgroundAnimationEnabled: Boolean,
)

object WeatherUiMapper {
    fun condition(code: Int, isDay: Boolean): WeatherCondition = when {
        code >= 95 -> WeatherCondition.STORM
        code in 71..77 || code in 85..86 -> WeatherCondition.SNOW
        code in 45..48 -> WeatherCondition.FOG
        (code in 51..67) || (code in 80..82) -> WeatherCondition.RAIN
        code >= 3 -> WeatherCondition.CLOUDY
        !isDay -> WeatherCondition.CLEAR_NIGHT
        else -> WeatherCondition.CLEAR_DAY
    }

    fun description(code: Int): String = when (code) {
        0 -> "Despejado"
        1 -> "Mayormente despejado"
        2 -> "Parcialmente nublado"
        3 -> "Nublado"
        45, 48 -> "Niebla"
        in 51..57 -> "Llovizna"
        in 61..67 -> "Lluvia"
        in 71..77 -> "Nieve"
        in 80..82 -> "Chubascos"
        in 85..86 -> "Nevadas"
        in 95..99 -> "Tormenta eléctrica"
        else -> "Condiciones variables"
    }

    fun uvTone(uv: Double): WeatherMetric.Tone = when {
        uv >= 8 -> WeatherMetric.Tone.DANGER
        uv >= 6 -> WeatherMetric.Tone.WARN
        uv >= 3 -> WeatherMetric.Tone.ACCENT
        else -> WeatherMetric.Tone.OK
    }

    fun humidityTone(h: Int): WeatherMetric.Tone = when {
        h >= 85 -> WeatherMetric.Tone.WARN
        h in 35..70 -> WeatherMetric.Tone.OK
        else -> WeatherMetric.Tone.ACCENT
    }

    fun windTone(kmh: Double): WeatherMetric.Tone = when {
        kmh >= 45 -> WeatherMetric.Tone.DANGER
        kmh >= 28 -> WeatherMetric.Tone.WARN
        else -> WeatherMetric.Tone.ACCENT
    }

}
